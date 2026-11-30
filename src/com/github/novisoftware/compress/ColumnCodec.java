package com.github.novisoftware.compress;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1 列分の値 (レコード順のバイト列) の符号化・復号。
 *
 * 形式は 3 種類。先頭の 1 バイトが形式の番号。
 * <pre>
 * RAW      : レコード数, [長さ, バイト列] × レコード数
 * ENUM     : N, ゼロ終端の文字列 × N, レコード数, 各レコードの値の番号を N 進数の桁として、バイナリにしたもの
 * ENUM_RLE : N, ゼロ終端の文字列 × N, レコード数, ラン長 (レコード数に達するまで), 各ランの値の番号を N 進数の桁として、バイナリにしたもの
 * ENUM_HUFFMAN : N, [N が 2 以上なら 最大符号長, 符号長ごとの記号の数], ゼロ終端の文字列 × N (符号長、出現順の順), レコード数, [正準ハフマン符号のビット列]
 * ENUM_HUFFMAN_RLE : ENUM_HUFFMAN のレコード数の後にラン長のリストがあり、ハフマン符号のビット列はランごとの値 (レコードごとではない)
 * </pre>
 * ENUM_RLE はラン長をガンマ符号、ENUM_RLE_WYLE は Wyle 符号、ENUM_RLE_WYLE_PACKED は使われない符号語を詰めた Wyle 符号で、
 * ビット単位で書き、最後にバイト境界へ揃える。
 * 文字列のゼロ終端は、unit バイト (UTF-16 は 2 バイト) の 0 で表す。
 */
public final class ColumnCodec {
	private ColumnCodec() {
	}

	public enum Kind {
		RAW(0, null, false), ENUM(1, null, false),
		ENUM_RLE(2, RunCode.GAMMA, false), ENUM_RLE_WYLE(3, RunCode.WYLE, false), ENUM_RLE_WYLE_PACKED(4, RunCode.WYLE_PACKED, false),
		ENUM_HUFFMAN(5, null, true), ENUM_HUFFMAN_RLE(6, RunCode.GAMMA, true),
		ENUM_HUFFMAN_RLE_WYLE(7, RunCode.WYLE, true), ENUM_HUFFMAN_RLE_WYLE_PACKED(8, RunCode.WYLE_PACKED, true);

		public final int id;

		/** ENUM_RLE 系と ENUM_HUFFMAN_RLE 系のときの、ラン長の符号。それ以外は null。 */
		final RunCode run;

		/** 値の種類をハフマン符号で書く。 */
		final boolean huffman;

		Kind(int id, RunCode run, boolean huffman) {
			this.id = id;
			this.run = run;
			this.huffman = huffman;
		}

		static Kind of(int id) {
			for (Kind k : values()) {
				if (k.id == id) {
					return k;
				}
			}
			throw new IllegalArgumentException("unknown column kind: " + id);
		}
	}

	/** 列挙として扱う値の種類数の上限。 */
	public static final int MAX_ENUM_VALUES = 1 << 16;

	static final int MAX_RECORDS = 1 << 24;

	private static final class Key {
		final byte[] bytes;
		final int hash;

		Key(byte[] bytes) {
			this.bytes = bytes;
			this.hash = Arrays.hashCode(bytes);
		}

		@Override
		public int hashCode() {
			return hash;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Key && Arrays.equals(bytes, ((Key) o).bytes);
		}
	}

	/** 値の種類 (出現順) と、各レコードの値の番号。 */
	private static final class EnumTable {
		final List<byte[]> distinct = new ArrayList<byte[]>();
		int[] digits;
	}

	private static EnumTable buildTable(List<byte[]> values) {
		EnumTable table = new EnumTable();
		Map<Key, Integer> index = new HashMap<Key, Integer>();
		table.digits = new int[values.size()];
		for (int i = 0; i < values.size(); i++) {
			byte[] v = values.get(i);
			Key key = new Key(v);
			Integer d = index.get(key);
			if (d == null) {
				d = table.distinct.size();
				index.put(key, d);
				table.distinct.add(v);
			}
			table.digits[i] = d;
		}
		return table;
	}

