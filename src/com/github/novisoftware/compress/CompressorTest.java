package com.github.novisoftware.compress;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

import com.github.novisoftware.csv.CsvDocument;
import com.github.novisoftware.csv.CsvFormat;
import com.github.novisoftware.csv.CsvFormatAnalyzer;
import com.github.novisoftware.csv.CsvRawParser;

/**
 * CsvFormatCodec と CsvCompressor の自己検証テスト。 main で実行し、失敗があれば終了コード 1 で終わる。
 */
public class CompressorTest {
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

	private static boolean sameFormat(CsvFormat a, CsvFormat c) {
		boolean ok = a.encoding.charset.equals(c.encoding.charset) && Arrays.equals(a.encoding.bom, c.encoding.bom)
				&& a.separator == c.separator && a.recordCount == c.recordCount
				&& Arrays.equals(a.mainTerminator, c.mainTerminator)
				&& a.lastRecordTerminated == c.lastRecordTerminated
				&& a.firstRecordRule == c.firstRecordRule && Arrays.equals(a.columnRules, c.columnRules)
				&& a.quoteExceptions.equals(c.quoteExceptions)
				&& a.terminatorExceptions.keySet().equals(c.terminatorExceptions.keySet())
				&& a.rawExceptions.keySet().equals(c.rawExceptions.keySet());
		for (Integer k : a.terminatorExceptions.keySet()) {
			ok &= Arrays.equals(a.terminatorExceptions.get(k), c.terminatorExceptions.get(k));
		}
		for (Long k : a.rawExceptions.keySet()) {
			ok &= Arrays.equals(a.rawExceptions.get(k), c.rawExceptions.get(k));
		}
		return ok;
	}

	/** 書式情報を保存・復元して、同じ内容になることを確認する。バイト数を返す。 */
	private static int formatRoundTrip(String name, byte[] csv, String encode) {
		char sep = CsvFormatAnalyzer.detectSeparator(csv, encode);
		CsvDocument doc = CsvRawParser.parse(csv, encode, sep);
		CsvFormat format = CsvFormatAnalyzer.analyze(doc);
		byte[] bytes = CsvFormatCodec.write(format);
		CsvFormat restored = CsvFormatCodec.read(bytes, doc.records.size());
		check(name + " (format)", sameFormat(format, restored));
		check(name + " (rebuild)", Arrays.equals(restored.rebuild(CsvFormatAnalyzer.bodiesOf(doc)), csv));
		return bytes.length;
	}

	private static byte[] compressRoundTrip(String name, byte[] csv, String encode) {
		try {
			byte[] packed = CsvCompressor.compress(csv, encode);
			check(name, Arrays.equals(CsvCompressor.decompress(packed), csv));
			return packed;
		} catch (RuntimeException e) {
			check(name + " (exception: " + e + ")", false);
			return null;
		}
	}

	private static void testFormatSize() {
		// 例外のない、ごく普通のファイルでは、書式情報は 3 バイト
		check("format size: plain", formatRoundTrip("plain", b("a,b,c\n1,2,3\n4,5,6\n"), "UTF-8") == 3);
		check("format size: crlf all quoted", formatRoundTrip("crlf quoted",
				b("\"a\",\"b\"\r\n\"1\",\"2\"\r\n\"3\",\"4\"\r\n"), "UTF-8") == 3);
		check("format size: tab", formatRoundTrip("tab", b("a\tb\n1\t2\n"), "UTF-8") == 4);
		check("format size: utf-16 bom", formatRoundTrip("utf-16",
				cat(new byte[] { (byte) 0xFF, (byte) 0xFE }, "a,b\r\n1,2\r\n".getBytes(Charset.forName("UTF-16LE"))), "UTF-16") == 3);
		check("format size: empty", formatRoundTrip("empty", b(""), "UTF-8") == 3);
		check("format size: mixed rules", formatRoundTrip("mixed rules", b("a,b\n\"1\",2\n\"3\",4\n"), "UTF-8") == 4);
	}

