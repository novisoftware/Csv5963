package com.github.novisoftware.compress;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import com.github.novisoftware.compress.ColumnCodec.Kind;
import com.github.novisoftware.csv.CsvDocument;
import com.github.novisoftware.csv.CsvFormat;
import com.github.novisoftware.csv.CsvFormatAnalyzer;
import com.github.novisoftware.csv.CsvRawParser;

/**
 * 列の符号化 (RAW / ENUM / ENUM_RLE) とカラムナー保存の自己検証テスト。
 * main で実行し、失敗があれば終了コード 1 で終わる。
 */
public class ColumnarTest {
	private static int passed = 0;
	private static int failed = 0;

	private static void check(String name, boolean ok) {
		if (ok) {
			passed++;
		}
		else {
			failed++;
			System.out.println("FAIL: " + name);
		}
	}

	private static byte[] b(String s) {
		return s.getBytes(Charset.forName("UTF-8"));
	}

	private static List<byte[]> list(String... values) {
		List<byte[]> list = new ArrayList<byte[]>();
		for (String v : values) {
			list.add(b(v));
		}
		return list;
	}

	private static boolean same(List<byte[]> x, List<byte[]> y) {
		if (x.size() != y.size()) {
			return false;
		}
		for (int i = 0; i < x.size(); i++) {
			if (!Arrays.equals(x.get(i), y.get(i))) {
				return false;
			}
		}
		return true;
	}

	private static boolean sameTable(List<List<byte[]>> x, List<List<byte[]>> y) {
		if (x.size() != y.size()) {
			return false;
		}
		for (int i = 0; i < x.size(); i++) {
			if (!same(x.get(i), y.get(i))) {
				return false;
			}
		}
		return true;
	}

	private static boolean throwsIllegalArgument(Runnable r) {
		try {
			r.run();
			return false;
		} catch (IllegalArgumentException e) {
			return true;
		} catch (RuntimeException e) {
			System.out.println("unexpected exception: " + e);
			return false;
		}
	}

	// ---- 部品 ----

	private static void testIo() {
		ByteWriter w = new ByteWriter();
		long[] values = { 0, 1, 127, 128, 300, 16383, 16384, 1L << 31, 1L << 40, Long.MAX_VALUE };
		for (long v : values) {
			w.writeVarint(v);
		}
		ByteReader r = new ByteReader(w.toByteArray(), 0);
		boolean ok = true;
		for (long v : values) {
			ok &= r.readVarint() == v;
		}
		check("varint", ok && r.remaining() == 0);
		ByteWriter w300 = new ByteWriter();
		w300.writeVarint(300);
		check("varint 300", Arrays.equals(w300.toByteArray(), new byte[] { (byte) 0xAC, 0x02 }));

		ByteWriter z = new ByteWriter();
		z.writeZeroTerminated(new byte[] { 'a', 'b' }, 1);
		z.writeZeroTerminated(new byte[0], 1);
		z.writeZeroTerminated(new byte[] { 'a', 0, 'b', 1 }, 2);
		ByteReader zr = new ByteReader(z.toByteArray(), 0);
		check("zero terminated unit 1", Arrays.equals(zr.readZeroTerminated(1), new byte[] { 'a', 'b' })
				&& zr.readZeroTerminated(1).length == 0);
		check("zero terminated unit 2", Arrays.equals(zr.readZeroTerminated(2), new byte[] { 'a', 0, 'b', 1 }));

		BitWriter bw = new BitWriter();
		for (long x = 1; x <= 5000; x++) {
			bw.writeGamma(x);
		}
		bw.writeGamma(1L << 40);
		byte[] bytes = bw.toByteArray();
		BitReader br = new BitReader(bytes, 0);
		boolean gammaOk = true;
		for (long x = 1; x <= 5000; x++) {
			gammaOk &= br.readGamma() == x;
		}
		gammaOk &= br.readGamma() == (1L << 40);
		check("gamma", gammaOk && br.alignedPosition() == bytes.length);

		BitWriter small = new BitWriter();
		small.writeGamma(1);
		small.writeGamma(2);
		small.writeGamma(3);
		small.writeGamma(4);
		// 1, 010, 011, 00100 -> 1010 0110 0100 (末尾を 0 で埋める)
		check("gamma bits", Arrays.equals(small.toByteArray(), new byte[] { (byte) 0xA6, 0x40 }));
	}

