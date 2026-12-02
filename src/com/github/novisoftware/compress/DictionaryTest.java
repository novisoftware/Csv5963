package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import com.github.novisoftware.compress.ColumnCodec.Kind;
import com.github.novisoftware.compress.StandardDictionaries.Match;
import com.github.novisoftware.csv.CsvDocument;
import com.github.novisoftware.csv.CsvFormat;
import com.github.novisoftware.csv.CsvFormatAnalyzer;
import com.github.novisoftware.csv.CsvRawParser;

/**
 * 標準辞書と、列どうしの共有の自己検証テスト。 main で実行し、失敗があれば終了コード 1 で終わる。
 */
public class DictionaryTest {
	private static int passed = 0;
	private static int failed = 0;

	private static final Charset UTF8 = Charset.forName("UTF-8");
	private static final Charset MS932 = Charset.forName("MS932");
	private static final Charset UTF16LE = Charset.forName("UTF-16LE");
	private static final Charset UTF16BE = Charset.forName("UTF-16BE");

	/** (ID, 版) ごとの項目の並びの CRC32。値を変えるときは、新しい版を追加する。 */
	private static final long[][] FROZEN = {
		{ 1, 1, 1501960507L },
		{ 2, 1, 3234300211L },
		{ 3, 1, 1761852767L },
		{ 4, 1, 3973667521L },
		{ 5, 1, 3910144589L },
		{ 6, 1, 3881607939L },
		{ 10, 1, 2524066754L },
		{ 11, 1, 3539012670L },
		{ 12, 1, 370569777L },
		{ 13, 1, 3927681613L },
		{ 14, 1, 3265207918L },
		{ 20, 1, 4266451055L },
		{ 21, 1, 971304389L },
		{ 22, 1, 4064712100L },
		{ 23, 1, 3615754691L },
		{ 24, 1, 961035177L },
		{ 30, 1, 3672962454L },
		{ 31, 1, 1345870961L },
		{ 40, 1, 2028850859L },
		{ 41, 1, 171294310L },
		{ 42, 1, 3573853504L },
	};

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

	private static int unit(Charset charset) {
		return charset.equals(UTF16LE) || charset.equals(UTF16BE) ? 2 : 1;
	}

	private static StandardDictionary dict(int id) {
		return StandardDictionaries.get(id, 1);
	}

	/** 辞書の項目から、n 個の値 (項目の番号は乱数)。 */
	private static List<byte[]> pick(Random random, StandardDictionary d, Charset charset, int n) {
		byte[][] bytes = d.bytes(charset);
		List<byte[]> values = new ArrayList<byte[]>();
		for (int i = 0; i < n; i++) {
			values.add(bytes[random.nextInt(bytes.length)]);
		}
		return values;
	}

	/** すべての項目を 1 回ずつ含み、残りは乱数。 */
	private static List<byte[]> pickAll(Random random, StandardDictionary d, Charset charset, int n) {
		List<byte[]> values = new ArrayList<byte[]>(Arrays.asList(d.bytes(charset)));
		values.addAll(pick(random, d, charset, n - values.size()));
		java.util.Collections.shuffle(values, random);
		return values;
	}

	// ---- 辞書そのもの ----

	private static void testDictionaries() {
		Set<Integer> ids = new HashSet<Integer>();
		boolean ok = true;
		for (StandardDictionary d : StandardDictionaries.all()) {
			boolean one = ids.add(d.id);
			one &= new HashSet<String>(Arrays.asList(d.entries)).size() == d.entries.length;
			for (String entry : d.entries) {
				one &= !entry.isEmpty();
			}
			for (StandardDictionary other : StandardDictionaries.all()) {
				if (other.family.equals(d.family)) {
					one &= other.entries.length == d.entries.length;
				}
			}
			if (!one) {
				System.out.println("bad dictionary: " + d.id + " " + d.name);
			}
			ok &= one;
		}
		check("dictionaries: unique ids, entries and aligned families", ok);

		check("prefecture sizes", dict(1).entries.length == 47 && dict(2).entries.length == 47 && dict(3).entries.length == 47
				&& dict(4).entries.length == 47 && dict(5).entries.length == 47 && dict(6).entries.length == 47);
		check("prefecture spot checks", dict(1).entries[12].equals("東京都") && dict(2).entries[12].equals("東京")
				&& dict(3).entries[12].equals("13") && dict(4).entries[0].equals("1") && dict(5).entries[0].equals("JP-01")
				&& dict(6).entries[12].equals("Tokyo") && dict(1).entries[46].equals("沖縄県") && dict(3).entries[46].equals("47")
				&& dict(1).entries[0].equals("北海道") && dict(1).entries[25].equals("京都府") && dict(1).entries[26].equals("大阪府"));
		check("weekday and month sizes", dict(10).entries.length == 7 && dict(14).entries.length == 7
				&& dict(20).entries.length == 12 && dict(24).entries.length == 12);
		check("weekday spot checks", dict(10).entries[0].equals("月") && dict(12).entries[6].equals("Sun")
				&& dict(14).entries[0].equals("1"));
		check("month spot checks", dict(20).entries[11].equals("12月") && dict(21).entries[0].equals("Jan")
				&& dict(24).entries[8].equals("09"));
		check("iso3166-1 alpha-2 has 249 codes", dict(30).entries.length == 249);
		List<String> countries = Arrays.asList(dict(30).entries);
		check("iso3166-1 spot checks", countries.contains("JP") && countries.contains("US") && countries.contains("ZW")
				&& countries.contains("AD") && countries.contains("GB") && countries.contains("KR"));
		List<String> currencies = Arrays.asList(dict(31).entries);
		check("iso4217 spot checks", currencies.contains("JPY") && currencies.contains("USD") && currencies.contains("EUR")
				&& currencies.size() > 150);
		check("iso5218", dict(40).entries.length == 4 && dict(40).entries[3].equals("9") && dict(41).entries[1].equals("男性"));

		// 全文字コードで、辞書の項目がすべて表せる (表せない項目は、辞書を使えない)
		boolean representable = true;
		for (StandardDictionary d : StandardDictionaries.all()) {
			for (Charset charset : new Charset[] { UTF8, MS932, UTF16LE, UTF16BE }) {
				for (byte[] b : d.bytes(charset)) {
					representable &= b != null;
				}
			}
		}
		check("all entries are representable in UTF-8 / MS932 / UTF-16", representable);
		check("ordinalOf", dict(1).ordinalOf("東京都".getBytes(UTF8), UTF8) == 12 && dict(1).ordinalOf("x".getBytes(UTF8), UTF8) == -1
				&& dict(1).ordinalOf("東京都".getBytes(MS932), MS932) == 12);

		// 項目の並びを固定する
		boolean frozen = true;
		for (long[] f : FROZEN) {
			StandardDictionary d = StandardDictionaries.get((int) f[0], (int) f[1]);
			frozen &= d != null && d.crc() == f[2];
		}
		boolean allFrozen = FROZEN.length == StandardDictionaries.all().size();
		if (!allFrozen) {
			for (StandardDictionary d : StandardDictionaries.all()) {
				System.out.println("{ " + d.id + ", " + d.version + ", " + d.crc() + "L },");
			}
		}
		check("dictionary contents are frozen", frozen && allFrozen);
	}

