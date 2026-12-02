package com.github.novisoftware.compress;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;

import com.github.novisoftware.csv.CsvDocument;
import com.github.novisoftware.csv.CsvFormat;
import com.github.novisoftware.csv.CsvFormatAnalyzer;
import com.github.novisoftware.csv.CsvHeaderDetector;
import com.github.novisoftware.csv.CsvRawParser;

/**
 * CSV ファイルの圧縮・展開。展開すると、元のファイルとバイト単位で一致する。
 *
 * <pre>
 * 圧縮ファイル: "CZ", 書式情報の長さ, 書式情報 (CsvFormatCodec), 本文 (ColumnarTable)
 * 圧縮しても小さくならない場合: "CS", 元のバイト列 (元のサイズ + 2 バイトで済む)
 * </pre>
 * 1 行目がヘッダーと判定されたときは、2 行目以降と別の枠に保存する (CsvHeaderDetector)。
 */
public final class CsvCompressor {
	private CsvCompressor() {
	}

	private static final byte[] MAGIC = { 'C', 'Z' };
	private static final byte[] STORED = { 'C', 'S' };

	/** 圧縮ファイルの拡張子 (他のソフトウェアの形式と重ならないように、固有の名前にしている)。 */
	public static final String EXTENSION = ".csv5963z";

	/** 圧縮ファイルのパス。拡張子がなければ、付ける。 */
	static String outputPath(String path) {
		return path.toLowerCase().endsWith(EXTENSION) ? path : path + EXTENSION;
	}

	/** 先頭の並びから文字コードを推定する。外れても、圧縮・展開は可逆 (区切り文字の判定だけに影響する)。 */
	public static String guessEncoding(byte[] data) {
		if (data.length >= 2 && ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE
				|| (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF)) {
			return "UTF-16";
		}
		try {
			Charset.forName("UTF-8").newDecoder().onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data));
			return "UTF-8";
		} catch (CharacterCodingException e) {
			return "MS932";
		}
	}

	public static byte[] compress(byte[] csv, String encode) {
		char separator = CsvFormatAnalyzer.detectSeparator(csv, encode);
		CsvDocument doc = CsvRawParser.parse(csv, encode, separator);
		CsvFormat format = CsvFormatAnalyzer.analyze(doc);

		ByteWriter w = new ByteWriter();
		w.writeBytes(MAGIC);
		w.writeLengthPrefixed(CsvFormatCodec.write(format));
		w.writeBytes(ColumnarTable.encode(CsvFormatAnalyzer.bodiesOf(doc), doc.encoding.unitSize,
				CsvHeaderDetector.hasHeader(doc), null, doc.encoding.charset));
		byte[] result = w.toByteArray();

		if (!Arrays.equals(decompress(result), csv)) {
			throw new IllegalStateException("round trip check failed");
		}
		if (result.length >= csv.length + STORED.length) {
			byte[] stored = Arrays.copyOf(STORED, STORED.length + csv.length);
			System.arraycopy(csv, 0, stored, STORED.length, csv.length);
			return stored;
		}
		return result;
	}

	public static byte[] decompress(byte[] data) {
		if (data.length >= STORED.length && Arrays.equals(Arrays.copyOf(data, STORED.length), STORED)) {
			return Arrays.copyOfRange(data, STORED.length, data.length);
		}
		ByteReader r = new ByteReader(data, 0);
		for (byte m : MAGIC) {
			if (r.readByte() != m) {
				throw new IllegalArgumentException("not a compressed CSV file");
			}
		}
		byte[] formatBytes = r.readLengthPrefixed();
		List<List<byte[]>> bodies = ColumnarTable.decode(r.readBytes(r.remaining()),
				CsvFormatCodec.encodingOf(formatBytes).charset);
		return CsvFormatCodec.read(formatBytes, bodies.size()).rebuild(bodies);
	}

	static int run(String[] args) {
		if (args.length < 3 || !(args[0].equals("c") || args[0].equals("d"))) {
			System.err.println("usage: CsvCompressor c <in.csv> <out> [encode]   (compress. <out> に拡張子 " + EXTENSION + " を付ける)");
			System.err.println("       CsvCompressor d <in> <out.csv>             (decompress)");
			return 1;
		}
		try {
			byte[] in = Files.readAllBytes(Paths.get(args[1]));
			byte[] out = args[0].equals("c")
					? compress(in, args.length >= 4 ? args[3] : guessEncoding(in))
					: decompress(in);
			String outPath = args[0].equals("c") ? outputPath(args[2]) : args[2];
			Files.write(Paths.get(outPath), out);
			System.out.println(in.length + " -> " + out.length + " bytes (" + outPath + ")");
			return 0;
		} catch (IOException | IllegalArgumentException | IllegalStateException e) {
			System.err.println("error: " + e);
			return 1;
		}
	}

	public static void main(String[] args) {
		System.exit(run(args));
	}
}