	private static void testWyle() {
		// Wyle: 1-4 は 0xx, 5-8 は 10xxx (10100-10111), 9-16 は 110xxxx (1101000-1101111)
		BitWriter w = new BitWriter();
		for (int x = 1; x <= 5; x++) {
			w.writeWyle(x);
		}
		// 000 001 010 011 10100 -> 0000 0101 0011 1010 0
		check("wyle bits 1-5", Arrays.equals(w.toByteArray(), new byte[] { 0x05, 0x3A, 0x00 }));

		check("wyle 8 = 10111", bits(8, false).equals("10111"));
		check("wyle 9 = 1101000", bits(9, false).equals("1101000"));
		check("wyle 16 = 1101111", bits(16, false).equals("1101111"));
		check("wyle 17 = 111010000", bits(17, false).equals("111010000"));

		// 詰めた形: 0xx: 1-4, 10xxx: 5-12, 110xxxx: 13-28, 1110xxxxx: 29-60
		check("packed 1 = 000", bits(1, true).equals("000"));
		check("packed 4 = 011", bits(4, true).equals("011"));
		check("packed 5 = 10000", bits(5, true).equals("10000"));
		check("packed 12 = 10111", bits(12, true).equals("10111"));
		check("packed 13 = 1100000", bits(13, true).equals("1100000"));
		check("packed 28 = 1101111", bits(28, true).equals("1101111"));
		check("packed 29 = 111000000", bits(29, true).equals("111000000"));

		BitWriter wy = new BitWriter();
		BitWriter pk = new BitWriter();
		long[] values = new long[6000];
		for (int i = 0; i < 5000; i++) {
			values[i] = i + 1;
		}
		for (int i = 5000; i < 6000; i++) {
			values[i] = (1L << 40) + i;
		}
		for (long x : values) {
			wy.writeWyle(x);
			pk.writeWylePacked(x);
		}
		BitReader wr = new BitReader(wy.toByteArray(), 0);
		BitReader pr = new BitReader(pk.toByteArray(), 0);
		boolean ok = true;
		for (long x : values) {
			ok &= wr.readWyle() == x;
			ok &= pr.readWylePacked() == x;
		}
		check("wyle round trip", ok);

		// 詰めた形は、どの値でも、元の形より長くならない
		boolean packedNotLonger = true;
		for (int x = 1; x <= 100000; x++) {
			BitWriter a = new BitWriter();
			BitWriter b = new BitWriter();
			a.writeWyle(x);
			b.writeWylePacked(x);
			packedNotLonger &= b.bitCount() <= a.bitCount();
		}
		check("packed is not longer than wyle", packedNotLonger);
	}

