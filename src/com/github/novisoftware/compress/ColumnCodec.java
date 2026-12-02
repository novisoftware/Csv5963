package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 1 列分の値 (レコード順のバイト列) の符号化・復号。
 *
 * 先頭の 1 バイトが形式の番号 (最上位ビットは、値の表を標準辞書で持つ印。0x40 は、文字列の部分を Deflate で圧縮した印)。
 * <pre>
 * RAW      : レコード数, [長さ, バイト列] × レコード数
 * ENUM     : N, ゼロ終端の文字列 × N, レコード数, 各レコードの値の番号を N 進数の桁として、バイナリにしたもの
 * ENUM_RLE : N, ゼロ終端の文字列 × N, レコード数, ラン長 (レコード数に達するまで), 各ランの値の番号を N 進数の桁として、バイナリにしたもの
 * ENUM_HUFFMAN : N, [N が 2 以上なら 最大符号長, 符号長ごとの記号の数], ゼロ終端の文字列 × N (符号長、出現順の順), レコード数, [正準ハフマン符号のビット列]
 * ENUM_HUFFMAN_RLE : ENUM_HUFFMAN のレコード数の後にラン長のリストがあり、ハフマン符号のビット列はランごとの値 (レコードごとではなく)
 * </pre>
 * ENUM_RLE はラン長をガンマ符号、ENUM_RLE_WYLE は Wyle 符号、ENUM_RLE_WYLE_PACKED は使われない符号語を詰めた Wyle 符号で、
 * ビット単位で書き、最後にバイト境界へ揃える。
 * 文字列のゼロ終端は、unit バイト (UTF-16 は 2 バイト) の 0 で表す。
 *
 * 標準辞書を使う場合は、形式の番号の後に、辞書の ID と版を書き、値の表 (N と文字列) を次のように置き換える。
 * <pre>
 * ENUM 系: 使われた辞書の項目の数, [全部でなければ 項目の番号 (間隔の可変長整数、または、ビットの並び)],
 *          辞書にない値の数, ゼロ終端の文字列 × 辞書にない値の数
 * ENUM_HUFFMAN 系: N, [最大符号長, 符号長ごとの記号の数], 記号 × N (符号長順。辞書の項目の番号 + 1、または、0 とゼロ終端の文字列)
 * </pre>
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

	/** 形式の番号のバイトのうち、文字列の部分を Deflate で圧縮している印。 */
	static final int DEFLATE_FLAG = 0x40;

	/** 形式の番号のバイトのうち、値の表を標準辞書で持つ印。 */
	static final int DICT_FLAG = 0x80;

	/** 値の種類 (記号) と、各レコードの記号の番号。 */
	private static final class EnumTable {
		final List<byte[]> distinct = new ArrayList<byte[]>();

		/** 記号ごとの、標準辞書の項目の番号。辞書にない値は -1。辞書の項目が、辞書の並びで先に並ぶ。 */
		int[] dictIndex;

		int[] digits;
	}

	/**
	 * 値の種類の表を作る。標準辞書を使う場合は、辞書にある値を辞書の並びで先に置き、続けて、辞書にない値を出現順に置く。
	 */
	private static EnumTable buildTable(List<byte[]> values, StandardDictionary dict, Charset charset) {
		List<byte[]> first = new ArrayList<byte[]>();
		int[] firstDigits = new int[values.size()];
		Map<ByteKey, Integer> seen = new HashMap<ByteKey, Integer>();
		for (int i = 0; i < values.size(); i++) {
			byte[] v = values.get(i);
			ByteKey key = new ByteKey(v);
			Integer d = seen.get(key);
			if (d == null) {
				d = first.size();
				seen.put(key, d);
				first.add(v);
			}
			firstDigits[i] = d;
		}

		int n = first.size();
		final int[] ordinal = new int[n];
		List<Integer> order = new ArrayList<Integer>();
		List<Integer> extras = new ArrayList<Integer>();
		for (int i = 0; i < n; i++) {
			ordinal[i] = dict == null ? -1 : dict.ordinalOf(first.get(i), charset);
			(ordinal[i] >= 0 ? order : extras).add(i);
		}
		Collections.sort(order, new Comparator<Integer>() {
			public int compare(Integer a, Integer b) {
				return ordinal[a] - ordinal[b];
			}
		});
		order.addAll(extras);

		EnumTable table = new EnumTable();
		table.dictIndex = new int[n];
		int[] newIndex = new int[n];
		for (int pos = 0; pos < n; pos++) {
			int old = order.get(pos);
			newIndex[old] = pos;
			table.distinct.add(first.get(old));
			table.dictIndex[pos] = ordinal[old];
		}
		table.digits = new int[values.size()];
		for (int i = 0; i < values.size(); i++) {
			table.digits[i] = newIndex[firstDigits[i]];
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

	/** 文字列として書くのは、辞書にない値だけ。 */
	private static boolean eligible(EnumTable table, int unit) {
		if (table.distinct.size() > MAX_ENUM_VALUES) {
			return false;
		}
		for (int i = 0; i < table.distinct.size(); i++) {
			if (table.dictIndex[i] < 0 && !isTerminable(table.distinct.get(i), unit)) {
				return false;
			}
		}
		return true;
	}

	/** 列挙 (ENUM / ENUM_RLE / ENUM_HUFFMAN) の形式で書けるか。 */
	public static boolean canEnumerate(List<byte[]> values, int unit) {
		return eligible(buildTable(values, null, null), unit);
	}

	public static byte[] encode(Kind kind, List<byte[]> values, int unit) {
		return encode(kind, values, unit, null, null);
	}

	/**
	 * 値の表を標準辞書で持つ形で符号化する。dict が null なら、値の表を列に持つ。
	 * 辞書の項目は、charset でエンコードしたバイト列と一致する値に使う。
	 */
	public static byte[] encode(Kind kind, List<byte[]> values, int unit, StandardDictionary dict, Charset charset) {
		return encode(kind, values, unit, dict, charset, false);
	}

	/**
	 * deflate が true なら、文字列 (値の表の文字列と、RAW の値) を、本体とは別に Deflate で圧縮して、辞書の ID・版の直後に置く。
	 */
	public static byte[] encode(Kind kind, List<byte[]> values, int unit, StandardDictionary dict, Charset charset,
			boolean deflate) {
		ByteWriter w = new ByteWriter();
		w.writeByte(kind.id | (dict != null ? DICT_FLAG : 0) | (deflate ? DEFLATE_FLAG : 0));
		ByteWriter body = new ByteWriter();
		ByteWriter strings = deflate ? new ByteWriter() : body;

		if (kind == Kind.RAW) {
			if (dict != null) {
				throw new IllegalArgumentException("RAW has no value table");
			}
			body.writeVarint(values.size());
			for (byte[] v : values) {
				strings.writeLengthPrefixed(v);
			}
			return finish(w, body, strings, deflate);
		}

		EnumTable table = buildTable(values, dict, charset);
		if (!eligible(table, unit)) {
			throw new IllegalArgumentException("this column cannot be written as an enumeration");
		}
		if (dict != null) {
			w.writeVarint(dict.id);
			w.writeVarint(dict.version);
		}

		if (kind.huffman) {
			writeHuffman(body, strings, table, values.size(), unit, kind, dict);
			return finish(w, body, strings, deflate);
		}

		writeTable(body, strings, table, unit, dict);
		body.writeVarint(values.size());

		int n = table.distinct.size();
		if (kind.run == null) {
			body.writeBytes(NaryCodec.toBytes(table.digits, n));
			return finish(w, body, strings, deflate);
		}

		int[][] runs = runsOf(table.digits);
		writeRuns(body, kind, runs[0]);
		body.writeBytes(NaryCodec.toBytes(runs[1], n));
		return finish(w, body, strings, deflate);
	}

	private static byte[] finish(ByteWriter w, ByteWriter body, ByteWriter strings, boolean deflate) {
		if (deflate) {
			byte[] raw = strings.toByteArray();
			byte[] compressed = Deflate.compress(raw);
			w.writeVarint(raw.length);
			w.writeVarint(compressed.length);
			w.writeBytes(compressed);
		}
		w.writeBytes(body.toByteArray());
		return w.toByteArray();
	}

	/** 値の表を書く (ENUM 系)。文字列は strings に、それ以外は w に書く。 */
	private static void writeTable(ByteWriter w, ByteWriter strings, EnumTable t, int unit, StandardDictionary dict) {
		int n = t.distinct.size();
		if (dict == null) {
			w.writeVarint(n);
			for (byte[] v : t.distinct) {
				strings.writeZeroTerminated(v, unit);
			}
			return;
		}

		int used = 0;
		while (used < n && t.dictIndex[used] >= 0) {
			used++;
		}
		int size = dict.entries.length;
		w.writeVarint(used);
		if (used < size) {
			int bitmapBytes = (size + 7) / 8;
			if (used <= bitmapBytes) {
				int prev = -1;
				for (int i = 0; i < used; i++) {
					w.writeVarint(t.dictIndex[i] - prev - 1);
					prev = t.dictIndex[i];
				}
			}
			else {
				byte[] bitmap = new byte[bitmapBytes];
				for (int i = 0; i < used; i++) {
					bitmap[t.dictIndex[i] >> 3] |= 1 << (t.dictIndex[i] & 7);
				}
				w.writeBytes(bitmap);
			}
		}
		w.writeVarint(n - used);
		for (int i = used; i < n; i++) {
			strings.writeZeroTerminated(t.distinct.get(i), unit);
		}
	}

	private static byte[] entry(byte[][] entries, long i) {
		if (i < 0 || i >= entries.length || entries[(int) i] == null) {
			throw new IllegalArgumentException("bad dictionary entry: " + i);
		}
		return entries[(int) i];
	}

	private static List<byte[]> readTable(ByteReader r, ByteReader sr, int unit, StandardDictionary dict, Charset charset) {
		List<byte[]> table = new ArrayList<byte[]>();
		if (dict == null) {
			int n = r.readCount(Math.min(MAX_ENUM_VALUES, available(r, sr)));
			for (int i = 0; i < n; i++) {
				table.add(sr.readZeroTerminated(unit));
			}
			return table;
		}

		byte[][] entries = dict.bytes(charset);
		int size = entries.length;
		int used = r.readCount(size);
		if (used == size) {
			for (int i = 0; i < size; i++) {
				table.add(entry(entries, i));
			}
		}
		else if (used <= (size + 7) / 8) {
			long index = -1;
			for (int i = 0; i < used; i++) {
				index += 1 + r.readCount(size);
				table.add(entry(entries, index));
			}
		}
		else {
			byte[] bitmap = r.readBytes((size + 7) / 8);
			for (int i = 0; i < size; i++) {
				if ((bitmap[i >> 3] >> (i & 7) & 1) != 0) {
					table.add(entry(entries, i));
				}
			}
			if (table.size() != used) {
				throw new IllegalArgumentException("bad dictionary entries");
			}
		}

		int extra = r.readCount(Math.min(MAX_ENUM_VALUES, available(r, sr)));
		for (int i = 0; i < extra; i++) {
			table.add(sr.readZeroTerminated(unit));
		}
		if (table.size() > MAX_ENUM_VALUES) {
			throw new IllegalArgumentException("too many values");
		}
		return table;
	}

	/** 個数の上限を決めるための、読めるバイト数 (文字列を別のブロックに置く場合は、両方の合計)。 */
	private static int available(ByteReader r, ByteReader strings) {
		return strings == r ? r.remaining() : r.remaining() + strings.remaining();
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
	 * 正準ハフマン符号で、値の種類を書く。ランレングスの形式では、ランの長さのリストと、ランごとの値のハフマン符号のリストを、それぞれ 1 つずつ持つ。
	 * 種類が 1 つ以下なら、ハフマン符号のビット列は無し。
	 */
	private static void writeHuffman(ByteWriter w, ByteWriter strings, EnumTable table, int m, int unit, Kind kind,
			StandardDictionary dict) {
		int n = table.distinct.size();
		w.writeVarint(n);

		int[] symbols = table.digits;
		int[] runLengths = null;
		if (kind.run != null) {
			int[][] runs = runsOf(symbols);
			runLengths = runs[0];
			symbols = runs[1];
		}

		int[] lens = new int[n];
		int[] order = new int[n];
		if (n >= 2) {
			long[] freq = new long[n];
			for (int d : symbols) {
				freq[d]++;
			}
			lens = Huffman.lengths(freq);
			int maxLen = 0;
			for (int len : lens) {
				maxLen = Math.max(maxLen, len);
			}
			if (maxLen > Huffman.MAX_LENGTH) {
				throw new IllegalStateException("Huffman code too long");
			}
			int[] counts = Huffman.counts(lens, maxLen);
			order = Huffman.order(lens, counts);
			w.writeVarint(maxLen);
			for (int len = 1; len <= maxLen; len++) {
				w.writeVarint(counts[len]);
			}
		}
		else {
			for (int i = 0; i < n; i++) {
				order[i] = i;
			}
		}

		for (int symbol : order) {
			if (dict != null && table.dictIndex[symbol] >= 0) {
				w.writeVarint(table.dictIndex[symbol] + 1);
				continue;
			}
			if (dict != null) {
				w.writeVarint(0);
			}
			strings.writeZeroTerminated(table.distinct.get(symbol), unit);
		}
		w.writeVarint(m);
		writeRuns(w, kind, runLengths);

		if (n >= 2) {
			long[] codes = Huffman.codes(lens, order);
			BitWriter bits = new BitWriter();
			for (int d : symbols) {
				bits.writeBits(codes[d], lens[d]);
			}
			w.writeBytes(bits.toByteArray());
		}
	}

	private static List<byte[]> readHuffman(ByteReader r, ByteReader sr, int unit, Kind kind, StandardDictionary dict,
			Charset charset) {
		int n = r.readCount(Math.min(MAX_ENUM_VALUES, available(r, sr)));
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

		byte[][] entries = dict == null ? null : dict.bytes(charset);
		List<byte[]> table = new ArrayList<byte[]>(n);
		for (int i = 0; i < n; i++) {
			int ref = dict == null ? 0 : r.readCount(entries.length + 1L);
			table.add(ref > 0 ? entry(entries, ref - 1) : sr.readZeroTerminated(unit));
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

	/**
	 * 使える形式のうち、書き出したサイズが最小のものを選んで符号化する (同じなら RAW を優先)。
	 */
	public static byte[] encodeBest(List<byte[]> values, int unit) {
		return encodeBest(values, unit, null);
	}

	/**
	 * charset を指定すると、標準辞書を使う形式も候補にする。
	 * 文字列の Deflate 圧縮は、辞書の選択ごとに、圧縮なしで最小だった形式と、RAW にだけ試す (列挙の形式どうしで、文字列の部分は同じため)。
	 */
	public static byte[] encodeBest(List<byte[]> values, int unit, Charset charset) {
		byte[] best = encode(Kind.RAW, values, unit);
		byte[] rawDeflated = encode(Kind.RAW, values, unit, null, null, true);
		if (rawDeflated.length < best.length) {
			best = rawDeflated;
		}

		EnumTable plain = buildTable(values, null, null);
		List<StandardDictionary> options = new ArrayList<StandardDictionary>();
		if (eligible(plain, unit)) {
			options.add(null);
		}
		if (charset != null) {
			options.addAll(StandardDictionaries.candidates(plain.distinct, charset));
		}

		for (StandardDictionary dict : options) {
			Kind bestKind = null;
			int bestSize = Integer.MAX_VALUE;
			for (Kind kind : Kind.values()) {
				if (kind == Kind.RAW) {
					continue;
				}
				byte[] candidate;
				try {
					candidate = encode(kind, values, unit, dict, charset);
				} catch (IllegalArgumentException e) {
					// 辞書にない値を、ゼロ終端の文字列にできない
					break;
				}
				if (candidate.length < bestSize) {
					bestSize = candidate.length;
					bestKind = kind;
				}
				if (candidate.length < best.length) {
					best = candidate;
				}
			}
			if (bestKind != null) {
				byte[] deflated = encode(bestKind, values, unit, dict, charset, true);
				if (deflated.length < best.length) {
					best = deflated;
				}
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

	public static List<byte[]> decode(byte[] payload, int unit) {
		return decode(payload, unit, null);
	}

	/**
	 * @param charset 標準辞書を使った列の復号に必要。辞書を使っていない列では、null でよい。
	 */
	public static List<byte[]> decode(byte[] payload, int unit, Charset charset) {
		ByteReader r = new ByteReader(payload, 0);
		int head = r.readByte();
		boolean deflate = (head & DEFLATE_FLAG) != 0;
		Kind kind = Kind.of(head & ~(DICT_FLAG | DEFLATE_FLAG));
		StandardDictionary dict = null;
		if ((head & DICT_FLAG) != 0) {
			if (kind == Kind.RAW || charset == null) {
				throw new IllegalArgumentException("cannot read a column that uses a standard dictionary");
			}
			int id = r.readCount(0xFFFF);
			int version = r.readCount(0xFFFF);
			dict = StandardDictionaries.get(id, version);
			if (dict == null) {
				throw new IllegalArgumentException("unknown standard dictionary: " + id + " v" + version);
			}
		}

		ByteReader sr = r;
		if (deflate) {
			int rawLength = r.readCount(Deflate.MAX_LENGTH);
			sr = new ByteReader(Deflate.inflate(r.readBytes(r.readCount(r.remaining())), rawLength), 0);
		}

		List<byte[]> result;
		if (kind == Kind.RAW) {
			int m = r.readCount(Math.min(MAX_RECORDS, available(r, sr)));
			result = new ArrayList<byte[]>(m);
			for (int i = 0; i < m; i++) {
				result.add(sr.readLengthPrefixed());
			}
		}
		else if (kind.huffman) {
			result = readHuffman(r, sr, unit, kind, dict, charset);
		}
		else {
			List<byte[]> table = readTable(r, sr, unit, dict, charset);
			int n = table.size();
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

		if (r.remaining() != 0 || sr.remaining() != 0) {
			throw new IllegalArgumentException("trailing data in column");
		}
		return result;
	}
}