	private static byte[] cat(byte[]... parts) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] part : parts) {
			out.write(part, 0, part.length);
		}
		return out.toByteArray();
	}

	private static void testFormatExceptions() {
		formatRoundTrip("mixed terminators", b("a\r\nb\nc\rd\r\ne\n"), "UTF-8");
		formatRoundTrip("unneeded quote", b("a\nb\n\"c\"\nd\n"), "UTF-8");
		formatRoundTrip("irregular", b("a\"b,c\n\"x\"y,z\nd,e\n"), "UTF-8");
		formatRoundTrip("blank lines", b("a,b\n\n\nc,d\n"), "UTF-8");
		formatRoundTrip("no final newline", b("a,b\nc,d"), "UTF-8");
		formatRoundTrip("header differs", b("\"id\",\"name\"\r\n1,a\r\n2,b\r\n"), "UTF-8");
		formatRoundTrip("ragged", b("a,b,c\n1\n2,3\n4,5,6,7\n"), "UTF-8");
		formatRoundTrip("semicolon", b("a;b\n1;2\n"), "UTF-8");
		formatRoundTrip("other encoding name", b("a;b\n1;2\n"), "ISO-8859-1");
		formatRoundTrip("ms932", "\"表\",ソ\r\n\"能\",ゾ\r\n".getBytes(Charset.forName("MS932")), "MS932");

		byte[] utf8Bom = cat(new byte[] { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF }, b("a,b\n1,2\n"));
		formatRoundTrip("utf-8 bom", utf8Bom, "UTF-8");
		formatRoundTrip("utf-16BE bom", cat(new byte[] { (byte) 0xFE, (byte) 0xFF }, "a,b\r\n".getBytes(Charset.forName("UTF-16BE"))), "UTF-16");

		// 例外が多い (引用符がまちまち)
		StringBuilder sb = new StringBuilder("h1,h2,h3\n");
		Random random = new Random(9);
		for (int i = 0; i < 300; i++) {
			for (int c = 0; c < 3; c++) {
				sb.append(c == 0 ? "" : ",");
				sb.append(random.nextInt(4) == 0 ? "\"v" + i + "\"" : "v" + i);
			}
			sb.append(random.nextInt(5) == 0 ? "\r\n" : "\n");
		}
		formatRoundTrip("many exceptions", b(sb.toString()), "UTF-8");
	}

	/** 圧縮できる、列挙の多い CSV。 */
	private static String many(int rows) {
		String[] colors = { "red", "green", "blue" };
		StringBuilder sb = new StringBuilder("id,color\r\n");
		for (int i = 0; i < rows; i++) {
			sb.append(i).append(',').append(colors[(i / 7) % colors.length]).append("\r\n");
		}
		return sb.toString();
	}

	/** 圧縮ファイルの本文のヘッダーのビット: 1 行目を別枠に保存しているか。 */
	private static boolean firstRecordSeparated(byte[] packed) {
		ByteReader r = new ByteReader(packed, 2);
		r.readLengthPrefixed();
		return (r.readByte() & 1) != 0;
	}

	private static void testHeaderFlag() {
		byte[] withHeader = compressRoundTrip("with header", b(many(300)), "UTF-8");
		check("header row is stored separately", withHeader != null && withHeader[1] == 'Z' && firstRecordSeparated(withHeader));

		StringBuilder sb = new StringBuilder();
		for (int i = 1; i <= 300; i++) {
			sb.append(i).append(',').append(i % 7).append("\r\n");
		}
		byte[] noHeader = compressRoundTrip("without header", b(sb.toString()), "UTF-8");
		check("no header row", noHeader != null && noHeader[1] == 'Z' && !firstRecordSeparated(noHeader));
	}

	private static void testCorrupt() {
		char sep = ',';
		CsvDocument doc = CsvRawParser.parse(b("a\"b,c\r\n\"d\",e\n1,2\n"), "UTF-8", sep);
		byte[] bytes = CsvFormatCodec.write(CsvFormatAnalyzer.analyze(doc));
		boolean ok = true;
		for (int len = 0; len < bytes.length; len++) {
			byte[] truncated = Arrays.copyOf(bytes, len);
			ok &= throwsIllegalArgument(new Runnable() {
				public void run() {
					CsvFormatCodec.read(truncated, 3);
				}
			});
		}
		check("format truncated", ok);

		byte[] packed = CsvCompressor.compress(b(many(300)), "UTF-8");
		check("archive is compressed", packed[1] == 'Z');
		boolean packedOk = true;
		for (int len = 0; len < packed.length; len++) {
			byte[] truncated = Arrays.copyOf(packed, len);
			packedOk &= throwsIllegalArgument(new Runnable() {
				public void run() {
					CsvCompressor.decompress(truncated);
				}
			});
		}
		check("archive truncated", packedOk);
		check("archive bad magic", throwsIllegalArgument(new Runnable() {
			public void run() {
				CsvCompressor.decompress(new byte[] { 'X', 'Z', 0 });
			}
		}));
	}

	private static byte[] unit(int v, boolean big) {
		return big ? new byte[] { (byte) (v >> 8), (byte) v } : new byte[] { (byte) v, (byte) (v >> 8) };
	}

	private static void testRandom() {
		Random random = new Random(20260601L);
		int[] alphabet = { ',', ',', '"', '"', '\r', '\n', '\n', 'a', 'b', ' ', '\t', ';', 0x3042, 0x00, 0xFF, 0x83, 0x5C };
		String[] encodes = { "UTF-8", "MS932", "UTF-16", "UTF-16LE", "UTF-16BE", "ISO-8859-1" };
		boolean ok = true;
		for (String encode : encodes) {
			boolean utf16 = encode.startsWith("UTF-16");
			boolean big = !encode.equals("UTF-16LE");
			for (int iteration = 0; iteration < 1500; iteration++) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				if (utf16 && random.nextBoolean()) {
					byte[] bom = unit(0xFEFF, big);
					out.write(bom, 0, 2);
				}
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
				try {
					char sep = CsvFormatAnalyzer.detectSeparator(csv, encode);
					CsvDocument doc = CsvRawParser.parse(csv, encode, sep);
					CsvFormat format = CsvFormatAnalyzer.analyze(doc);
					CsvFormat restored = CsvFormatCodec.read(CsvFormatCodec.write(format), doc.records.size());
					ok &= sameFormat(format, restored);
					byte[] packed = CsvCompressor.compress(csv, encode);
					ok &= Arrays.equals(CsvCompressor.decompress(packed), csv) && packed.length <= csv.length + 2;
				} catch (RuntimeException e) {
					ok = false;
					System.out.println("random " + encode + " #" + iteration + ": " + e);
				}
			}
		}
		check("random files", ok);
	}

	private static void testFiles() throws Exception {
		File dir = Files.createTempDirectory("csvz").toFile();
		File in = new File(dir, "in.csv");
		File packed = new File(dir, "out" + CsvCompressor.EXTENSION);
		File back = new File(dir, "back.csv");

		byte[] csv = "\"都道府県\",\"人口\"\r\n\"東京都\",\"14000000\"\r\n\"大阪府\",\"8800000\"\r\n".getBytes(Charset.forName("MS932"));
		Files.write(in.toPath(), csv);

		check("cli compress", CsvCompressor.run(new String[] { "c", in.getPath(), packed.getPath() }) == 0);
		check("cli decompress", CsvCompressor.run(new String[] { "d", packed.getPath(), back.getPath() }) == 0);
		check("cli round trip", Arrays.equals(Files.readAllBytes(back.toPath()), csv));
		File bare = new File(dir, "bare");
		File appended = new File(dir, "bare" + CsvCompressor.EXTENSION);
		check("cli appends the extension", CsvCompressor.run(new String[] { "c", in.getPath(), bare.getPath() }) == 0
				&& appended.exists() && !bare.exists());
		check("output path", CsvCompressor.outputPath("a.csv").equals("a.csv" + CsvCompressor.EXTENSION)
				&& CsvCompressor.outputPath("a" + CsvCompressor.EXTENSION).equals("a" + CsvCompressor.EXTENSION)
				&& CsvCompressor.outputPath("A.CSV5963Z").equals("A.CSV5963Z"));
		appended.delete();
		check("cli guess ms932", "MS932".equals(CsvCompressor.guessEncoding(csv)));
		check("cli guess utf-8", "UTF-8".equals(CsvCompressor.guessEncoding(b("東京"))));
		check("cli usage", CsvCompressor.run(new String[] { "x" }) == 1);
		check("cli missing file", CsvCompressor.run(new String[] { "d", new File(dir, "none").getPath(), back.getPath() }) == 1);

		in.delete();
		packed.delete();
		back.delete();
		dir.delete();
	}

	private static void testSamples() throws Exception {
		File sample = new File("src/com/github/novisoftware/csvSampleData/SAMPLE1.csv");
		if (sample.exists()) {
			byte[] csv = Files.readAllBytes(sample.toPath());
			byte[] packed = compressRoundTrip("sample1", csv, "UTF-8");
			System.out.println("SAMPLE1.csv: " + csv.length + " -> " + (packed == null ? -1 : packed.length) + " bytes");
		}

		// 大きめの CSV (CsvZ の全体のサイズ)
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
		byte[] packed = compressRoundTrip("large csv", csv, "UTF-8");
		System.out.println("large csv: " + csv.length + " -> " + (packed == null ? -1 : packed.length) + " bytes");
		check("large csv is smaller", packed != null && packed.length < csv.length);

		// ファイル全体の小さな CSV の、固定のサイズ(オーバーヘッド)
		byte[] tiny = compressRoundTrip("tiny", b("a,b\n1,2\n"), "UTF-8");
		System.out.println("tiny csv (8 bytes): " + (tiny == null ? -1 : tiny.length) + " bytes");
		check("tiny csv is stored", tiny != null && tiny.length == 10 && tiny[1] == 'S');
	}

	public static void main(String[] args) throws Exception {
		testFormatSize();
		testFormatExceptions();
		testHeaderFlag();
		testCorrupt();
		testRandom();
		testFiles();
		testSamples();

		System.out.println("passed: " + passed + ", failed: " + failed);
		if (failed > 0) {
			System.exit(1);
		}
	}
}
