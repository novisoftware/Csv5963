package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 数値として書ける列の符号化・復号。値は、符号 (-) 付きの 10 進数の文字列 (整数、または、小数点以下の桁数が一定の小数) で、
 * 文字列に戻したときに、元のバイト列と一致するものだけを対象にする。
 * 例: 12、-5、35.103004、01000 (整数部の桁数が一定なら、0 埋めも可)。
 *
 * <pre>
 * 先頭: 形式の番号 (PACKED 11 / DELTA 12), 文字の並び (bit0: UTF-16 で上位バイトが先), 小数点以下の桁数, 整数部の桁数 (0 は 0 埋めなし),
 *       レコード数
 * PACKED: 最小値 (ジグザグ + 可変長整数), 幅 b (バイト), 各レコードの (値 - 最小値) を b ビットで
 * DELTA : 最初の値 (ジグザグ + 可変長整数), 初期の k (バイト), 2 番目以降の、前のレコードとの差 (ジグザグ) を、適応ライス符号で
 * </pre>
 * 適応ライス符号は、差の平均 (指数移動平均) から k を決めて、商 (上位) を 1 の並び + 0、余り (下位 k ビット) を並べる。
 * 商が ESCAPE 以上のときは、ESCAPE 個の 1 と、差そのもの (62 ビット)。
 */
final class NumericCodec {
	private NumericCodec() {
	}

	static final int PACKED = 11;
	static final int DELTA = 12;

	/** 数値の列の形式の番号 (PACKED、DELTA)。 */
	static final int FIRST_ID = PACKED;

	/** 10 進で扱える桁数の上限。long に収まる。 */
	static final int MAX_DIGITS = 18;

	private static final long LIMIT = 1_000_000_000_000_000_000L;
	private static final int ESCAPE = 24;

	/** ライス符号のパラメーター k の上限 (平均の累積値が 2^59 以下に収まる)。 */
	private static final int MAX_K = 56;

	/** 形式の番号のバイトが、数値の列を表すか。 */
	static boolean isNumeric(int head) {
		return (head & (ColumnCodec.DICT_FLAG | ColumnCodec.DEFLATE_FLAG | ColumnCodec.REF_FLAG)) == 0
				&& (head == PACKED || head == DELTA);
	}

	/** 列を数値として読んだ結果。 */
	static final class Parsed {
		final long[] values;
		final int scale;
		final int intWidth;
		final boolean bigEndian;

		Parsed(long[] values, int scale, int intWidth, boolean bigEndian) {
			this.values = values;
			this.scale = scale;
			this.intWidth = intWidth;
			this.bigEndian = bigEndian;
		}
	}

	private static int zigzagBits(long z) {
		return 64 - Long.numberOfLeadingZeros(z);
	}

	private static long zigzag(long d) {
		return (d << 1) ^ (d >> 63);
	}

	private static long unzigzag(long z) {
		return (z >>> 1) ^ -(z & 1);
	}

	/** v の文字 i の符号。文字でない (長さが合わない) 場合は -1。 */
	private static int[] codes(byte[] v, int unit, boolean bigEndian) {
		if (v.length % unit != 0) {
			return null;
		}
		int[] codes = new int[v.length / unit];
		for (int i = 0; i < codes.length; i++) {
			if (unit == 1) {
				codes[i] = v[i] & 0xFF;
			}
			else {
				int a = v[2 * i] & 0xFF;
				int b = v[2 * i + 1] & 0xFF;
				codes[i] = bigEndian ? (a << 8 | b) : (b << 8 | a);
			}
		}
		return codes;
	}