	/** x を Wyle 符号 (詰めた形なら packed) にしたビット列。 */
	private static String bits(long x, boolean packed) {
		BitWriter w = new BitWriter();
		if (packed) {
			w.writeWylePacked(x);
		}
		else {
			w.writeWyle(x);
		}
		int n = (int) w.bitCount();
		byte[] bytes = w.toByteArray();
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < n; i++) {
			sb.append((bytes[i / 8] >> (7 - i % 8)) & 1);
		}
		return sb.toString();
	}

	private static void testNary() {
		check("nary length N=3 5 digits", NaryCodec.byteLength(3, 5) == 1);
		check("nary length N=2 8 digits", NaryCodec.byteLength(2, 8) == 1);
		check("nary length N=2 9 digits", NaryCodec.byteLength(2, 9) == 2);
		check("nary length N=1", NaryCodec.byteLength(1, 1000) == 0);
		check("nary length N=256 3 digits", NaryCodec.byteLength(256, 3) == 3);
		check("nary length no digits", NaryCodec.byteLength(5, 0) == 0);

		// 先頭の桁が最上位: 1 * 9 + 0 * 3 + 2 = 11
		check("nary bytes", Arrays.equals(NaryCodec.toBytes(new int[] { 1, 0, 2 }, 3), new byte[] { 11 }));

		Random random = new Random(7);
		int[] ns = { 2, 3, 5, 7, 10, 255, 256, 300, 4096, 65536 };
		boolean ok = true;
		for (int n : ns) {
			for (int count : new int[] { 0, 1, 2, 3, 4, 5, 10, 31, 32, 33, 100, 1000 }) {
				int[] digits = new int[count];
				for (int i = 0; i < count; i++) {
					digits[i] = random.nextInt(n);
				}
				byte[] bin = NaryCodec.toBytes(digits, n);
				ok &= bin.length == NaryCodec.byteLength(n, count);
				ok &= Arrays.equals(NaryCodec.fromBytes(bin, n, count), digits);
			}
		}
		check("nary round trip", ok);

		// 最大値 (すべて N - 1) と最小値 (すべて 0)
		int[] max = new int[50];
		Arrays.fill(max, 2);
		check("nary max", Arrays.equals(NaryCodec.fromBytes(NaryCodec.toBytes(max, 3), 3, 50), max));
		check("nary zero", Arrays.equals(NaryCodec.fromBytes(NaryCodec.toBytes(new int[50], 3), 3, 50), new int[50]));

		byte[] over = new byte[NaryCodec.byteLength(3, 5)];
		Arrays.fill(over, (byte) 0xFF);
		check("nary out of range", throwsIllegalArgument(new Runnable() {
			public void run() {
				NaryCodec.fromBytes(over, 3, 5);
			}
		}));
	}

	// ---- 列の符号化 ----

	private static void roundTrip(String name, Kind kind, List<byte[]> values, int unit) {
		byte[] payload;
		try {
			payload = ColumnCodec.encode(kind, values, unit);
		} catch (RuntimeException e) {
			check(name + " " + kind + " (encode exception: " + e + ")", false);
			return;
		}
		List<byte[]> decoded;
		try {
			decoded = ColumnCodec.decode(payload, unit);
		} catch (RuntimeException e) {
			check(name + " " + kind + " (decode exception: " + e + ")", false);
			return;
		}
		check(name + " " + kind, same(values, decoded));
	}

	private static void roundTripAll(String name, List<byte[]> values, int unit) {
		for (Kind kind : Kind.values()) {
			roundTrip(name, kind, values, unit);
		}
		byte[] best = ColumnCodec.encodeBest(values, unit);
		check(name + " best", same(values, ColumnCodec.decode(best, unit)));
	}

	private static List<byte[]> pick(Random random, List<byte[]> pool, int count, int meanRun) {
		List<byte[]> values = new ArrayList<byte[]>();
		while (values.size() < count) {
			byte[] v = pool.get(random.nextInt(pool.size()));
			int run = 1 + (meanRun <= 1 ? 0 : random.nextInt(2 * meanRun));
			for (int i = 0; i < run && values.size() < count; i++) {
				values.add(v);
			}
		}
		return values;
	}

	private static void testColumnCodec() {
		roundTripAll("empty", new ArrayList<byte[]>(), 1);
		roundTripAll("single", list("a"), 1);
		roundTripAll("single empty string", list(""), 1);
		roundTripAll("same value", Arrays.asList(list("x").get(0), list("x").get(0), list("x").get(0)), 1);
		roundTripAll("two values", list("a", "b", "a", "b", "b", "b", "a"), 1);
		roundTripAll("with empty strings", list("", "a", "", "", "b", ""), 1);
		roundTripAll("japanese", list("東京都", "大阪府", "東京都", "東京都"), 1);

		// 仕様どおりの形式になっていること: N = 3, 5 レコード
		byte[] payload = ColumnCodec.encode(Kind.ENUM, list("a", "b", "c", "a", "b"), 1);
		// 形式 1, N 1, "a\0b\0c\0" 6, レコード数 1, 3 進数 5 桁 (0 1 2 0 1 = 0*81+1*27+2*9+0*3+1 = 46) 1 バイト
		check("enum layout", Arrays.equals(payload,
				new byte[] { 1, 3, 'a', 0, 'b', 0, 'c', 0, 5, 46 }));

		// ラン: a a a b b c → ラン長 3, 2, 1 (ガンマ: 011 010 1 → 0110 1010 → 0x6A)、値 0 1 2 (3 進 3 桁 = 5)
		byte[] rle = ColumnCodec.encode(Kind.ENUM_RLE, list("a", "a", "a", "b", "b", "c"), 1);
		check("enum rle layout", Arrays.equals(rle,
				new byte[] { 2, 3, 'a', 0, 'b', 0, 'c', 0, 6, 0x6A, 5 }));

		// Wyle: ラン長 3, 2, 1 = 010 001 000 -> 0100 0100 0 (詰めた形も 1-4 は同じ)
		List<byte[]> runs = list("a", "a", "a", "b", "b", "c");
		check("enum rle wyle layout", Arrays.equals(ColumnCodec.encode(Kind.ENUM_RLE_WYLE, runs, 1),
				new byte[] { 3, 3, 'a', 0, 'b', 0, 'c', 0, 6, 0x44, 0x00, 5 }));
		check("enum rle wyle packed layout", Arrays.equals(ColumnCodec.encode(Kind.ENUM_RLE_WYLE_PACKED, runs, 1),
				new byte[] { 4, 3, 'a', 0, 'b', 0, 'c', 0, 6, 0x44, 0x00, 5 }));

		// ゼロ終端にできない値
		List<byte[]> withZero = new ArrayList<byte[]>();
		withZero.add(new byte[] { 'a', 0, 'b' });
		withZero.add(new byte[] { 'c' });
		check("cannot enumerate zero byte", !ColumnCodec.canEnumerate(withZero, 1));
		check("enum throws for zero byte", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.encode(Kind.ENUM, withZero, 1);
			}
		}));
		check("best falls back to raw", same(withZero, ColumnCodec.decode(ColumnCodec.encodeBest(withZero, 1), 1)));
		check("encodeOrRaw falls back", same(withZero, ColumnCodec.decode(ColumnCodec.encodeOrRaw(Kind.ENUM_RLE, withZero, 1), 1)));

		// UTF-16 (unit 2): 1 バイトの 0 を含んでもよいが、2 バイト単位の 0 は含めない
		List<byte[]> utf16 = new ArrayList<byte[]>();
		utf16.add("ab".getBytes(Charset.forName("UTF-16LE")));
		utf16.add("東京".getBytes(Charset.forName("UTF-16LE")));
		utf16.add("ab".getBytes(Charset.forName("UTF-16LE")));
		check("enumerate utf-16", ColumnCodec.canEnumerate(utf16, 2));
		check("cannot enumerate utf-16 as unit 1", !ColumnCodec.canEnumerate(utf16, 1));
		roundTripAll("utf-16", utf16, 2);

		List<byte[]> odd = new ArrayList<byte[]>();
		odd.add(new byte[] { 'a', 0, 'b' });
		check("cannot enumerate odd length utf-16", !ColumnCodec.canEnumerate(odd, 2));

		// 種類数が多い
		Random random = new Random(11);
		List<byte[]> pool = new ArrayList<byte[]>();
		for (int i = 0; i < 300; i++) {
			pool.add(b("value" + i));
		}
		roundTripAll("300 values", pick(random, pool, 2000, 1), 1);
	}

	private static int smallest(List<byte[]> values) {
		int best = Integer.MAX_VALUE;
		for (Kind kind : Kind.values()) {
			best = Math.min(best, ColumnCodec.encode(kind, values, 1).length);
		}
		return best;
	}

	private static List<byte[]> weighted(Random random, List<byte[]> pool, double[] weights, int count) {
		List<byte[]> values = new ArrayList<byte[]>();
		while (values.size() < count) {
			double x = random.nextDouble();
			int k = 0;
			while (k < weights.length - 1 && x >= weights[k]) {
				x -= weights[k];
				k++;
			}
			values.add(pool.get(k));
		}
		return values;
	}

	private static List<byte[]> weightedRuns(Random random, List<byte[]> pool, double[] weights, int count, int meanRun) {
		List<byte[]> values = new ArrayList<byte[]>();
		while (values.size() < count) {
			byte[] v = weighted(random, pool, weights, 1).get(0);
			int run = 1 + random.nextInt(2 * meanRun);
			for (int i = 0; i < run && values.size() < count; i++) {
				values.add(v);
			}
		}
		return values;
	}

	private static void testHuffman() {
		check("huffman lengths", Arrays.equals(Huffman.lengths(new long[] { 4, 2, 1, 1 }), new int[] { 1, 2, 3, 3 }));

		// 正準ハフマン: a=0, b=10, c=110, d=111 -> 0000 10 10 110 111 -> 0x0A, 0xDC
		byte[] payload = ColumnCodec.encode(Kind.ENUM_HUFFMAN, list("a", "a", "a", "a", "b", "b", "c", "d"), 1);
		check("huffman layout", Arrays.equals(payload, new byte[] { 5, 4, 3, 1, 1, 2, 'a', 0, 'b', 0, 'c', 0, 'd', 0, 8,
				0x0A, (byte) 0xDC }));

		// 種類が 1 つ以下の場合は、ビット列が無い
		roundTrip("huffman single value", Kind.ENUM_HUFFMAN, list("x", "x", "x"), 1);
		roundTrip("huffman empty", Kind.ENUM_HUFFMAN, new ArrayList<byte[]>(), 1);
		check("huffman single value has no bit stream", ColumnCodec.encode(Kind.ENUM_HUFFMAN, list("x", "x", "x"), 1).length == 5);

		// 偏りのある分布: ハフマン符号は ENUM より小さく、エントロピー + 1 ビット以内
		Random random = new Random(17);
		List<byte[]> pool = list("a", "b", "c", "d", "e");
		double[] weights = { 0.7, 0.1, 0.1, 0.05, 0.05 };
		int m = 100000;
		List<byte[]> skewed = weighted(random, pool, weights, m);
		int huffman = ColumnCodec.encode(Kind.ENUM_HUFFMAN, skewed, 1).length;
		int enumSize = ColumnCodec.encode(Kind.ENUM, skewed, 1).length;
		double entropy = 0;
		for (double p : weights) {
			entropy -= p * Math.log(p) / Math.log(2);
		}
		System.out.println("skewed 5 values (100000 records): huffman " + huffman + ", enum " + enumSize + ", entropy "
				+ (int) (entropy * m / 8) + " bytes");
		check("huffman < enum for a skewed column", huffman < enumSize);
		check("huffman is within entropy + 1 bit", huffman <= (entropy + 1) * m / 8 + 40);
		roundTrip("huffman skewed", Kind.ENUM_HUFFMAN, skewed, 1);
		check("best picks huffman for a skewed column", ColumnCodec.encodeBest(skewed, 1)[0] == Kind.ENUM_HUFFMAN.id);

		// 等確率: ENUM のほうが小さい
		List<byte[]> equal = weighted(random, pool, new double[] { 0.2, 0.2, 0.2, 0.2, 0.2 }, m);
		check("enum < huffman for equal probabilities", ColumnCodec.encode(Kind.ENUM, equal, 1).length
				< ColumnCodec.encode(Kind.ENUM_HUFFMAN, equal, 1).length);

		// 深い符号: フィボナッチ数の頻度 (符号長が 19 まで伸びる)
		List<byte[]> deep = new ArrayList<byte[]>();
		int fa = 1;
		int fb = 1;
		for (int i = 0; i < 20; i++) {
			for (int j = 0; j < fa; j++) {
				deep.add(b("v" + i));
			}
			int next = fa + fb;
			fa = fb;
			fb = next;
		}
		Collections.shuffle(deep, random);
		roundTrip("huffman deep codes", Kind.ENUM_HUFFMAN, deep, 1);

		// 2 種類で偏り: ハフマンは 1 レコード 1 ビットで、ENUM とほぼ同じ
		List<byte[]> two = weighted(random, list("x", "y"), new double[] { 0.9, 0.1 }, m);
		int twoHuffman = ColumnCodec.encode(Kind.ENUM_HUFFMAN, two, 1).length;
		int twoEnum = ColumnCodec.encode(Kind.ENUM, two, 1).length;
		check("two values: huffman is about the same as enum (" + twoHuffman + " vs " + twoEnum + ")",
				Math.abs(twoHuffman - twoEnum) <= 8);

		// ハフマン + ランレングス: a a a b b c → ラン長 3, 2, 1 (011 010 1 -> 0x6A)、ランの値 a b c のハフマン符号 (c=0, a=10, b=11 -> 10110 -> 0xB0)
		byte[] huffmanRle = ColumnCodec.encode(Kind.ENUM_HUFFMAN_RLE, list("a", "a", "a", "b", "b", "c"), 1);
		check("huffman rle layout", Arrays.equals(huffmanRle, new byte[] { 6, 3, 2, 1, 2, 'c', 0, 'a', 0, 'b', 0, 6, 0x6A,
				(byte) 0xB0 }));
		roundTrip("huffman rle single value", Kind.ENUM_HUFFMAN_RLE, list("x", "x", "x"), 1);
		check("huffman rle single value: run length only", ColumnCodec.encode(Kind.ENUM_HUFFMAN_RLE, list("x", "x", "x"), 1).length == 6);
		roundTrip("huffman rle empty", Kind.ENUM_HUFFMAN_RLE, new ArrayList<byte[]>(), 1);

		// 偏りとランの両方がある列: ENUM_HUFFMAN_RLE 系が、ENUM_RLE 系と ENUM_HUFFMAN のどちらよりも小さい
		List<byte[]> skewedRuns = weightedRuns(random, pool, weights, m, 8);
		int hr = ColumnCodec.encode(Kind.ENUM_HUFFMAN_RLE_WYLE_PACKED, skewedRuns, 1).length;
		int rleOnly = ColumnCodec.encode(Kind.ENUM_RLE_WYLE_PACKED, skewedRuns, 1).length;
		int huffmanOnly = ColumnCodec.encode(Kind.ENUM_HUFFMAN, skewedRuns, 1).length;
		System.out.println("skewed 5 values with runs (mean 8, 100000 records): huffman+rle " + hr + ", rle " + rleOnly
				+ ", huffman " + huffmanOnly + ", enum " + ColumnCodec.encode(Kind.ENUM, skewedRuns, 1).length + " bytes");
		check("huffman+rle < rle (" + hr + " < " + rleOnly + ")", hr < rleOnly);
		check("huffman+rle < huffman (" + hr + " < " + huffmanOnly + ")", hr < huffmanOnly);
		for (Kind kind : new Kind[] { Kind.ENUM_HUFFMAN_RLE, Kind.ENUM_HUFFMAN_RLE_WYLE, Kind.ENUM_HUFFMAN_RLE_WYLE_PACKED }) {
			roundTrip("huffman rle skewed", kind, skewedRuns, 1);
		}
		byte[] best = ColumnCodec.encodeBest(skewedRuns, 1);
		check("best picks huffman+rle", best[0] >= Kind.ENUM_HUFFMAN_RLE.id && best.length == hr || best.length < hr);

		// 重なっている符号長の表: N = 3, 最大符号長 1, 符号長 1 の記号 3 個
		check("huffman bad table", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 5, 3, 1, 3, 'a', 0, 'b', 0, 'c', 0, 1, 0 }, 1);
			}
		}));
	}

	private static void testSizes() {
		Random random = new Random(3);

		// 長いランが多い列: ENUM_RLE が最小
		List<byte[]> pool = new ArrayList<byte[]>(list("red", "green", "blue", "black", "white"));
		List<byte[]> longRuns = pick(random, pool, 20000, 100);
		int raw = ColumnCodec.encode(Kind.RAW, longRuns, 1).length;
		int e = ColumnCodec.encode(Kind.ENUM, longRuns, 1).length;
		int rle = ColumnCodec.encode(Kind.ENUM_RLE, longRuns, 1).length;
		check("long runs: rle < enum < raw (" + rle + " < " + e + " < " + raw + ")", rle < e && e < raw);

		// ランのない、確率の等しい 3 値: ENUM が ENUM_RLE より小さい。理論値は 1 レコードあたり log2(3) ビット
		List<byte[]> three = pick(random, list("x", "y", "z"), 20000, 1);
		int e3 = ColumnCodec.encode(Kind.ENUM, three, 1).length;
		int r3 = ColumnCodec.encode(Kind.ENUM_RLE, three, 1).length;
		check("no runs: enum < rle (" + e3 + " < " + r3 + ")", e3 < r3);
		double ideal = 20000 * Math.log(3) / Math.log(2) / 8;
		check("enum is close to log2(3) bits per record (" + e3 + " vs " + (int) ideal + ")", e3 < ideal + 20);

		// encodeBest は、使える形式のうちで最小
		check("best is the smallest", ColumnCodec.encodeBest(longRuns, 1).length == smallest(longRuns));
		check("best for 3 values", ColumnCodec.encodeBest(three, 1).length == smallest(three));

		// ラン長の符号を比べる (平均ラン長ごとの ENUM_RLE 系 3 種のサイズ)
		System.out.println("run code sizes (100000 records, 5 values): mean run, gamma / wyle / wyle packed");
		for (int meanRun : new int[] { 2, 3, 5, 10, 30, 100, 1000 }) {
			List<byte[]> column = pick(random, pool, 100000, meanRun);
			System.out.println("  " + meanRun + ": " + ColumnCodec.encode(Kind.ENUM_RLE, column, 1).length + " / "
					+ ColumnCodec.encode(Kind.ENUM_RLE_WYLE, column, 1).length + " / "
					+ ColumnCodec.encode(Kind.ENUM_RLE_WYLE_PACKED, column, 1).length);
		}

		// ほとんど異なる値: RAW が選ばれる (文字列の部分は Deflate で圧縮されることがある)
		List<byte[]> unique = new ArrayList<byte[]>();
		for (int i = 0; i < 500; i++) {
			unique.add(b("unique-value-" + i));
		}
		byte[] u = ColumnCodec.encodeBest(unique, 1);
		check("unique values: raw", (u[0] & ~ColumnCodec.DEFLATE_FLAG) == Kind.RAW.id);
	}

	private static void testCorrupt() {
		Random random = new Random(5);
		List<byte[]> pool = new ArrayList<byte[]>(list("aa", "bb", "cc"));
		List<byte[]> values = pick(random, pool, 40, 3);
		for (Kind kind : Kind.values()) {
			byte[] payload = ColumnCodec.encode(kind, values, 1);
			boolean ok = true;
			for (int len = 0; len < payload.length; len++) {
				byte[] truncated = Arrays.copyOf(payload, len);
				ok &= throwsIllegalArgument(new Runnable() {
					public void run() {
						ColumnCodec.decode(truncated, 1);
					}
				});
			}
			check("truncated " + kind, ok);

			byte[] extra = Arrays.copyOf(payload, payload.length + 1);
			check("trailing data " + kind, throwsIllegalArgument(new Runnable() {
				public void run() {
					ColumnCodec.decode(extra, 1);
				}
			}));
		}

		// 壊れたデータで、IllegalArgumentException 以外の例外や無限ループにならない
		boolean noOther = true;
		for (int i = 0; i < 3000; i++) {
			byte[] junk = new byte[random.nextInt(30)];
			random.nextBytes(junk);
			if (junk.length > 0) {
				junk[0] = (byte) random.nextInt(10);
			}
			try {
				ColumnCodec.decode(junk, 1);
			} catch (IllegalArgumentException e) {
				// 期待どおり
			} catch (RuntimeException e) {
				noOther = false;
				System.out.println("unexpected: " + e);
			}
		}
		check("junk data", noOther);
	}

	private static void testColumnRandom() {
		Random random = new Random(20260501L);
		int[] alphabet = { 0, 1, 'a', 'b', 0xFF };
		boolean ok = true;
		for (int iteration = 0; iteration < 3000; iteration++) {
			int unit = random.nextBoolean() ? 1 : 2;
			List<byte[]> pool = new ArrayList<byte[]>();
			int poolSize = 1 + random.nextInt(6);
			for (int i = 0; i < poolSize; i++) {
				byte[] v = new byte[random.nextInt(4) * (random.nextInt(4) == 0 ? 1 : unit)];
				for (int j = 0; j < v.length; j++) {
					v[j] = (byte) alphabet[random.nextInt(alphabet.length)];
				}
				pool.add(v);
			}
			List<byte[]> values = pick(random, pool, random.nextInt(60), 1 + random.nextInt(5));

			boolean canEnum = ColumnCodec.canEnumerate(values, unit);
			for (Kind kind : Kind.values()) {
				if (kind != Kind.RAW && !canEnum) {
					ok &= throwsIllegalArgument(new Runnable() {
						public void run() {
							ColumnCodec.encode(kind, values, unit);
						}
					});
					continue;
				}
				try {
					byte[] payload = ColumnCodec.encode(kind, values, unit);
					ok &= same(values, ColumnCodec.decode(payload, unit));
				} catch (RuntimeException e) {
					ok = false;
					System.out.println("random column #" + iteration + " " + kind + ": " + e);
				}
			}
			ok &= same(values, ColumnCodec.decode(ColumnCodec.encodeBest(values, unit), unit));
		}
		check("random columns", ok);
	}

	private static void testPerformance() {
		Random random = new Random(1);
		List<byte[]> pool = new ArrayList<byte[]>(list("a", "bb", "ccc", "dddd", "eeeee"));
		List<byte[]> values = pick(random, pool, 300000, 1);

		for (Kind kind : Kind.values()) {
			long start = System.currentTimeMillis();
			byte[] payload = ColumnCodec.encode(kind, values, 1);
			long mid = System.currentTimeMillis();
			List<byte[]> decoded = ColumnCodec.decode(payload, 1);
			long end = System.currentTimeMillis();
			check("performance " + kind, same(values, decoded));
			System.out.println("300000 records, 5 values, " + kind + ": " + payload.length + " bytes, encode "
					+ (mid - start) + " ms, decode " + (end - mid) + " ms");
		}
	}

	// ---- カラムナー保存 ----

	private static void tableRoundTrip(String name, List<List<byte[]>> bodies, int unit) {
		for (boolean separate : new boolean[] { true, false }) {
			List<Kind> kinds = new ArrayList<Kind>();
			kinds.add(null);
			kinds.addAll(Arrays.asList(Kind.values()));
			for (Kind forced : kinds) {
				String label = name + " separate=" + separate + " forced=" + forced;
				try {
					byte[] data = ColumnarTable.encode(bodies, unit, separate, forced);
					check(label, sameTable(bodies, ColumnarTable.decode(data)));
				} catch (RuntimeException e) {
					check(label + " (exception: " + e + ")", false);
				}
			}
		}
	}

	/** CSV のバイト列から、カラムナー保存を経由して、元のバイト列に戻ることを確認する。 */
	private static void csvRoundTrip(String name, byte[] csv, String encode, char sep) {
		CsvDocument doc = CsvRawParser.parse(csv, encode, sep);
		CsvFormat format = CsvFormatAnalyzer.analyze(doc);
		List<List<byte[]>> bodies = CsvFormatAnalyzer.bodiesOf(doc);
		int unit = doc.encoding.unitSize;

		tableRoundTrip(name, bodies, unit);

		byte[] data = ColumnarTable.encode(bodies, unit, true, null);
		List<List<byte[]>> decoded = ColumnarTable.decode(data);
		check(name + " rebuild", Arrays.equals(format.rebuild(decoded), csv));
	}

	private static void testTable() throws Exception {
		csvRoundTrip("header and data", b("id,color,flag\r\n1,red,Y\r\n2,red,N\r\n3,blue,Y\r\n4,blue,Y\r\n"), "UTF-8", ',');
		csvRoundTrip("quoted", b("\"id\",\"name\"\n1,\"a,b\"\n2,\"c\"\"d\"\n3,e\n"), "UTF-8", ',');
		csvRoundTrip("ragged", b("a,b,c\n1,2\n3\n\n4,5,6,7\n"), "UTF-8", ',');
		csvRoundTrip("blank lines", b("\n\na,b\n\nc,d\n"), "UTF-8", ',');
		csvRoundTrip("no final newline", b("a,b\nc,d"), "UTF-8", ',');
		csvRoundTrip("header only", b("a,b\n"), "UTF-8", ',');
		csvRoundTrip("empty", b(""), "UTF-8", ',');
		csvRoundTrip("irregular", b("a\"b,c\n\"x\"y,z\n"), "UTF-8", ',');
		csvRoundTrip("tab", b("a\tb\n1\t2\n"), "UTF-8", '\t');

		csvRoundTrip("ms932", "\"都道府県\",\"性別\"\r\n\"東京都\",\"男\"\r\n\"大阪府\",\"女\"\r\n\"東京都\",\"女\"\r\n"
				.getBytes(Charset.forName("MS932")), "MS932", ',');

		byte[] utf16 = "都道府県,性別\r\n東京都,男\r\n大阪府,女\r\n東京都,女\r\n".getBytes(Charset.forName("UTF-16LE"));
		ByteArrayOutputStream bom = new ByteArrayOutputStream();
		bom.write(0xFF);
		bom.write(0xFE);
		bom.write(utf16, 0, utf16.length);
		csvRoundTrip("utf-16", bom.toByteArray(), "UTF-16", ',');

		File sample = new File("src/com/github/novisoftware/csvSampleData/SAMPLE1.csv");
		if (sample.exists()) {
			csvRoundTrip("sample1", Files.readAllBytes(sample.toPath()), "UTF-8", ',');
		}

		// 破損
		byte[] data = ColumnarTable.encode(CsvFormatAnalyzer.bodiesOf(CsvRawParser.parse(b("a,b\n1,2\n3,4\n"), "UTF-8", ',')), 1, true, null);
		boolean truncatedOk = true;
		for (int len = 0; len < data.length; len++) {
			byte[] truncated = Arrays.copyOf(data, len);
			truncatedOk &= throwsIllegalArgument(new Runnable() {
				public void run() {
					ColumnarTable.decode(truncated);
				}
			});
		}
		check("table truncated", truncatedOk);
		check("table bad header", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnarTable.decode(new byte[] { 0x21, 0, 0 });
			}
		}));
	}

	private static byte[] unit(int v, boolean big) {
		return big ? new byte[] { (byte) (v >> 8), (byte) v } : new byte[] { (byte) v, (byte) (v >> 8) };
	}

	private static void testTableRandom() {
		Random random = new Random(20260502L);
		int[] alphabet = { ',', ',', '"', '\r', '\n', '\n', 'a', 'b', ' ', 0x3042, 0x00, 0xFF };
		String[] encodes = { "UTF-8", "MS932", "UTF-16LE", "UTF-16BE" };
		boolean ok = true;
		for (String encode : encodes) {
			boolean utf16 = encode.startsWith("UTF-16");
			boolean big = !encode.equals("UTF-16LE");
			for (int iteration = 0; iteration < 1500; iteration++) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				int length = random.nextInt(60);
				for (int i = 0; i < length; i++) {
					int v = alphabet[random.nextInt(alphabet.length)];
					if (utf16) {
						byte[] u = unit(v, big);
						out.write(u, 0, 2);
					}
					else {
						out.write(v);
					}
				}
				if (utf16 && random.nextInt(8) == 0) {
					out.write(0x41);
				}
				byte[] csv = out.toByteArray();

				CsvDocument doc = CsvRawParser.parse(csv, encode, ',');
				CsvFormat format = CsvFormatAnalyzer.analyze(doc);
				List<List<byte[]>> bodies = CsvFormatAnalyzer.bodiesOf(doc);
				for (boolean separate : new boolean[] { true, false }) {
					for (Kind forced : new Kind[] { null, Kind.RAW, Kind.ENUM, Kind.ENUM_RLE }) {
						try {
							byte[] data = ColumnarTable.encode(bodies, doc.encoding.unitSize, separate, forced);
							List<List<byte[]>> decoded = ColumnarTable.decode(data);
							ok &= sameTable(bodies, decoded) && Arrays.equals(format.rebuild(decoded), csv);
						} catch (RuntimeException e) {
							ok = false;
							System.out.println("random table " + encode + " #" + iteration + ": " + e);
						}
					}
				}
			}
		}
		check("random tables", ok);
	}

	/** 列挙の多い、大きめの CSV で、サイズを比べる。 */
	private static void testSizeReport() {
		Random random = new Random(42);
		String[] colors = { "red", "green", "blue", "black", "white" };
		String[] sizes = { "S", "M", "L" };
		StringBuilder sb = new StringBuilder("id,color,size,flag,note\r\n");
		int colorIndex = 0;
		for (int i = 1; i <= 50000; i++) {
			if (random.nextInt(50) == 0) {
				colorIndex = random.nextInt(colors.length);
			}
			sb.append(i).append(',').append(colors[colorIndex]).append(',').append(sizes[random.nextInt(sizes.length)])
				.append(',').append(i % 200 < 120 ? "Y" : "N").append(',').append("note").append(random.nextInt(1000000)).append("\r\n");
		}
		byte[] csv = b(sb.toString());
		CsvDocument doc = CsvRawParser.parse(csv, "UTF-8", ',');
		List<List<byte[]>> bodies = CsvFormatAnalyzer.bodiesOf(doc);

		System.out.println("csv: " + csv.length + " bytes");
		for (Kind forced : new Kind[] { Kind.RAW, Kind.ENUM, Kind.ENUM_RLE, null }) {
			byte[] data = ColumnarTable.encode(bodies, 1, true, forced);
			check("size report " + forced, sameTable(bodies, ColumnarTable.decode(data)));
			System.out.println("  columnar (" + (forced == null ? "best per column" : forced.toString()) + "): " + data.length + " bytes");
		}
		byte[] best = ColumnarTable.encode(bodies, 1, true, null);
		check("columnar best is smaller than the csv", best.length < csv.length);
	}

	public static void main(String[] args) throws Exception {
		testIo();
		testWyle();
		testNary();
		testColumnCodec();
		testHuffman();
		testSizes();
		testCorrupt();
		testColumnRandom();
		testTable();
		testTableRandom();
		testPerformance();
		testSizeReport();

		System.out.println("passed: " + passed + ", failed: " + failed);
		if (failed > 0) {
			System.exit(1);
		}
	}
}