	/** ゼロ終端の文字列として書けるか。unit バイト単位で、長さが割り切れ、0 だけの単位を含まない。 */
	static boolean isTerminable(byte[] v, int unit) {
		if (v.length % unit != 0) {
			return false;
		}
		for (int p = 0; p < v.length; p += unit) {
			boolean zero = true;
			for (int i = 0; i < unit; i++) {
				if (v[p + i] != 0) {
					zero = false;
					break;
				}
			}
			if (zero) {
				return false;
			}
		}
		return true;
	}

	private static boolean eligible(EnumTable table, int unit) {
		if (table.distinct.size() > MAX_ENUM_VALUES) {
			return false;
		}
		for (byte[] v : table.distinct) {
			if (!isTerminable(v, unit)) {
				return false;
			}
		}
		return true;
	}

	/** 列挙 (ENUM / ENUM_RLE) の形式で書けるか。 */
	public static boolean canEnumerate(List<byte[]> values, int unit) {
		return eligible(buildTable(values), unit);
	}

	public static byte[] encode(Kind kind, List<byte[]> values, int unit) {
		ByteWriter w = new ByteWriter();
		w.writeByte(kind.id);

		if (kind == Kind.RAW) {
			w.writeVarint(values.size());
			for (byte[] v : values) {
				w.writeLengthPrefixed(v);
			}
			return w.toByteArray();
		}

		EnumTable table = buildTable(values);
		if (!eligible(table, unit)) {
			throw new IllegalArgumentException("this column cannot be written as an enumeration");
		}

		if (kind.huffman) {
			writeHuffman(w, table, values.size(), unit, kind);
			return w.toByteArray();
		}

		w.writeVarint(table.distinct.size());
		for (byte[] v : table.distinct) {
			w.writeZeroTerminated(v, unit);
		}
		w.writeVarint(values.size());

		int n = table.distinct.size();
		if (kind.run == null) {
			w.writeBytes(NaryCodec.toBytes(table.digits, n));
			return w.toByteArray();
		}

		// ランレングス: 同じ値が続く部分を、(ラン長, 値の番号) にする。
		BitWriter bits = new BitWriter();
		int[] runDigits = new int[table.digits.length];
		int runs = 0;
		int i = 0;
		while (i < table.digits.length) {
			int j = i + 1;
			while (j < table.digits.length && table.digits[j] == table.digits[i]) {
				j++;
			}
			kind.run.write(bits, j - i);
			runDigits[runs++] = table.digits[i];
			i = j;
		}
		w.writeBytes(bits.toByteArray());
		w.writeBytes(NaryCodec.toBytes(Arrays.copyOf(runDigits, runs), n));
		return w.toByteArray();
	}

	/**
	 * 使える形式のうち、書き出したサイズが最小のものを選んで符号化する (同じなら RAW を優先)。
	 */
	public static byte[] encodeBest(List<byte[]> values, int unit) {
		byte[] best = encode(Kind.RAW, values, unit);
		if (!canEnumerate(values, unit)) {
			return best;
		}
		for (Kind kind : Kind.values()) {
			if (kind == Kind.RAW) {
				continue;
			}
			byte[] candidate = encode(kind, values, unit);
			if (candidate.length < best.length) {
				best = candidate;
			}
		}
		return best;
	}

	/**
	 * 形式を指定して符号化する。指定した形式で書けない場合は RAW にする。
	 */
	public static byte[] encodeOrRaw(Kind kind, List<byte[]> values, int unit) {
		if (kind != Kind.RAW && !canEnumerate(values, unit)) {
			kind = Kind.RAW;
		}
		return encode(kind, values, unit);
	}