	/**
	 * 数値の列として読む。数値として書けない値があれば null。文字列に戻して、元のバイト列と一致することも確かめる。
	 *
	 * @param charset unit が 2 のとき、バイト順を決めるために必要 (UTF-16LE / UTF-16BE)。null なら数値として読まない。
	 */
	static Parsed parse(List<byte[]> values, int unit, Charset charset) {
		if (values.isEmpty()) {
			return null;
		}
		boolean bigEndian = false;
		if (unit == 2) {
			if (charset == null) {
				return null;
			}
			String name = charset.name();
			if (name.equals("UTF-16BE")) {
				bigEndian = true;
			}
			else if (!name.equals("UTF-16LE")) {
				return null;
			}
		}

		long[] numbers = new long[values.size()];
		int scale = -1;
		int width = -1;
		boolean sameWidth = true;
		boolean noLeadingZero = true;

		for (int r = 0; r < numbers.length; r++) {
			int[] c = codes(values.get(r), unit, bigEndian);
			if (c == null || c.length == 0) {
				return null;
			}
			int p = 0;
			boolean negative = c[0] == '-';
			if (negative) {
				p = 1;
			}
			int intStart = p;
			while (p < c.length && c[p] >= '0' && c[p] <= '9') {
				p++;
			}
			int intLen = p - intStart;
			if (intLen == 0) {
				return null;
			}

			int fracLen = -1;
			int fracStart = p + 1;
			if (p < c.length) {
				if (c[p] != '.') {
					return null;
				}
				p++;
				fracStart = p;
				while (p < c.length && c[p] >= '0' && c[p] <= '9') {
					p++;
				}
				fracLen = p - fracStart;
				if (fracLen == 0 || p != c.length) {
					return null;
				}
			}
			int thisScale = fracLen < 0 ? 0 : fracLen;
			if (r == 0) {
				scale = thisScale;
				width = intLen;
			}
			else if (scale != thisScale) {
				return null;
			}
			if (intLen != width) {
				sameWidth = false;
			}
			if (intLen > 1 && c[intStart] == '0') {
				noLeadingZero = false;
			}
			if (intLen + thisScale > MAX_DIGITS) {
				return null;
			}

			long magnitude = 0;
			for (int i = intStart; i < intStart + intLen; i++) {
				magnitude = magnitude * 10 + (c[i] - '0');
			}
			for (int i = 0; i < thisScale; i++) {
				magnitude = magnitude * 10 + (c[fracStart + i] - '0');
			}
			if (negative && magnitude == 0) {
				return null;
			}
			numbers[r] = negative ? -magnitude : magnitude;
		}

		int intWidth;
		if (noLeadingZero) {
			intWidth = 0;
		}
		else if (sameWidth) {
			intWidth = width;
		}
		else {
			return null;
		}

		Parsed parsed = new Parsed(numbers, scale, intWidth, bigEndian);
		for (int r = 0; r < numbers.length; r++) {
			if (!Arrays.equals(format(numbers[r], parsed, unit), values.get(r))) {
				return null;
			}
		}
		return parsed;
	}

	/** 数値を、元の書式の文字列 (バイト列) にする。 */
	private static byte[] format(long n, Parsed p, int unit) {
		return format(n, p.scale, p.intWidth, p.bigEndian, unit);
	}

	private static byte[] format(long n, int scale, int intWidth, boolean bigEndian, int unit) {
		String digits = Long.toString(Math.abs(n));
		StringBuilder sb = new StringBuilder();
		if (n < 0) {
			sb.append('-');
		}
		StringBuilder padded = new StringBuilder(digits);
		while (padded.length() < scale + 1) {
			padded.insert(0, '0');
		}
		String intPart = padded.substring(0, padded.length() - scale);
		for (int i = intPart.length(); i < intWidth; i++) {
			sb.append('0');
		}
		sb.append(intPart);
		if (scale > 0) {
			sb.append('.').append(padded, padded.length() - scale, padded.length());
		}

		byte[] out = new byte[sb.length() * unit];
		for (int i = 0; i < sb.length(); i++) {
			int ch = sb.charAt(i);
			if (unit == 1) {
				out[i] = (byte) ch;
			}
			else if (bigEndian) {
				out[2 * i] = 0;
				out[2 * i + 1] = (byte) ch;
			}
			else {
				out[2 * i] = (byte) ch;
				out[2 * i + 1] = 0;
			}
		}
		return out;
	}

	private static void writeHeader(ByteWriter w, int id, Parsed p) {
		w.writeByte(id);
		w.writeByte(p.bigEndian ? 1 : 0);
		w.writeByte(p.scale);
		w.writeByte(p.intWidth);
		w.writeVarint(p.values.length);
	}

	/** 差の平均 (指数移動平均) から、ライス符号のパラメーター k を決める。 */
	private static int riceParameter(long acc) {
		long mean = acc >> 3;
		return Math.max(0, Math.min(MAX_K, 64 - Long.numberOfLeadingZeros(mean) - 1));
	}

	private static long nextAccumulator(long acc, long u) {
		return acc + Math.min(u, 1L << 56) - (acc >> 3);
	}