	// ---- 辞書を使った列 ----

	private static void roundTrip(String name, Kind kind, List<byte[]> values, int unit, StandardDictionary d, Charset charset) {
		try {
			byte[] payload = ColumnCodec.encode(kind, values, unit, d, charset);
			check(name + " " + kind, same(values, ColumnCodec.decode(payload, unit, charset)));
		} catch (RuntimeException e) {
			check(name + " " + kind + " (exception: " + e + ")", false);
		}
	}

	private static void testColumns() {
		Random random = new Random(31);
		Charset[] charsets = { UTF8, MS932, UTF16LE, UTF16BE };
		int[] ids = { 1, 2, 3, 5, 6, 10, 12, 20, 30, 31, 40, 42 };
		for (Charset charset : charsets) {
			int unit = unit(charset);
			for (int id : ids) {
				StandardDictionary d = dict(id);
				List<byte[]> all = pickAll(random, d, charset, d.entries.length + 200);
				List<byte[]> some = pick(random, d, charset, 150);
				List<byte[]> few = new ArrayList<byte[]>();
				for (int i = 0; i < 60; i++) {
					few.add(d.bytes(charset)[i % 3]);
				}
				for (Kind kind : Kind.values()) {
					if (kind != Kind.RAW) {
						roundTrip(charset + " id " + id + " all", kind, all, unit, d, charset);
						roundTrip(charset + " id " + id + " some", kind, some, unit, d, charset);
						roundTrip(charset + " id " + id + " few", kind, few, unit, d, charset);
					}
				}
			}
		}

		// 辞書にない値 (空の値を含む) が混ざる
		for (Charset charset : charsets) {
			StandardDictionary d = dict(1);
			List<byte[]> mixed = new ArrayList<byte[]>(pick(random, d, charset, 100));
			mixed.add(2, "不明".getBytes(charset));
			mixed.add(5, new byte[0]);
			mixed.add(9, "東京".getBytes(charset));
			mixed.add(30, "不明".getBytes(charset));
			for (Kind kind : Kind.values()) {
				if (kind != Kind.RAW) {
					roundTrip(charset + " mixed", kind, mixed, unit(charset), d, charset);
				}
			}
		}
		roundTrip("empty column", Kind.ENUM, new ArrayList<byte[]>(), 1, dict(1), UTF8);
		roundTrip("empty column huffman", Kind.ENUM_HUFFMAN, new ArrayList<byte[]>(), 1, dict(1), UTF8);

		// サイズ: 辞書を使うと、値の表の分が小さくなる
		List<byte[]> all = pickAll(random, dict(1), UTF8, 1000);
		int embedded = ColumnCodec.encode(Kind.ENUM, all, 1).length;
		int withDict = ColumnCodec.encode(Kind.ENUM, all, 1, dict(1), UTF8).length;
		System.out.println("47 prefecture names (UTF-8, 1000 records): embedded " + embedded + " bytes, dictionary " + withDict + " bytes");
		check("dictionary saves the value table (" + withDict + " < " + embedded + " - 400)", withDict < embedded - 400);

		List<byte[]> codes = pickAll(random, dict(3), UTF8, 1000);
		int codesEmbedded = ColumnCodec.encode(Kind.ENUM, codes, 1).length;
		int codesDict = ColumnCodec.encode(Kind.ENUM, codes, 1, dict(3), UTF8).length;
		System.out.println("47 prefecture codes (UTF-8, 1000 records): embedded " + codesEmbedded + " bytes, dictionary " + codesDict + " bytes");
		check("dictionary saves the code table", codesDict < codesEmbedded - 100);

		List<byte[]> countryColumn = pick(random, dict(30), UTF8, 5000);
		int countryEmbedded = ColumnCodec.encodeBest(countryColumn, 1).length;
		int countryBest = ColumnCodec.encodeBest(countryColumn, 1, UTF8).length;
		System.out.println("country codes (UTF-8, 5000 records): embedded " + countryEmbedded + " bytes, dictionary " + countryBest + " bytes");
		check("best uses the dictionary for countries", countryBest < countryEmbedded);

		// encodeBest の選択
		byte[] best = ColumnCodec.encodeBest(all, 1, UTF8);
		check("best picks a dictionary for prefecture names", (best[0] & ColumnCodec.DICT_FLAG) != 0);
		check("best result decodes", same(all, ColumnCodec.decode(best, 1, UTF8)));
		check("best without charset has no dictionary", (ColumnCodec.encodeBest(all, 1)[0] & ColumnCodec.DICT_FLAG) == 0);
		List<byte[]> other = new ArrayList<byte[]>();
		for (int i = 0; i < 300; i++) {
			other.add(("item" + random.nextInt(50)).getBytes(UTF8));
		}
		check("best does not pick a dictionary for other values", (ColumnCodec.encodeBest(other, 1, UTF8)[0] & ColumnCodec.DICT_FLAG) == 0);

		// 辞書のハフマン符号の並び: 符号長順の記号 (辞書の項目の番号 + 1)
		List<byte[]> few = new ArrayList<byte[]>();
		byte[][] pref = dict(1).bytes(UTF8);
		for (int i = 0; i < 8; i++) {
			few.add(pref[12]);	// 東京都
		}
		few.add(pref[0]);	// 北海道
		few.add("不明".getBytes(UTF8));
		byte[] huffman = ColumnCodec.encode(Kind.ENUM_HUFFMAN, few, 1, dict(1), UTF8);
		// 形式 5 + 0x80, 辞書 1 版 1, N = 3, 最大符号長 2, 符号長 1: 1 個 / 2: 2 個, 東京都 (13), 北海道 (1), 0 + 不明, M = 10
		check("huffman with a dictionary: header", huffman[0] == (byte) 0x85 && huffman[1] == 1 && huffman[2] == 1 && huffman[3] == 3
				&& huffman[4] == 2 && huffman[5] == 1 && huffman[6] == 2 && huffman[7] == 13);
		roundTrip("huffman layout", Kind.ENUM_HUFFMAN, few, 1, dict(1), UTF8);

		// 復号の失敗
		byte[] payload = ColumnCodec.encode(Kind.ENUM, all, 1, dict(1), UTF8);
		check("decode without charset fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(payload, 1);
			}
		}));
		check("decode with an unknown dictionary fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { (byte) 0x81, (byte) 0xE7, 0x07, 1, 0, 0, 0 }, 1, UTF8);
			}
		}));
		check("decode with an unknown version fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { (byte) 0x81, 1, 2, 0, 0, 0 }, 1, UTF8);
			}
		}));
		check("RAW with a dictionary fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.encode(Kind.RAW, all, 1, dict(1), UTF8);
			}
		}));

		// 途中で切れた列、ごみのデータ
		for (Kind kind : new Kind[] { Kind.ENUM, Kind.ENUM_RLE_WYLE_PACKED, Kind.ENUM_HUFFMAN, Kind.ENUM_HUFFMAN_RLE }) {
			byte[] column = ColumnCodec.encode(kind, pick(random, dict(1), UTF8, 40), 1, dict(1), UTF8);
			boolean truncated = true;
			for (int len = 0; len < column.length; len++) {
				byte[] prefix = Arrays.copyOf(column, len);
				truncated &= throwsIllegalArgument(new Runnable() {
					public void run() {
						ColumnCodec.decode(prefix, 1, UTF8);
					}
				});
			}
			check("truncated dictionary column " + kind, truncated);
		}
		boolean noOther = true;
		for (int i = 0; i < 5000; i++) {
			byte[] junk = new byte[1 + random.nextInt(30)];
			random.nextBytes(junk);
			junk[0] = (byte) (random.nextInt(9) | 0x80);
			if (junk.length > 2) {
				junk[1] = (byte) (1 + random.nextInt(3));
				junk[2] = 1;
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
		check("junk dictionary columns", noOther);
	}

	// ---- 列どうしの共有 ----

	private static List<List<Match>> matchesOf(List<List<byte[]>> columns, Charset charset) {
		List<List<Match>> matches = new ArrayList<List<Match>>();
		for (List<byte[]> column : columns) {
			matches.add(StandardDictionaries.fullMatches(column, charset));
		}
		return matches;
	}

	/** 同じ項目の番号の列を、辞書 ids で作る。 */
	private static List<List<byte[]>> alignedColumns(Random random, Charset charset, int rows, int... ids) {
		int size = dict(ids[0]).entries.length;
		int[] ordinals = new int[rows];
		for (int i = 0; i < rows; i++) {
			ordinals[i] = random.nextInt(size);
		}
		List<List<byte[]>> columns = new ArrayList<List<byte[]>>();
		for (int id : ids) {
			byte[][] bytes = dict(id).bytes(charset);
			List<byte[]> column = new ArrayList<byte[]>();
			for (int ordinal : ordinals) {
				column.add(bytes[ordinal]);
			}
			columns.add(column);
		}
		return columns;
	}

	private static void testLinks() {
		Random random = new Random(41);

		// 同じ内容の列
		List<byte[]> a = pick(random, dict(1), UTF8, 50);
		List<List<byte[]>> same = new ArrayList<List<byte[]>>();
		same.add(a);
		same.add(new ArrayList<byte[]>(a));
		byte[] identical = ColumnLink.tryEncode(1, same, null);
		check("identical column link", identical != null && Arrays.equals(identical, new byte[] { 9, 0, 0 }));
		check("identical column link decodes", same(a, ColumnLink.decode(identical, 1, same.subList(0, 1), 1, null)));

		// 辞書の対応 (コードと名前)
		List<List<byte[]>> columns = alignedColumns(random, UTF8, 80, 1, 3, 2, 6);
		List<List<Match>> matches = matchesOf(columns, UTF8);
		boolean linked = true;
		for (int c = 1; c < columns.size(); c++) {
			byte[] link = ColumnLink.tryEncode(c, columns, matches);
			linked &= link != null && link[0] == 9 && link[1] == 0 && link.length == 6;
			linked &= link != null && same(columns.get(c), ColumnLink.decode(link, c, columns.subList(0, c), 1, UTF8));
		}
		check("dictionary column links", linked);

		// 全部の項目が現れなくても、対応する列に導ける
		List<List<byte[]>> small = alignedColumns(random, MS932, 5, 1, 3);
		byte[] smallLink = ColumnLink.tryEncode(1, small, matchesOf(small, MS932));
		check("link for a few values (MS932)", smallLink != null && same(small.get(1), ColumnLink.decode(smallLink, 1, small.subList(0, 1), 1, MS932)));

		// 対応していない列 (順序が違う) には、リンクしない
		List<List<byte[]>> shuffled = alignedColumns(random, UTF8, 80, 1, 3);
		java.util.Collections.reverse(shuffled.get(1));
		check("no link for different orders", ColumnLink.tryEncode(1, shuffled, matchesOf(shuffled, UTF8)) == null);

		// 別の family
		List<List<byte[]>> unrelated = new ArrayList<List<byte[]>>();
		unrelated.add(pick(random, dict(1), UTF8, 30));
		unrelated.add(pick(random, dict(10), UTF8, 30));
		check("no link between different families", ColumnLink.tryEncode(1, unrelated, matchesOf(unrelated, UTF8)) == null);

		// 不正なリンク
		check("link to a later column fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(new byte[] { 9, 1, 0 }, 1, same.subList(0, 1), 1, null);
			}
		}));
		check("dictionary link without charset fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(new byte[] { 9, 0, 1, 1, 3, 1 }, 1, columns.subList(0, 1), 1, null);
			}
		}));
		check("link between different families fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(new byte[] { 9, 0, 1, 1, 10, 1 }, 1, columns.subList(0, 1), 1, UTF8);
			}
		}));

		// 表全体
		int rows = 300;
		for (Charset charset : new Charset[] { UTF8, MS932, UTF16LE }) {
			List<List<byte[]>> data = alignedColumns(random, charset, rows, 1, 3, 2, 6, 5);
			data.add(new ArrayList<byte[]>(data.get(1)));	// コードの列と同じ内容
			List<byte[]> note = new ArrayList<byte[]>();
			for (int i = 0; i < rows; i++) {
				note.add(("note" + random.nextInt(100000)).getBytes(charset));
			}
			data.add(note);

			List<List<byte[]>> bodies = new ArrayList<List<byte[]>>();
			List<byte[]> header = new ArrayList<byte[]>();
			for (int c = 0; c < data.size(); c++) {
				header.add(("col" + c).getBytes(charset));
			}
			bodies.add(header);
			for (int r = 0; r < rows; r++) {
				List<byte[]> record = new ArrayList<byte[]>();
				for (List<byte[]> column : data) {
					record.add(column.get(r));
				}
				bodies.add(record);
			}

			for (boolean separate : new boolean[] { true, false }) {
				byte[] shared = ColumnarTable.encode(bodies, unit(charset), separate, null, charset);
				check(charset + " table with shared columns (separate " + separate + ")",
						sameTable(bodies, ColumnarTable.decode(shared, charset)));
			}
			byte[] shared = ColumnarTable.encode(bodies, unit(charset), true, null, charset);
			byte[] plain = ColumnarTable.encode(bodies, unit(charset), true, null);
			System.out.println(charset + " table, 7 columns (5 prefecture variants, 1 copy, 1 text) x 300 rows: "
					+ plain.length + " bytes without charset, " + shared.length + " bytes with dictionaries and links");
			check(charset + " dictionaries and links make the table smaller", shared.length < plain.length * 0.75);
		}
	}

	/** 前の列の値から決まる列 (関数従属) のテスト。 */
	private static void testFunctionLinks() {
		Random random = new Random(71);
		int rows = 700;
		List<byte[]> codes = new ArrayList<byte[]>();
		List<byte[]> names = new ArrayList<byte[]>();
		List<byte[]> others = new ArrayList<byte[]>();
		for (int i = 0; i < rows; i++) {
			int code = random.nextInt(200);
			codes.add(String.format("%04d", code).getBytes(UTF8));
			names.add(("路線" + code + "号 " + (code * 7919 % 1000) + "番").getBytes(UTF8));
			others.add(("路線" + random.nextInt(200) + "号 " + random.nextInt(1000) + "番").getBytes(UTF8));
		}
		List<List<byte[]>> columns = new ArrayList<List<byte[]>>();
		columns.add(codes);
		columns.add(names);
		columns.add(others);
		List<ColumnLink.Ids> ids = new ArrayList<ColumnLink.Ids>();
		for (List<byte[]> column : columns) {
			ids.add(new ColumnLink.Ids(column));
		}

		int own = ColumnCodec.encodeBest(names, 1).length;
		byte[] link = ColumnLink.tryEncodeFunction(1, columns, ids, 1, null, own);
		check("function link is found", link != null && link[0] == ColumnLink.FUNCTION_ID && link[1] == 0);
		if (link != null) {
			System.out.println("function link: " + own + " bytes -> " + link.length + " bytes (700 records, 200 values)");
			check("function link is smaller", link.length < own);
			check("function link decodes", same(names, ColumnLink.decode(link, 1, columns.subList(0, 1), 1, null)));
		}
		check("no function link for an independent column", ColumnLink.tryEncodeFunction(2, columns, ids, 1, null, Integer.MAX_VALUE) == null);
		check("no function link when it is not smaller", ColumnLink.tryEncodeFunction(1, columns, ids, 1, null, 3) == null);

		// 表全体: 1 つの列から、2 つの列が決まる
		List<List<byte[]>> bodies = new ArrayList<List<byte[]>>();
		for (int i = 0; i < rows; i++) {
			List<byte[]> record = new ArrayList<byte[]>();
			record.add(codes.get(i));
			record.add(others.get(i));
			record.add(names.get(i));
			bodies.add(record);
		}
		byte[] shared = ColumnarTable.encode(bodies, 1, false, null, UTF8);
		check("table with a function link round trips", sameTable(bodies, ColumnarTable.decode(shared, UTF8)));
		byte[] plain = ColumnarTable.encode(bodies, 1, false, ColumnCodec.Kind.ENUM);
		System.out.println("table with a function link: " + shared.length + " bytes (all ENUM: " + plain.length + " bytes)");

		// 不正なリンク
		byte[] mapping = ColumnCodec.encodeBest(names.subList(0, 3), 1);
		final byte[] tooFew = concat(new byte[] { 10, 0 }, mapping);
		check("function link with too few values fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(tooFew, 1, columns.subList(0, 1), 1, null);
			}
		}));
		check("function link to a later column fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(concat(new byte[] { 10, 1 }, mapping), 1, columns.subList(0, 1), 1, null);
			}
		}));
		check("function link with too many values fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				List<byte[]> few = new ArrayList<byte[]>();
				few.add(codes.get(0));
				few.add(codes.get(0));
				ColumnLink.decode(concat(new byte[] { 10, 0 }, ColumnCodec.encodeBest(names, 1)), 1, Arrays.asList(few), 1, null);
			}
		}));

		boolean noOther = true;
		for (int i = 0; i < 5000; i++) {
			byte[] junk = new byte[1 + random.nextInt(30)];
			random.nextBytes(junk);
			junk[0] = 10;
			if (junk.length > 1) {
				junk[1] = 0;
			}
			try {
				ColumnLink.decode(junk, 1, columns.subList(0, 1), 1, UTF8);
			} catch (IllegalArgumentException e) {
				// 期待どおり
			} catch (RuntimeException e) {
				noOther = false;
				System.out.println("unexpected: " + e);
			}
		}
		check("junk function links", noOther);
	}

	private static byte[] concat(byte[] a, byte[] b) {
		byte[] c = Arrays.copyOf(a, a.length + b.length);
		System.arraycopy(b, 0, c, a.length, b.length);
		return c;
	}

	/** 文字列の部分の Deflate 圧縮のテスト。 */
	private static void testDeflate() {
		Random random = new Random(81);
		String[] words = { "営業所", "車庫前", "ターミナル", "病院", "大学", "高等学校", "市民会館", "公園" };
		List<byte[]> text = new ArrayList<byte[]>();	// 値の種類が多く、部分文字列が繰り返される
		for (int i = 0; i < 400; i++) {
			text.add((words[random.nextInt(words.length)] + words[random.nextInt(words.length)] + random.nextInt(100) + "番").getBytes(UTF8));
		}
		List<byte[]> repeated = new ArrayList<byte[]>();
		for (int i = 0; i < 1500; i++) {
			repeated.add(text.get(random.nextInt(text.size())));
		}

		boolean ok = true;
		for (Kind kind : Kind.values()) {
			for (List<byte[]> values : Arrays.asList(text, repeated, new ArrayList<byte[]>(), text.subList(0, 1))) {
				try {
					byte[] payload = ColumnCodec.encode(kind, values, 1, null, null, true);
					ok &= (payload[0] & ColumnCodec.DEFLATE_FLAG) != 0;
					ok &= same(values, ColumnCodec.decode(payload, 1, null));
				} catch (RuntimeException e) {
					ok = false;
					System.out.println("deflate " + kind + ": " + e);
				}
			}
		}
		check("deflated strings round trip for every kind", ok);

		ok = true;
		for (Charset charset : new Charset[] { UTF8, MS932, UTF16LE, UTF16BE }) {
			List<byte[]> some = new ArrayList<byte[]>();
			for (byte[] v : text) {
				some.add(new String(v, UTF8).getBytes(charset));
			}
			List<byte[]> mixed = new ArrayList<byte[]>(pick(random, dict(1), charset, 100));
			mixed.addAll(some.subList(0, 50));
			for (Kind kind : Kind.values()) {
				try {
					ok &= same(some, ColumnCodec.decode(ColumnCodec.encode(kind, some, unit(charset), null, null, true), unit(charset), null));
					if (kind != Kind.RAW) {
						byte[] payload = ColumnCodec.encode(kind, mixed, unit(charset), dict(1), charset, true);
						ok &= (payload[0] & 0xC0) == 0xC0;
						ok &= same(mixed, ColumnCodec.decode(payload, unit(charset), charset));
					}
				} catch (RuntimeException e) {
					ok = false;
					System.out.println("deflate " + charset + " " + kind + ": " + e);
				}
			}
		}
		check("deflated strings in every charset, with a dictionary", ok);

		int plain = ColumnCodec.encode(Kind.ENUM, repeated, 1).length;
		int deflated = ColumnCodec.encode(Kind.ENUM, repeated, 1, null, null, true).length;
		System.out.println("400 strings of 9-30 bytes, 1500 records: ENUM " + plain + " bytes, with Deflate " + deflated + " bytes");
		check("deflate makes the value table smaller", deflated < plain);
		byte[] best = ColumnCodec.encodeBest(repeated, 1);
		check("best picks deflate", (best[0] & ColumnCodec.DEFLATE_FLAG) != 0 && best.length <= deflated);
		check("best decodes", same(repeated, ColumnCodec.decode(best, 1)));

		List<byte[]> free = new ArrayList<byte[]>();
		for (int i = 0; i < 300; i++) {
			free.add((words[random.nextInt(words.length)] + " " + words[random.nextInt(words.length)] + " " + i).getBytes(UTF8));
		}
		int raw = ColumnCodec.encode(Kind.RAW, free, 1).length;
		int rawDeflated = ColumnCodec.encode(Kind.RAW, free, 1, null, null, true).length;
		System.out.println("300 free strings: RAW " + raw + " bytes, with Deflate " + rawDeflated + " bytes");
		check("deflate makes RAW smaller", rawDeflated < raw);

		// 小さい列や、圧縮できない列では、圧縮しない
		List<byte[]> tiny = new ArrayList<byte[]>();
		tiny.add("a".getBytes(UTF8));
		tiny.add("b".getBytes(UTF8));
		check("tiny column has no deflate", (ColumnCodec.encodeBest(tiny, 1)[0] & ColumnCodec.DEFLATE_FLAG) == 0);

		// 壊れたデータ
		final byte[] column = ColumnCodec.encode(Kind.ENUM_HUFFMAN, repeated, 1, null, null, true);
		boolean truncated = true;
		for (int len = 0; len < column.length; len += Math.max(1, column.length / 400)) {
			final byte[] prefix = Arrays.copyOf(column, len);
			truncated &= throwsIllegalArgument(new Runnable() {
				public void run() {
					ColumnCodec.decode(prefix, 1);
				}
			});
		}
		check("truncated deflated column", truncated);

		boolean noOther = true;
		for (int i = 0; i < 20000; i++) {
			byte[] junk = column.clone();
			int flips = 1 + random.nextInt(3);
			for (int f = 0; f < flips; f++) {
				junk[random.nextInt(Math.min(junk.length, 60))] ^= 1 << random.nextInt(8);
			}
			if (random.nextInt(4) == 0) {
				junk = Arrays.copyOf(junk, random.nextInt(junk.length));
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
		check("damaged deflated columns", noOther);
		check("wrong inflated length fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				byte[] compressed = Deflate.compress("abcabcabc".getBytes(UTF8));
				Deflate.inflate(compressed, 8);
			}
		}));
		check("too long inflated length fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				byte[] compressed = Deflate.compress("abcabcabc".getBytes(UTF8));
				Deflate.inflate(compressed, 10);
			}
		}));
		check("inflate round trip", Arrays.equals("abcabcabc".getBytes(UTF8), Deflate.inflate(Deflate.compress("abcabcabc".getBytes(UTF8)), 9))
				&& Deflate.inflate(Deflate.compress(new byte[0]), 0).length == 0);
	}

	/** 前の列の値の並びを使う (起点と終点のように、ほぼ同じ値の集合を持つ列) テスト。 */
	private static void testReferences() {
		Random random = new Random(91);
		String[] words = { "営業所", "車庫前", "ターミナル", "病院", "大学", "高等学校", "市民会館", "公園" };
		List<byte[]> stops = new ArrayList<byte[]>();
		for (int i = 0; i < 130; i++) {
			stops.add((words[i % words.length] + (i * 37 % 101) + "丁目" + words[(i * 5) % words.length]).getBytes(UTF8));
		}
		List<byte[]> start = new ArrayList<byte[]>();
		List<byte[]> end = new ArrayList<byte[]>();
		for (int i = 0; i < 600; i++) {
			start.add(stops.get(i < 125 ? i : random.nextInt(125)));
			end.add(stops.get(5 + random.nextInt(125)));
		}
		List<List<byte[]>> columns = new ArrayList<List<byte[]>>();
		columns.add(start);
		columns.add(end);
		List<ColumnLink.Ids> ids = new ArrayList<ColumnLink.Ids>();
		for (List<byte[]> column : columns) {
			ids.add(new ColumnLink.Ids(column));
		}

		List<ValueSource> refs = ColumnLink.references(1, ids);
		check("nearly the same set is a candidate", refs.size() == 1 && refs.get(0).column == 0);
		check("the first column has no candidate", ColumnLink.references(0, ids).isEmpty());

		int own = ColumnCodec.encodeBest(end, 1, UTF8).length;
		byte[] shared = ColumnCodec.encodeBest(end, 1, UTF8, refs);
		System.out.println("end column (125 values, 600 records): " + own + " bytes alone, " + shared.length + " bytes with the start column's values");
		check("a reference to the earlier column is chosen", (shared[0] & ColumnCodec.REF_FLAG) != 0 && shared.length < own);
		check("a reference decodes", same(end, ColumnCodec.decode(shared, 1, UTF8, columns.subList(0, 1))));

		boolean ok = true;
		for (Kind kind : Kind.values()) {
			if (kind == Kind.RAW) {
				continue;
			}
			for (boolean deflate : new boolean[] { false, true }) {
				try {
					byte[] payload = ColumnCodec.encode(kind, end, 1, refs.get(0), deflate);
					ok &= (payload[0] & ColumnCodec.REF_FLAG) != 0 && (payload[0] & ColumnCodec.DICT_FLAG) == 0;
					ok &= same(end, ColumnCodec.decode(payload, 1, null, columns.subList(0, 1)));
				} catch (RuntimeException e) {
					ok = false;
					System.out.println("reference " + kind + ": " + e);
				}
			}
		}
		check("references round trip for every kind", ok);

		// 候補の判定
		List<byte[]> few = new ArrayList<byte[]>();
		for (int i = 0; i < 10; i++) {
			few.add(i == 0 ? stops.get(0) : ("別の値" + i).getBytes(UTF8));
		}
		List<byte[]> disjoint = new ArrayList<byte[]>();
		for (int i = 0; i < 10; i++) {
			disjoint.add(("無関係" + i).getBytes(UTF8));
		}
		List<byte[]> half = new ArrayList<byte[]>();
		for (int i = 0; i < 10; i++) {
			half.add(i < 5 ? stops.get(i) : ("半分の値" + i).getBytes(UTF8));
		}
		List<byte[]> single = new ArrayList<byte[]>();
		for (int i = 0; i < 10; i++) {
			single.add(stops.get(0));
		}
		List<List<byte[]>> others = new ArrayList<List<byte[]>>();
		others.add(start);
		others.add(few);
		others.add(disjoint);
		others.add(half);
		others.add(single);
		others.add(start);
		others.add(start);
		others.add(start);
		List<ColumnLink.Ids> otherIds = new ArrayList<ColumnLink.Ids>();
		for (List<byte[]> column : others) {
			otherIds.add(new ColumnLink.Ids(column));
		}
		check("one common value is not enough", ColumnLink.references(1, otherIds).isEmpty());
		check("a disjoint set is not a candidate", ColumnLink.references(2, otherIds).isEmpty());
		check("half of the values in common is a candidate", ColumnLink.references(3, otherIds).size() == 1);
		check("a column with one value has no candidate", ColumnLink.references(4, otherIds).isEmpty());
		List<ValueSource> capped = ColumnLink.references(7, otherIds);
		check("at most " + ColumnLink.MAX_REFERENCES + " candidates, the most common first",
				capped.size() == ColumnLink.MAX_REFERENCES && capped.get(0).column == 0);

		// 不正なデータ
		check("reference without earlier columns fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(shared, 1, UTF8);
			}
		}));
		check("reference to a missing column fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 0x21, 5, 0, 0, 0 }, 1, UTF8, columns.subList(0, 1));
			}
		}));
		check("RAW with a reference fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { 0x20, 0, 0 }, 1, UTF8, columns.subList(0, 1));
			}
		}));
		check("both flags fail", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnCodec.decode(new byte[] { (byte) 0xA1, 0, 0, 0, 0 }, 1, UTF8, columns.subList(0, 1));
			}
		}));
		boolean truncated = true;
		for (int len = 0; len < shared.length; len++) {
			final byte[] prefix = Arrays.copyOf(shared, len);
			truncated &= throwsIllegalArgument(new Runnable() {
				public void run() {
					ColumnCodec.decode(prefix, 1, UTF8, columns.subList(0, 1));
				}
			});
		}
		check("truncated reference column", truncated);
		boolean noOther = true;
		for (int i = 0; i < 5000; i++) {
			byte[] junk = new byte[1 + random.nextInt(30)];
			random.nextBytes(junk);
			junk[0] = (byte) (random.nextInt(9) | 0x20 | (random.nextBoolean() ? 0x40 : 0));
			if (junk.length > 1) {
				junk[1] = 0;
			}
			try {
				ColumnCodec.decode(junk, 1, UTF8, columns.subList(0, 1));
			} catch (IllegalArgumentException e) {
				// 期待どおり
			} catch (RuntimeException e) {
				noOther = false;
				System.out.println("unexpected: " + e);
			}
		}
		check("junk reference columns", noOther);

		// 表全体
		List<List<byte[]>> bodies = new ArrayList<List<byte[]>>();
		for (int i = 0; i < start.size(); i++) {
			List<byte[]> record = new ArrayList<byte[]>();
			record.add(start.get(i));
			record.add(end.get(i));
			bodies.add(record);
		}
		for (Charset charset : new Charset[] { null, UTF8 }) {
			byte[] table = ColumnarTable.encode(bodies, 1, false, null, charset);
			check("table with a reference round trips (" + charset + ")", sameTable(bodies, ColumnarTable.decode(table, charset)));
			System.out.println("start / end table (" + charset + "): " + table.length + " bytes");
		}
	}

	/** 他の列の値を連結した列のテスト。 */
	private static void testConcatLinks() {
		Random random = new Random(141);
		int rows = 200;
		List<byte[]> codeA = new ArrayList<byte[]>();
		List<byte[]> codeB = new ArrayList<byte[]>();
		List<byte[]> joined = new ArrayList<byte[]>();
		for (int i = 0; i < rows; i++) {
			String a = String.format("%05d", random.nextInt(1500));
			String b = String.format("%03d", random.nextInt(20) * 100 + 1);
			codeA.add(a.getBytes(UTF8));
			codeB.add(b.getBytes(UTF8));
			joined.add((a + b).getBytes(UTF8));
		}

		// 連結の列が、部品の列より前にある
		List<List<byte[]>> columns = new ArrayList<List<byte[]>>();
		columns.add(joined);
		columns.add(codeA);
		columns.add(codeB);
		boolean[] derived = new boolean[3];
		byte[] link = ColumnLink.tryEncodeConcat(0, columns, derived);
		check("concatenation of later columns", link != null && Arrays.equals(link, new byte[] { 13, 0, 2, 1, 2 }));
		check("concatenation decodes", link != null
				&& same(joined, ColumnLink.decode(link, 0, Arrays.asList(null, codeA, codeB), 1, null)));
		check("a part is not a concatenation of itself", ColumnLink.tryEncodeConcat(1, columns, derived) == null);
		derived[2] = true;
		check("a derived column is not a part", ColumnLink.tryEncodeConcat(0, columns, derived) == null);

		// 区切りがある (年月日)
		List<byte[]> year = new ArrayList<byte[]>();
		List<byte[]> month = new ArrayList<byte[]>();
		List<byte[]> day = new ArrayList<byte[]>();
		List<byte[]> date = new ArrayList<byte[]>();
		for (int i = 0; i < rows; i++) {
			String y = String.valueOf(2000 + random.nextInt(30));
			String m = String.valueOf(1 + random.nextInt(12));
			String d = String.valueOf(1 + random.nextInt(28));
			year.add(y.getBytes(UTF8));
			month.add(m.getBytes(UTF8));
			day.add(d.getBytes(UTF8));
			date.add((y + "-" + m + "-" + d).getBytes(UTF8));
		}
		List<List<byte[]>> dateColumns = new ArrayList<List<byte[]>>();
		dateColumns.add(year);
		dateColumns.add(month);
		dateColumns.add(day);
		dateColumns.add(date);
		byte[] dateLink = ColumnLink.tryEncodeConcat(3, dateColumns, new boolean[4]);
		check("concatenation with a separator", dateLink != null && Arrays.equals(dateLink, new byte[] { 13, 1, '-', 3, 0, 1, 2 }));
		check("concatenation with a separator decodes", dateLink != null
				&& same(date, ColumnLink.decode(dateLink, 3, dateColumns.subList(0, 3), 1, null)));

		// 区切りが複数バイト、UTF-16
		for (Charset charset : new Charset[] { UTF8, UTF16LE, UTF16BE }) {
			List<byte[]> first = new ArrayList<byte[]>();
			List<byte[]> second = new ArrayList<byte[]>();
			List<byte[]> both = new ArrayList<byte[]>();
			for (int i = 0; i < 50; i++) {
				String a = "姓" + random.nextInt(30);
				String b = "名" + random.nextInt(30);
				first.add(a.getBytes(charset));
				second.add(b.getBytes(charset));
				both.add((a + "　/ " + b).getBytes(charset));
			}
			List<List<byte[]>> cols = new ArrayList<List<byte[]>>();
			cols.add(first);
			cols.add(second);
			cols.add(both);
			byte[] l = ColumnLink.tryEncodeConcat(2, cols, new boolean[3]);
			check(charset + " concatenation with a long separator", l != null
					&& same(both, ColumnLink.decode(l, 2, cols.subList(0, 2), unit(charset), null)));
		}

		// 連結ではない列
		List<byte[]> noise = new ArrayList<byte[]>();
		for (int i = 0; i < rows; i++) {
			noise.add(String.format("%08d", random.nextInt(100000000)).getBytes(UTF8));
		}
		List<List<byte[]>> others = new ArrayList<List<byte[]>>();
		others.add(codeA);
		others.add(codeB);
		others.add(noise);
		check("random column is not a concatenation", ColumnLink.tryEncodeConcat(2, others, new boolean[3]) == null);
		List<byte[]> broken = new ArrayList<byte[]>(joined);
		broken.set(rows - 1, "99999999".getBytes(UTF8));
		List<List<byte[]>> brokenColumns = new ArrayList<List<byte[]>>();
		brokenColumns.add(broken);
		brokenColumns.add(codeA);
		brokenColumns.add(codeB);
		check("one mismatching record is not a concatenation", ColumnLink.tryEncodeConcat(0, brokenColumns, new boolean[3]) == null);
		List<List<byte[]>> shortColumns = new ArrayList<List<byte[]>>();
		shortColumns.add(joined);
		shortColumns.add(codeA);
		shortColumns.add(codeB.subList(0, rows - 1));
		check("columns of different lengths are not parts", ColumnLink.tryEncodeConcat(0, shortColumns, new boolean[3]) == null);

		// 分解が一通りに決まらない (同じ文字が並ぶ) 列
		List<byte[]> a1 = new ArrayList<byte[]>(Arrays.asList("1".getBytes(UTF8), "12".getBytes(UTF8), "1".getBytes(UTF8)));
		List<byte[]> b1 = new ArrayList<byte[]>(Arrays.asList("11".getBytes(UTF8), "1".getBytes(UTF8), "11".getBytes(UTF8)));
		List<byte[]> t1 = new ArrayList<byte[]>(Arrays.asList("111".getBytes(UTF8), "121".getBytes(UTF8), "111".getBytes(UTF8)));
		List<List<byte[]>> ambiguous = new ArrayList<List<byte[]>>();
		ambiguous.add(t1);
		ambiguous.add(a1);
		ambiguous.add(b1);
		byte[] ambiguousLink = ColumnLink.tryEncodeConcat(0, ambiguous, new boolean[3]);
		check("ambiguous decomposition is resolved by all records", ambiguousLink != null
				&& same(t1, ColumnLink.decode(ambiguousLink, 0, Arrays.asList(null, a1, b1), 1, null)));

		// 3 部品、4 部品
		List<List<byte[]>> many = new ArrayList<List<byte[]>>();
		for (int p = 0; p < 4; p++) {
			List<byte[]> part = new ArrayList<byte[]>();
			for (int i = 0; i < rows; i++) {
				part.add(("p" + p + "_" + random.nextInt(50)).getBytes(UTF8));
			}
			many.add(part);
		}
		List<byte[]> whole = new ArrayList<byte[]>();
		for (int i = 0; i < rows; i++) {
			whole.add(concat(concat(many.get(0).get(i), many.get(1).get(i)), concat(many.get(2).get(i), many.get(3).get(i))));
		}
		many.add(whole);
		byte[] manyLink = ColumnLink.tryEncodeConcat(4, many, new boolean[5]);
		check("concatenation of 4 columns", manyLink != null && manyLink[2] == 4
				&& same(whole, ColumnLink.decode(manyLink, 4, many.subList(0, 4), 1, null)));

		// 探す手間: 列が多くても、1 レコードの分解と、候補の確認だけで済む
		int wide = 300;
		List<List<byte[]>> table = new ArrayList<List<byte[]>>();
		for (int c = 0; c < wide; c++) {
			List<byte[]> column = new ArrayList<byte[]>();
			for (int i = 0; i < 3000; i++) {
				column.add(("c" + c + "_" + random.nextInt(100000)).getBytes(UTF8));
			}
			table.add(column);
		}
		List<byte[]> target = new ArrayList<byte[]>();
		for (int i = 0; i < 3000; i++) {
			target.add(concat(table.get(17).get(i), table.get(250).get(i)));
		}
		table.add(target);
		long start = System.nanoTime();
		boolean[] none = new boolean[table.size()];
		byte[] found = ColumnLink.tryEncodeConcat(wide, table, none);
		int notFound = 0;
		for (int c = 0; c < wide; c++) {
			if (ColumnLink.tryEncodeConcat(c, table, none) == null) {
				notFound++;
			}
		}
		long millis = (System.nanoTime() - start) / 1000000;
		System.out.println("search among " + table.size() + " columns x 3000 rows: " + millis + " ms (all columns)");
		check("found among 300 columns", found != null && Arrays.equals(Arrays.copyOfRange(found, 0, 4), new byte[] { 13, 0, 2, 17 }));
		check("no concatenation among the other columns", notFound == wide);
		check("search is fast enough", millis < 5000);

		// 同じ値の列が多い (組み合わせが多い) 場合も、探す数に上限がある
		List<List<byte[]>> identical = new ArrayList<List<byte[]>>();
		for (int c = 0; c < 200; c++) {
			List<byte[]> column = new ArrayList<byte[]>();
			for (int i = 0; i < 500; i++) {
				column.add("a".getBytes(UTF8));
			}
			identical.add(column);
		}
		List<byte[]> aaaa = new ArrayList<byte[]>();
		for (int i = 0; i < 500; i++) {
			aaaa.add("aaaa".getBytes(UTF8));
		}
		identical.add(aaaa);
		start = System.nanoTime();
		boolean[] noneSame = new boolean[identical.size()];
		byte[] sameLink = ColumnLink.tryEncodeConcat(200, identical, noneSame);
		long sameMillis = (System.nanoTime() - start) / 1000000;
		System.out.println("search among 200 identical columns: " + sameMillis + " ms");
		check("many identical columns", sameLink != null && sameMillis < 2000);

		// 不正なリンク
		final List<List<byte[]>> parts = Arrays.asList(null, codeA, codeB);
		for (byte[] bad : new byte[][] {
			{ 13, 0, 2, 0, 1 }, { 13, 0, 2, 1, 5 }, { 13, 0, 1, 1 }, { 13, 0, 5, 1, 2, 1, 2, 1 }, { 13, 17, 2, 1, 2 }, { 13, 0, 2, 1, 2, 9 },
			{ 13, 0, 2, 1 },
		}) {
			final byte[] payload = bad;
			check("bad concatenation " + Arrays.toString(bad), throwsIllegalArgument(new Runnable() {
				public void run() {
					ColumnLink.decode(payload, 0, parts, 1, null);
				}
			}));
		}
		check("parts of different lengths fail", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(new byte[] { 13, 0, 2, 1, 2 }, 0, Arrays.asList(null, codeA, codeB.subList(0, 3)), 1, null);
			}
		}));
		check("an undecoded part fails", throwsIllegalArgument(new Runnable() {
			public void run() {
				ColumnLink.decode(new byte[] { 13, 0, 2, 1, 2 }, 0, Arrays.asList(null, codeA, null), 1, null);
			}
		}));
		boolean noOther = true;
		for (int i = 0; i < 5000; i++) {
			byte[] junk = new byte[1 + random.nextInt(12)];
			random.nextBytes(junk);
			junk[0] = 13;
			if (junk.length > 3 && random.nextBoolean()) {
				junk[1] = 0;
				junk[2] = 2;
				junk[3] = (byte) random.nextInt(3);
			}
			try {
				ColumnLink.decode(junk, 0, parts, 1, null);
			} catch (IllegalArgumentException e) {
				// 期待どおり
			} catch (RuntimeException e) {
				noOther = false;
				System.out.println("unexpected: " + e);
			}
		}
		check("junk concatenations", noOther);

		// 表全体: 連結の列が先頭にある。連結の列を、他の列のリンクの参照先にしない
		List<List<byte[]>> bodies = new ArrayList<List<byte[]>>();
		for (int i = 0; i < rows; i++) {
			List<byte[]> record = new ArrayList<byte[]>();
			record.add(joined.get(i));
			record.add(codeA.get(i));
			record.add(codeB.get(i));
			record.add(("停留所" + new String(codeA.get(i), UTF8)).getBytes(UTF8));
			record.add(joined.get(i));
			bodies.add(record);
		}
		byte[] tableData = ColumnarTable.encode(bodies, 1, false, null, UTF8);
		check("table with a concatenation round trips", sameTable(bodies, ColumnarTable.decode(tableData, UTF8)));
		check("table without charset round trips", sameTable(bodies, ColumnarTable.decode(ColumnarTable.encode(bodies, 1, false, null), null)));
		byte[] plain = ColumnarTable.encode(bodies, 1, false, ColumnCodec.Kind.RAW);
		System.out.println("table with a concatenation: " + tableData.length + " bytes (all RAW: " + plain.length + " bytes)");

		boolean damagedOk = true;
		for (int i = 0; i < 5000; i++) {
			byte[] junk = tableData.clone();
			int flips = 1 + random.nextInt(3);
			for (int f = 0; f < flips; f++) {
				junk[random.nextInt(Math.min(junk.length, 80))] ^= 1 << random.nextInt(8);
			}
			try {
				ColumnarTable.decode(junk, UTF8);
			} catch (IllegalArgumentException e) {
				// 期待どおり
			} catch (RuntimeException e) {
				damagedOk = false;
				System.out.println("unexpected: " + e);
			}
		}
		check("damaged tables with a concatenation", damagedOk);
	}

	private static void testRandomTables() {
		Random random = new Random(51);
		Charset[] charsets = { UTF8, MS932, UTF16LE, UTF16BE };
		int[][] families = { { 1, 2, 3, 4, 5, 6 }, { 10, 11, 12, 13, 14 }, { 20, 21, 22, 23, 24 }, { 40, 41, 42 } };
		boolean ok = true;
		for (int iteration = 0; iteration < 3000; iteration++) {
			Charset charset = charsets[random.nextInt(charsets.length)];
			int unit = unit(charset);
			int rows = random.nextInt(30);
			int[] ids = families[random.nextInt(families.length)];
			int columnCount = 1 + random.nextInt(5);

			List<List<byte[]>> columns = new ArrayList<List<byte[]>>();
			List<List<byte[]>> shared = alignedColumns(random, charset, rows, ids);
			for (int c = 0; c < columnCount; c++) {
				switch (random.nextInt(7)) {
				case 0:
					columns.add(shared.get(random.nextInt(shared.size())));
					break;
				case 1:
					columns.add(pick(random, dict(ids[random.nextInt(ids.length)]), charset, rows));
					break;
				case 2:
					columns.add(c > 0 ? new ArrayList<byte[]>(columns.get(random.nextInt(c))) : pick(random, dict(ids[0]), charset, rows));
					break;
				case 3:
					// どこかの前の列の値から決まる列 (値の先頭 1 文字を使う。種類は減る)
					List<byte[]> derived = new ArrayList<byte[]>();
					List<byte[]> from = c > 0 ? columns.get(random.nextInt(c)) : shared.get(0);
					for (byte[] v : from) {
						byte[] d = v.length == 0 ? v : Arrays.copyOf(v, Math.min(v.length, unit));
						derived.add(d);
					}
					columns.add(derived);
					break;
				case 4:
					// 前の列とほぼ同じ値の集合 (一部は新しい値)
					List<byte[]> similar = new ArrayList<byte[]>();
					List<byte[]> pool = c > 0 ? columns.get(random.nextInt(c)) : shared.get(0);
					for (int i = 0; i < rows; i++) {
						similar.add(!pool.isEmpty() && random.nextInt(8) != 0
								? pool.get(random.nextInt(pool.size())) : ("n" + random.nextInt(4)).getBytes(charset));
					}
					columns.add(similar);
					break;
				case 5:
					// 前の 2 つの列を連結した列 (区切りが付くこともある)
					List<byte[]> joined = new ArrayList<byte[]>();
					if (c >= 2) {
						List<byte[]> left = columns.get(random.nextInt(c));
						List<byte[]> right = columns.get(random.nextInt(c));
						byte[] separator = random.nextBoolean() ? new byte[0] : "-".getBytes(charset);
						for (int i = 0; i < rows; i++) {
							joined.add(concat(concat(left.get(i), separator), right.get(i)));
						}
					}
					else {
						for (int i = 0; i < rows; i++) {
							joined.add(("w" + random.nextInt(3)).getBytes(charset));
						}
					}
					columns.add(joined);
					break;
				default:
					List<byte[]> text = new ArrayList<byte[]>();
					for (int i = 0; i < rows; i++) {
						text.add(("v" + random.nextInt(5)).getBytes(charset));
					}
					columns.add(text);
				}
			}

			// 連結の列が、部品の列より前にある場合も作る
			if (random.nextInt(3) == 0) {
				Collections.rotate(columns, 1 + random.nextInt(columnCount));
			}

			List<List<byte[]>> bodies = new ArrayList<List<byte[]>>();
			for (int r = 0; r < rows; r++) {
				List<byte[]> record = new ArrayList<byte[]>();
				for (int c = 0; c < columnCount; c++) {
					if (random.nextInt(15) != 0) {
						record.add(columns.get(c).get(r));
					}
					else {
						break;	// 列数が少ないレコード
					}
				}
				bodies.add(record);
			}

			try {
				byte[] data = ColumnarTable.encode(bodies, unit, random.nextBoolean(), null, charset);
				ok &= sameTable(bodies, ColumnarTable.decode(data, charset));
			} catch (RuntimeException e) {
				ok = false;
				System.out.println("random table #" + iteration + " " + charset + ": " + e);
			}
		}
		check("random tables with dictionaries and links", ok);
	}

	// ---- 圧縮・展開 ----

	private static void testCompressor() {
		Random random = new Random(61);
		StringBuilder sb = new StringBuilder("code,name,short,romaji\r\n");
		byte[][] names = new byte[0][];
		for (int i = 0; i < 1000; i++) {
			int o = random.nextInt(47);
			sb.append(dict(3).entries[o]).append(',').append(dict(1).entries[o]).append(',').append(dict(2).entries[o])
				.append(',').append(dict(6).entries[o]).append("\r\n");
		}
		String text = sb.toString();
		for (String[] encoding : new String[][] { { "UTF-8", "UTF-8" }, { "MS932", "MS932" } }) {
			byte[] csv = text.getBytes(Charset.forName(encoding[1]));
			byte[] packed = CsvCompressor.compress(csv, encoding[0]);
			check(encoding[0] + " prefecture csv round trip", Arrays.equals(CsvCompressor.decompress(packed), csv));
			System.out.println(encoding[0] + " prefecture csv: " + csv.length + " -> " + packed.length + " bytes");
			check(encoding[0] + " prefecture csv is small", packed.length < csv.length / 8);
		}

		byte[] bom = new byte[] { (byte) 0xFF, (byte) 0xFE };
		byte[] utf16 = text.getBytes(UTF16LE);
		byte[] csv16 = new byte[bom.length + utf16.length];
		System.arraycopy(bom, 0, csv16, 0, bom.length);
		System.arraycopy(utf16, 0, csv16, bom.length, utf16.length);
		byte[] packed16 = CsvCompressor.compress(csv16, "UTF-16");
		check("UTF-16 prefecture csv round trip", Arrays.equals(CsvCompressor.decompress(packed16), csv16));
		System.out.println("UTF-16 prefecture csv: " + csv16.length + " -> " + packed16.length + " bytes");

		// 辞書にない値が混ざる、辞書と似た値 (短縮名と正式名の混在)
		StringBuilder mixed = new StringBuilder("name\r\n");
		for (int i = 0; i < 500; i++) {
			mixed.append(random.nextBoolean() ? dict(1).entries[random.nextInt(47)] : dict(2).entries[random.nextInt(47)]).append("\r\n");
		}
		byte[] mixedCsv = mixed.toString().getBytes(UTF8);
		check("mixed prefecture names round trip", Arrays.equals(CsvCompressor.decompress(CsvCompressor.compress(mixedCsv, "UTF-8")), mixedCsv));
	}

	public static void main(String[] args) {
		testDictionaries();
		testColumns();
		testLinks();
		testFunctionLinks();
		testDeflate();
		testReferences();
		testConcatLinks();
		testRandomTables();
		testCompressor();

		System.out.println("passed: " + passed + ", failed: " + failed);
		if (failed > 0) {
			System.exit(1);
		}
	}
}
