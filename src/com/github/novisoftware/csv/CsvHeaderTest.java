package com.github.novisoftware.csv;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.util.Random;

/**
 * CsvHeaderDetector の自己検証テスト。 main で実行し、失敗があれば終了コード 1 で終わる。
 */
public class CsvHeaderTest {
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

	private static CsvDocument parse(String text, char sep) {
		return CsvRawParser.parse(text.getBytes(Charset.forName("UTF-8")), "UTF-8", sep);
	}

	private static void header(String name, String text, boolean expected) {
		CsvDocument doc = parse(text, ',');
		int score = CsvHeaderDetector.score(doc);
		check(name + " (score " + score + ")", CsvHeaderDetector.hasHeader(doc) == expected);
	}

	public static void main(String[] args) {
		// ヘッダーあり
		header("numeric column and a text name", "id,name\n1,a\n2,b\n3,c\n", true);
		header("low cardinality columns", "color,size\nred,S\nblue,M\nred,S\nblue,M\nred,S\nblue,M\nred,S\nblue,M\n", true);
		header("quoted header only", "\"a\",\"b\"\n1,2\n3,4\n", true);
		header("quoted text header only", "\"name\",\"city\"\nAlice,Tokyo\nBob,Osaka\n", true);
		header("first record has more columns", "id,name,extra\n1,a\n2,b\n", true);
		header("crlf", "id,flag\r\n1,Y\r\n2,N\r\n", true);

		// ヘッダーなし
		header("numbers only", "1,2\n3,4\n5,6\n", false);
		header("repeating values, no header", "red,S\nred,S\nblue,M\nred,S\nblue,M\nred,L\nblue,S\nred,M\n", false);
		header("all quoted text", "\"Alice\",\"Tokyo\"\n\"Bob\",\"Osaka\"\n", false);
		header("duplicate names", "a,a\n1,2\n3,4\n", true);

		// 判定の手掛かりがない場合は、ヘッダーなし
		header("unique text only", "name,city\nAlice,Tokyo\nBob,Osaka\n", false);
		header("single record", "a,b,c\n", false);
		header("empty", "", false);
		header("blank lines only", "\n\n", false);
		header("header and blank lines", "id,name\n\n\n", false);

		// 不正な項目、UTF-16
		header("irregular first item", "a\"b,c\n1,2\n3,4\n", true);
		CsvDocument utf16 = CsvRawParser.parse("id,name\r\n1,a\r\n2,b\r\n3,c\r\n".getBytes(Charset.forName("UTF-16LE")), "UTF-16LE", ',');
		check("utf-16 header", CsvHeaderDetector.hasHeader(utf16));

		CsvDocument tab = parse("id\tname\n1\ta\n2\tb\n", '\t');
		check("tab header", CsvHeaderDetector.hasHeader(tab));

		// 数値の判定
		check("number: integer", CsvHeaderDetector.isNumber("123"));
		check("number: signed decimal", CsvHeaderDetector.isNumber("-1.5") && CsvHeaderDetector.isNumber("+0.25"));
		check("number: not numbers", !CsvHeaderDetector.isNumber("") && !CsvHeaderDetector.isNumber("-")
				&& !CsvHeaderDetector.isNumber("1.2.3") && !CsvHeaderDetector.isNumber("1a") && !CsvHeaderDetector.isNumber("."));

		// どんなデータでも、例外にならない
		Random random = new Random(20260701L);
		int[] alphabet = { ',', '"', '\r', '\n', 'a', '1', '.', ' ', 0x00, 0xFF, 0x83 };
		boolean ok = true;
		for (String encode : new String[] { "UTF-8", "MS932", "UTF-16LE" }) {
			for (int iteration = 0; iteration < 2000; iteration++) {
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				int length = random.nextInt(50);
				for (int i = 0; i < length; i++) {
					int v = alphabet[random.nextInt(alphabet.length)];
					out.write(v);
					if (encode.equals("UTF-16LE")) {
						out.write(0);
					}
				}
				try {
					CsvHeaderDetector.score(CsvRawParser.parse(out.toByteArray(), encode, ','));
				} catch (RuntimeException e) {
					ok = false;
					System.out.println("random " + encode + " #" + iteration + ": " + e);
				}
			}
		}
		check("random data", ok);

		System.out.println("passed: " + passed + ", failed: " + failed);
		if (failed > 0) {
			System.exit(1);
		}
	}
}