	static byte[] encode(Parsed p, int id) {
		ByteWriter w = new ByteWriter();
		writeHeader(w, id, p);
		long[] v = p.values;

		if (id == PACKED) {
			long min = v[0];
			long max = v[0];
			for (long x : v) {
				min = Math.min(min, x);
				max = Math.max(max, x);
			}
			int bits = 64 - Long.numberOfLeadingZeros(max - min);
			w.writeVarint(zigzag(min));
			w.writeByte(bits);
			BitWriter out = new BitWriter();
			for (long x : v) {
				out.writeBits(x - min, bits);
			}
			w.writeBytes(out.toByteArray());
			return w.toByteArray();
		}

		double total = 0;
		for (int i = 1; i < v.length; i++) {
			total += Math.min(zigzag(v[i] - v[i - 1]), 1L << 56);
		}
		long mean = v.length > 1 ? (long) (total / (v.length - 1)) : 0;
		int k0 = riceParameter(mean << 3);
		w.writeVarint(zigzag(v[0]));
		w.writeByte(k0);

		BitWriter out = new BitWriter();
		long acc = 8L << k0;
		for (int i = 1; i < v.length; i++) {
			long u = zigzag(v[i] - v[i - 1]);
			int k = riceParameter(acc);
			long q = u >>> k;
			if (q < ESCAPE) {
				out.writeBits(-1L, (int) q);
				out.writeBit(0);
				out.writeBits(u, k);
			}
			else {
				out.writeBits(-1L, ESCAPE);
				out.writeBits(u, 62);
			}
			acc = nextAccumulator(acc, u);
		}
		w.writeBytes(out.toByteArray());
		return w.toByteArray();
	}

	/** 数値の列として書ける場合に、小さいほうの形式で符号化する。書けなければ null。 */
	static byte[] encodeBest(List<byte[]> values, int unit, Charset charset) {
		Parsed p = parse(values, unit, charset);
		if (p == null) {
			return null;
		}
		byte[] packed = encode(p, PACKED);
		byte[] delta = encode(p, DELTA);
		return delta.length < packed.length ? delta : packed;
	}

	private static long checked(long v) {
		if (v >= LIMIT || v <= -LIMIT) {
			throw new IllegalArgumentException("number out of range");
		}
		return v;
	}

	static List<byte[]> decode(byte[] payload, int unit) {
		ByteReader r = new ByteReader(payload, 0);
		int id = r.readByte();
		if (id != PACKED && id != DELTA) {
			throw new IllegalArgumentException("unknown numeric column kind: " + id);
		}
		int flags = r.readByte();
		if ((flags & ~1) != 0 || (flags != 0 && unit != 2)) {
			throw new IllegalArgumentException("bad numeric column flags");
		}
		boolean bigEndian = flags != 0;
		int scale = r.readByte();
		int intWidth = r.readByte();
		if (scale > MAX_DIGITS || intWidth > MAX_DIGITS) {
			throw new IllegalArgumentException("bad numeric column format");
		}
		int m = r.readCount(ColumnCodec.MAX_RECORDS);
		if (m == 0) {
			throw new IllegalArgumentException("numeric column without records");
		}

		ResultBuilder out = new ResultBuilder(scale, intWidth, bigEndian, unit);
		if (id == PACKED) {
			long min = checked(unzigzag(r.readVarint()));
			int bits = r.readByte();
			if (bits > 62) {
				throw new IllegalArgumentException("bad numeric column width");
			}
			if ((long) m * bits > 8L * r.remaining()) {
				throw new IllegalArgumentException("record count exceeds the data");
			}
			BitReader in = new BitReader(payload, r.position());
			for (int i = 0; i < m; i++) {
				out.add(checked(min + in.readBits(bits)));
			}
			r.setPosition(in.alignedPosition());
		}
		else {
			long previous = checked(unzigzag(r.readVarint()));
			out.add(previous);
			int k0 = r.readByte();
			if (k0 > MAX_K) {
				throw new IllegalArgumentException("bad numeric column parameter");
			}
			if (m - 1 > 8L * r.remaining()) {
				throw new IllegalArgumentException("record count exceeds the data");
			}
			BitReader in = new BitReader(payload, r.position());
			long acc = 8L << k0;
			for (int i = 1; i < m; i++) {
				int k = riceParameter(acc);
				int q = 0;
				while (q < ESCAPE && in.readBit() == 1) {
					q++;
				}
				long u = q < ESCAPE ? ((long) q << k) | in.readBits(k) : in.readBits(62);
				previous = checked(previous + unzigzag(u));
				out.add(previous);
				acc = nextAccumulator(acc, u);
			}
			r.setPosition(in.alignedPosition());
		}
		if (r.remaining() != 0) {
			throw new IllegalArgumentException("trailing data in column");
		}

		return out.result;
	}

	/** 復号した数値を文字列にして並べる。同じ値が続くときは、同じバイト列を使い回す。 */
	private static final class ResultBuilder {
		final List<byte[]> result = new ArrayList<byte[]>();
		private final int scale;
		private final int intWidth;
		private final boolean bigEndian;
		private final int unit;
		private byte[] last;
		private long lastValue;

		ResultBuilder(int scale, int intWidth, boolean bigEndian, int unit) {
			this.scale = scale;
			this.intWidth = intWidth;
			this.bigEndian = bigEndian;
			this.unit = unit;
		}

		void add(long value) {
			if (last == null || value != lastValue) {
				last = format(value, scale, intWidth, bigEndian, unit);
				lastValue = value;
			}
			result.add(last);
		}
	}
}