	/** 同じ記号が続く部分をランにして、{ラン長, ランの記号} を返す。 */
	private static int[][] runsOf(int[] symbols) {
		int[] lengths = new int[symbols.length];
		int[] values = new int[symbols.length];
		int runs = 0;
		int i = 0;
		while (i < symbols.length) {
			int j = i + 1;
			while (j < symbols.length && symbols[j] == symbols[i]) {
				j++;
			}
			lengths[runs] = j - i;
			values[runs++] = symbols[i];
			i = j;
		}
		return new int[][] { Arrays.copyOf(lengths, runs), Arrays.copyOf(values, runs) };
	}

	private static void writeRuns(ByteWriter w, Kind kind, int[] runLengths) {
		if (kind.run == null) {
			return;
		}
		BitWriter bits = new BitWriter();
		for (int length : runLengths) {
			kind.run.write(bits, length);
		}
		w.writeBytes(bits.toByteArray());
	}

	/**
	 * 正準ハフマン符号で、値の種類を書く。ランレングスの形式では、ラン長のリストと、ランごとの値のハフマン符号のリストを、それぞれ 1 つずつ持つ。
	 * 種類が 1 つ以下なら、ハフマン符号のビット列は無し。
	 */
	private static void writeHuffman(ByteWriter w, EnumTable table, int m, int unit, Kind kind) {
		int n = table.distinct.size();
		w.writeVarint(n);

		int[] symbols = table.digits;
		int[] runLengths = null;
		if (kind.run != null) {
			int[][] runs = runsOf(symbols);
			runLengths = runs[0];
			symbols = runs[1];
		}

		if (n < 2) {
			for (byte[] v : table.distinct) {
				w.writeZeroTerminated(v, unit);
			}
			w.writeVarint(m);
			writeRuns(w, kind, runLengths);
			return;
		}

		long[] freq = new long[n];
		for (int d : symbols) {
			freq[d]++;
		}
		int[] lens = Huffman.lengths(freq);
		int maxLen = 0;
		for (int len : lens) {
			maxLen = Math.max(maxLen, len);
		}
		if (maxLen > Huffman.MAX_LENGTH) {
			throw new IllegalStateException("Huffman code too long");
		}
		int[] counts = Huffman.counts(lens, maxLen);
		int[] order = Huffman.order(lens, counts);

		w.writeVarint(maxLen);
		for (int len = 1; len <= maxLen; len++) {
			w.writeVarint(counts[len]);
		}
		for (int symbol : order) {
			w.writeZeroTerminated(table.distinct.get(symbol), unit);
		}
		w.writeVarint(m);
		writeRuns(w, kind, runLengths);

		long[] codes = Huffman.codes(lens, order);
		BitWriter bits = new BitWriter();
		for (int d : symbols) {
			bits.writeBits(codes[d], lens[d]);
		}
		w.writeBytes(bits.toByteArray());
	}

