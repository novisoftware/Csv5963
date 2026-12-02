package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * 数値の列 (NumericCodec) の自己検証テスト。 main で実行し、失敗があれば終了コード 1 で終わる。
 */
public class NumericTest {
	private static int passed = 0;
	private static int failed = 0;

	private static final Charset UTF8 = Charset.forName("UTF-8");
	private static final Charset MS932 = Charset.forName("MS932");
	private static final Charset UTF16LE = Charset.forName("UTF-16LE");
	private static final Charset UTF16BE = Charset.forName("UTF-16BE");

	private static void check(String name, boolean ok) {
		if (ok) {
			passed++;
		}
		else {
			failed++;
			System.out.println("FAIL: " + name);
		}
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

	private static int unit(Charset charset) {
		return charset.equals(UTF16LE) || charset.equals(UTF16BE) ? 2 : 1;
	}

	private static List<byte[]> bytes(Charset charset, String... values) {
		List<byte[]> list = new ArrayList<byte[]>();
		for (String v : values) {
			list.add(v.getBytes(charset));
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

	/** 数値の列として扱え、PACKED / DELTA の両方で往復できるか。 */
	private static boolean roundTrips(List<byte[]> values, Charset charset) {
		int unit = unit(charset);
		NumericCodec.Parsed p = NumericCodec.parse(values, unit, charset);
		if (p == null) {
			return false;
		}
		for (int id : new int[] { NumericCodec.PACKED, NumericCodec.DELTA }) {
			if (!same(values, NumericCodec.decode(NumericCodec.encode(p, id), unit))) {
				return false;
			}
		}
		byte[] best = ColumnCodec.encodeBest(values, unit, charset);
		return same(values, ColumnCodec.decode(best, unit, charset));
	}

	private static void testParse() {
		String[][] accepted = {
			{ "0" }, { "7", "0", "123", "-5" }, { "35.103004", "-1.500000", "0.000001" }, { "01000", "05094", "00000" },
			{ "001", "-012", "999" }, { "1", "22", "333" }, { "0.5", "10.5", "-3.0" }, { "100000000000000000" },
			{ "-999999999999999999" }, { "00", "01", "10" }, { "1.000", "2.500" },
		};
		for (String[] column : accepted) {
			check("accepted: " + Arrays.toString(column), roundTrips(bytes(UTF8, column), UTF8));
		}

		String[][] rejected = {
			{ "1", "01" }, { "1.5", "2" }, { "", "1" }, { "abc" }, { "-0" }, { "-0.0" }, { "+5" }, { "1e5" }, { " 5" }, { "5." },
			{ ".5" }, { "1234567890123456789" }, { "1.2.3" }, { "1,5" }, { "1", "x" }, { "1.5", "2.55" }, { "--1" }, { "- 1" },
			{ "12", "012" }, { "１２" },
		};
		for (String[] column : rejected) {
			check("rejected: " + Arrays.toString(column), NumericCodec.parse(bytes(UTF8, column), 1, null) == null);
		}
		check("empty column is not numeric", NumericCodec.parse(new ArrayList<byte[]>(), 1, null) == null);

		// UTF-16 は、バイト順を決める charset が必要
		for (Charset charset : new Charset[] { UTF16LE, UTF16BE }) {
			check(charset + " numbers", roundTrips(bytes(charset, "35.5", "-12.0", "0.1"), charset));
			check(charset + " without charset is not numeric", NumericCodec.parse(bytes(charset, "1", "2"), 2, null) == null);
			check(charset + " odd byte length is not numeric", NumericCodec.parse(Arrays.asList(new byte[] { '1' }), 2, charset) == null);
		}
		check("UTF-16LE data read as UTF-16BE is not numeric", NumericCodec.parse(bytes(UTF16LE, "12", "34"), 2, UTF16BE) == null);
		check("MS932 numbers", roundTrips(bytes(MS932, "1", "-2", "3.5".substring(0, 1)), MS932));
	}

	private static String format(long n, int scale, int width) {
		String digits = Long.toString(Math.abs(n));
		while (digits.length() < scale + 1) {
			digits = "0" + digits;
		}
		String intPart = digits.substring(0, digits.length() - scale);
		while (intPart.length() < width) {
			intPart = "0" + intPart;
		}
		return (n < 0 ? "-" : "") + intPart + (scale > 0 ? "." + digits.substring(digits.length() - scale) : "");
	}

	private static void testRandomColumns() {
		Random random = new Random(101);
		Charset[] charsets = { UTF8, MS932, UTF16LE, UTF16BE };
		boolean ok = true;
		for (int iteration = 0; iteration < 3000; iteration++) {
			Charset charset = charsets[random.nextInt(charsets.length)];
			int scale = random.nextInt(8);
			int width = random.nextInt(3) == 0 ? 1 + random.nextInt(6) : 0;
			int digitsLimit = 18 - scale;
			long magnitude = (long) Math.pow(10, 1 + random.nextInt(Math.max(1, Math.min(17, digitsLimit + scale))));
			boolean negative = random.nextBoolean();
			int rows = 1 + random.nextInt(60);
			int mode = random.nextInt(5);

			List<byte[]> values = new ArrayList<byte[]>();
			long current = (long) (random.nextDouble() * magnitude);
			for (int i = 0; i < rows; i++) {
				switch (mode) {
				case 0:
					current = (long) (random.nextDouble() * magnitude);
					break;
				case 1:
					current += random.nextInt(1000);
					break;
				case 2:
					current += random.nextInt(2001) - 1000;
					break;
				case 3:
					current = random.nextBoolean() ? 0 : magnitude - 1;
					break;
				default:
					break;
				}
				long n = Math.min(current, 999_999_999_999_999_999L);
				if (n > 0 && !negative) {
					n = Math.abs(n);
				}
				if (negative) {
					n = -Math.abs(n);
				}
				values.add(format(n, scale, width).getBytes(charset));
			}
			try {
				NumericCodec.Parsed p = NumericCodec.parse(values, unit(charset), charset);
				if (p == null) {
					// 桁数が 18 を超える値や、0 埋めの桁数がそろわない値は、数値として扱わなくてよい
					boolean tooLong = width > 0;
					for (byte[] v : values) {
						tooLong |= new String(v, charset).replace("-", "").replace(".", "").length() > NumericCodec.MAX_DIGITS;
					}
					ok &= tooLong;
					if (!tooLong) {
						System.out.println("not parsed: " + new String(values.get(0), charset));
					}
				}
				else {
					ok &= roundTrips(values, charset);
				}
			} catch (RuntimeException e) {
				ok = false;
				System.out.println("random column #" + iteration + " " + charset + ": " + e);
			}
		}
		check("random numeric columns", ok);

		// 差が大きい列 (エスケープ)、定数、1 レコード
		List<byte[]> jumps = new ArrayList<byte[]>();
		for (int i = 0; i < 200; i++) {
			jumps.add((i % 2 == 0 ? "0" : "99999999999999999").getBytes(UTF8));
		}
		check("huge jumps", roundTrips(jumps, UTF8));
		check("constant", roundTrips(bytes(UTF8, "42", "42", "42", "42"), UTF8));
		check("single", roundTrips(bytes(UTF8, "-7.25"), UTF8));
		List<byte[]> small = new ArrayList<byte[]>();
		for (int i = 0; i < 100; i++) {
			small.add(String.valueOf(i < 50 ? 5 : 5000000000L * i).getBytes(UTF8));
		}
		check("small deltas followed by large deltas", roundTrips(small, UTF8));
	}

	private static void testSizes() {
		Random random = new Random(111);

		// 緯度のような、小数点以下 6 桁の数値 (ランダムウォーク + 場所ごとの飛び)
		List<byte[]> lat = new ArrayList<byte[]>();
		long current = 35_100_000;
		for (int i = 0; i < 3867; i++) {
			current += i % 3 == 0 ? random.nextInt(40000) - 20000 : random.nextInt(1600) - 800;
			current = Math.max(35_041_674, Math.min(35_263_935, current));
			lat.add(format(current, 6, 0).getBytes(UTF8));
		}
		int text = ColumnCodec.encode(ColumnCodec.Kind.RAW, lat, 1, null, null, true).length;
		byte[] best = ColumnCodec.encodeBest(lat, 1, UTF8);
		System.out.println("3867 coordinates (6 decimals): text + Deflate " + text + " bytes, numeric " + best.length + " bytes (kind " + (best[0] & 0xFF) + ")");
		check("numeric is smaller than text + Deflate", NumericCodec.isNumeric(best[0] & 0xFF) && best.length < text);

		// 増える数の列は、差分が小さい
		List<byte[]> codes = new ArrayList<byte[]>();
		long code = 1000;
		for (int i = 0; i < 2000; i++) {
			code += 1 + random.nextInt(6);
			codes.add(format(code, 0, 5).getBytes(UTF8));
		}
		NumericCodec.Parsed p = NumericCodec.parse(codes, 1, null);
		int packed = NumericCodec.encode(p, NumericCodec.PACKED).length;
		int delta = NumericCodec.encode(p, NumericCodec.DELTA).length;
		System.out.println("2000 increasing codes: packed " + packed + " bytes, delta " + delta + " bytes");
		check("delta is smaller for increasing numbers", delta < packed);

		// 定数列は、レコード数に依存しない
		List<byte[]> constant = new ArrayList<byte[]>();
		for (int i = 0; i < 100000; i++) {
			constant.add("12345".getBytes(UTF8));
		}
		int constantSize = NumericCodec.encode(NumericCodec.parse(constant, 1, null), NumericCodec.PACKED).length;
		check("constant column is tiny (" + constantSize + " bytes)", constantSize < 16);

		// 数字でない列は、数値の形式を使わない
		List<byte[]> words = bytes(UTF8, "a", "b", "c", "a", "b");
		check("words are not numeric", !NumericCodec.isNumeric(ColumnCodec.encodeBest(words, 1, UTF8)[0] & 0xFF));
	}

	private static void testCorrupt() {
		Random random = new Random(121);
		List<byte[]> values = new ArrayList<byte[]>();
		long current = 35_000_000;
		for (int i = 0; i < 200; i++) {
			current += random.nextInt(2000) - 1000;
			values.add(format(current, 6, 0).getBytes(UTF8));
		}
		NumericCodec.Parsed p = NumericCodec.parse(values, 1, null);

		for (int id : new int[] { NumericCodec.PACKED, NumericCodec.DELTA }) {
			final byte[] payload = NumericCodec.encode(p, id);
			boolean truncated = true;
			for (int len = 0; len < payload.length; len++) {
				final byte[] prefix = Arrays.copyOf(payload, len);
				truncated &= throwsIllegalArgument(new Runnable() {
					public void run() {
						ColumnCodec.decode(prefix, 1, UTF8);
					}
				});
			}
			check("truncated numeric column " + id, truncated);

			boolean noOther = true;
			for (int i = 0; i < 20000; i++) {
				byte[] junk = payload.clone();
				int flips = 1 + random.nextInt(3);
				for (int f = 0; f < flips; f++) {
					junk[random.nextInt(Math.min(junk.length, 40))] ^= 1 << random.nextInt(8);
				}
				try {
					ColumnCodec.decode(junk, 1, UTF8);
				} catch (IllegalArgumentException e) {
					// 期待どおり
				} catch (RuntimeException e) {
					noOther = false;
					System.out.println("unexpected: " + e);
				}
			}
			check("damaged numeric column " + id, noOther);
		}

		boolean noOther = true;
		for (int i = 0; i < 20000; i++) {
			byte[] junk = new byte[1 + random.nextInt(40)];
			random.nextBytes(junk);
			junk[0] = (byte) (11 + random.nextInt(3));
			if (junk.length > 1 && random.nextBoolean()) {
				junk[1] = 0;
			}
			try {
				ColumnCodec.decode(junk, 1, UTF8);
			} catch (IllegalArgumentException e) {
				// 期待どおり
			} catch (RuntimeException e) {
				noOther = false;
				System.out.println("unexpected: " + e);
			}
		}
		check("junk numeric columns", noOther);

		check("unknown numeric kind fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 13, 0, 0, 0, 1, 0 }, 1, UTF8);
			}
		}));
		check("too many decimals fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 11, 0, 19, 0, 1, 0, 0 }, 1, UTF8);
			}
		}));
		check("big-endian flag with unit 1 fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 11, 1, 0, 0, 1, 0, 0 }, 1, UTF8);
			}
		}));
		check("huge record count fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 12, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x07, 0, 0 }, 1, UTF8);
			}
		}));
	}

	private static void testTables() {
		Random random = new Random(131);
		String[] names = new String[300];
		for (int i = 0; i < names.length; i++) {
			names[i] = "停留所" + i;
		}
		for (Charset charset : new Charset[] { UTF8, MS932, UTF16LE, UTF16BE }) {
			List<List<byte[]>> bodies = new ArrayList<List<byte[]>>();
			bodies.add(bytes(charset, "名称", "コード", "緯度", "経度", "メモ"));
			long lat = 35_100_000;
			long lon = 136_900_000;
			for (int i = 0; i < 500; i++) {
				int stop = random.nextInt(names.length);
				lat += random.nextInt(2001) - 1000;
				lon += random.nextInt(2001) - 1000;
				bodies.add(bytes(charset, names[stop], format(1000 + stop * 5, 0, 5), format(lat, 6, 0), format(lon, 6, 0),
						random.nextInt(10) == 0 ? "" : "x" + random.nextInt(3)));
			}
			// 列数が少ないレコード
			bodies.add(bytes(charset, "不明", "00000"));
			for (boolean separate : new boolean[] { true, false }) {
				byte[] data = ColumnarTable.encode(bodies, unit(charset), separate, null, charset);
				check(charset + " table with numeric columns (separate " + separate + ")",
						sameTable(bodies, ColumnarTable.decode(data, charset)));
			}
			byte[] without = ColumnarTable.encode(bodies, unit(charset), true, ColumnCodec.Kind.RAW);
			byte[] with = ColumnarTable.encode(bodies, unit(charset), true, null, charset);
			System.out.println(charset + " table, 500 rows: all RAW " + without.length + " bytes, best " + with.length + " bytes");
		}

		StringBuilder csv = new StringBuilder("id,lat,lon\r\n");
		long lat = 35_100_000;
		for (int i = 0; i < 1000; i++) {
			lat += random.nextInt(2001) - 1000;
			csv.append(format(i, 0, 4)).append(',').append(format(lat, 6, 0)).append(',').append(format(136_900_000 + i, 6, 0)).append("\r\n");
		}
		byte[] data = csv.toString().getBytes(UTF8);
		byte[] packed = CsvCompressor.compress(data, "UTF-8");
		check("numeric csv round trip", Arrays.equals(CsvCompressor.decompress(packed), data));
		System.out.println("numeric csv: " + data.length + " -> " + packed.length + " bytes");
	}

	public static void main(String[] args) {
		testParse();
		testRandomColumns();
		testSizes();
		testCorrupt();
		testTables();

		System.out.println("passed: " + passed + ", failed: " + failed);
		if (failed > 0) {
			System.exit(1);
		}
	}
}