	private static List<byte[]> readHuffman(ByteReader r, int unit, Kind kind) {
		int n = r.readCount(Math.min(MAX_ENUM_VALUES, r.remaining()));
		int[] counts = null;
		int maxLen = 0;
		if (n >= 2) {
			maxLen = r.readCount(Huffman.MAX_LENGTH);
			if (maxLen < 1) {
				throw new IllegalArgumentException("bad Huffman table");
			}
			counts = new int[maxLen + 1];
			for (int len = 1; len <= maxLen; len++) {
				counts[len] = r.readCount(n);
			}
			Huffman.validate(counts, maxLen, n);
		}

		List<byte[]> table = new ArrayList<byte[]>(n);
		for (int i = 0; i < n; i++) {
			table.add(r.readZeroTerminated(unit));
		}
		int m = r.readCount(MAX_RECORDS);
		if (m > 0 && n == 0) {
			throw new IllegalArgumentException("records without values");
		}

		int[] runLengths = null;
		int count = m;	// 符号化された記号の数 (レコード数、ランレングスの形式ではラン数)
		if (kind.run != null) {
			BitReader runBits = new BitReader(r.data(), r.position());
			List<Integer> lengths = new ArrayList<Integer>();
			long sum = 0;
			while (sum < m) {
				long len = kind.run.read(runBits);
				if (len > m - sum) {
					throw new IllegalArgumentException("run length exceeds the record count");
				}
				lengths.add((int) len);
				sum += len;
			}
			r.setPosition(runBits.alignedPosition());
			runLengths = new int[lengths.size()];
			for (int i = 0; i < runLengths.length; i++) {
				runLengths[i] = lengths.get(i);
			}
			count = runLengths.length;
		}

		int[] symbols = new int[count];
		if (n >= 2) {
			// 1 記号あたり最低 1 ビット必要
			if (count > 8L * r.remaining()) {
				throw new IllegalArgumentException("record count exceeds the data");
			}
			BitReader bits = new BitReader(r.data(), r.position());
			for (int i = 0; i < count; i++) {
				symbols[i] = Huffman.decode(bits, counts, maxLen);
			}
			r.setPosition(bits.alignedPosition());
		}

		List<byte[]> result = new ArrayList<byte[]>(m);
		for (int i = 0; i < count; i++) {
			int repeat = runLengths == null ? 1 : runLengths[i];
			for (int j = 0; j < repeat; j++) {
				result.add(table.get(symbols[i]));
			}
		}
		return result;
	}

	public static List<byte[]> decode(byte[] payload, int unit) {
		ByteReader r = new ByteReader(payload, 0);
		Kind kind = Kind.of(r.readByte());
		List<byte[]> result;

		if (kind == Kind.RAW) {
			int m = r.readCount(Math.min(MAX_RECORDS, r.remaining()));
			result = new ArrayList<byte[]>(m);
			for (int i = 0; i < m; i++) {
				result.add(r.readLengthPrefixed());
			}
		}
		else if (kind.huffman) {
			result = readHuffman(r, unit, kind);
		}
		else {
			int n = r.readCount(Math.min(MAX_ENUM_VALUES, r.remaining()));
			List<byte[]> table = new ArrayList<byte[]>(n);
			for (int i = 0; i < n; i++) {
				table.add(r.readZeroTerminated(unit));
			}
			int m = r.readCount(MAX_RECORDS);
			if (m > 0 && n == 0) {
				throw new IllegalArgumentException("records without values");
			}

			int[] digits;
			if (kind.run == null) {
				// N が 2 以上なら、1 レコードあたり最低 1 ビット必要。バイナリの長さを計算する前に、不正なレコード数を弾く。
				if (n >= 2 && m > 8L * r.remaining()) {
					throw new IllegalArgumentException("record count exceeds the data");
				}
				byte[] bin = r.readBytes(NaryCodec.byteLength(n, m));
				digits = NaryCodec.fromBytes(bin, n, m);
			}
			else {
				BitReader bits = new BitReader(payload, r.position());
				List<Integer> lengths = new ArrayList<Integer>();
				long sum = 0;
				while (sum < m) {
					long len = kind.run.read(bits);
					if (len > m - sum) {
						throw new IllegalArgumentException("run length exceeds the record count");
					}
					lengths.add((int) len);
					sum += len;
				}
				r.setPosition(bits.alignedPosition());

				int runs = lengths.size();
				byte[] bin = r.readBytes(NaryCodec.byteLength(n, runs));
				int[] runDigits = NaryCodec.fromBytes(bin, n, runs);
				digits = new int[m];
				int p = 0;
				for (int i = 0; i < runs; i++) {
					Arrays.fill(digits, p, p + lengths.get(i), runDigits[i]);
					p += lengths.get(i);
				}
			}

			result = new ArrayList<byte[]>(m);
			for (int i = 0; i < m; i++) {
				result.add(table.get(digits[i]));
			}
		}

		if (r.remaining() != 0) {
			throw new IllegalArgumentException("trailing data in column");
		}
		return result;
	}
}
