package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import com.github.novisoftware.csv.CsvEncoding;
import com.github.novisoftware.csv.CsvFormat;
import com.github.novisoftware.csv.CsvFormat.QuoteRule;

/**
 * CsvFormat (書式情報) を、できるだけ小さなバイト列にする。
 *
 * <pre>
 * 1 バイト目: bit0-2 文字コード (0 UTF-8, 1 MS932, 2 UTF-16, 3 UTF-16BE, 4 UTF-16LE, 7 その他),
 *             bit3-4 BOM (0 なし, 1 EF BB BF, 2 FE FF, 3 FF FE), bit5 最終行に行末がある,
 *             bit6 区切り文字が ',' 以外, bit7 例外がある
 * [その他の文字コードなら 名前] [区切り文字が ',' 以外なら その文字]
 * 2 バイト目: bit0-1 主な行末 (0 LF, 1 CRLF, 2 CR, 3 なし), bit2-3 1 行目の引用符のルール,
 *             bit4 2 行目以降の列のルールがすべて同じ, bit5-6 そのルール
 * 2 行目以降の列数, [すべて同じでなければ 列ごとのルール (2 ビットずつ)]
 * [例外があれば] 行末の例外の数, 引用符の例外の数, 書式の乱れた項目の数, [あれば 列数の上限 W],
 *   行末の例外: (前との間隔 × 3 + 行末の種類) ..., 引用符の例外: 前との間隔 ..., 書式の乱れた項目: (前との間隔, 元のバイト列) ...
 * </pre>
 * 例外の位置は、レコード × W + 列 の通し番号の、前との間隔で書く。
 * レコード数は、本文の側に書かれているので、保存しない。復元した CsvFormat の統計の項目 (列数、空行) は、空のまま。
 */
public final class CsvFormatCodec {
	private CsvFormatCodec() {
	}

	private static final String[] NAMES = { "UTF-8", "MS932", "UTF-16", "UTF-16BE", "UTF-16LE" };
	private static final int OTHER = 7;
	private static final byte[][] BOMS = { {}, { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF }, { (byte) 0xFE, (byte) 0xFF },
			{ (byte) 0xFF, (byte) 0xFE } };
	private static final Charset UTF8 = Charset.forName("UTF-8");
	private static final int MAX_COLUMNS = 1 << 20;

	/** 行末の種類: 0 LF, 1 CRLF, 2 CR, 3 なし。 */
	private static int terminatorKind(byte[] t, CsvEncoding e) {
		if (t.length == 0) {
			return 3;
		}
		if (e.unitAt(t, 0) == '\n') {
			return 0;
		}
		return t.length == 2 * e.unitSize ? 1 : 2;
	}

	private static byte[] terminatorBytes(int kind, CsvEncoding e) {
		byte[] lf = e.encodeAscii('\n');
		byte[] cr = e.encodeAscii('\r');
		switch (kind) {
		case 0:
			return lf;
		case 1:
			byte[] both = Arrays.copyOf(cr, cr.length + lf.length);
			System.arraycopy(lf, 0, both, cr.length, lf.length);
			return both;
		case 2:
			return cr;
		default:
			return new byte[0];
		}
	}

	public static byte[] write(CsvFormat f) {
		CsvEncoding e = f.encoding;
		int id = OTHER;
		for (int i = 0; i < NAMES.length; i++) {
			if (NAMES[i].equalsIgnoreCase(e.name)) {
				id = i;
			}
		}
		int bomKind = 0;
		for (int k = 1; k < BOMS.length; k++) {
			if (Arrays.equals(BOMS[k], e.bom)) {
				bomKind = k;
			}
		}

		TreeMap<Integer, byte[]> terminators = new TreeMap<Integer, byte[]>(f.terminatorExceptions);
		TreeSet<Long> quotes = new TreeSet<Long>(f.quoteExceptions);
		TreeMap<Long, byte[]> raws = new TreeMap<Long, byte[]>(f.rawExceptions);
		boolean exceptions = !terminators.isEmpty() || !quotes.isEmpty() || !raws.isEmpty();

		ByteWriter w = new ByteWriter();
		w.writeByte(id | bomKind << 3 | (f.lastRecordTerminated ? 1 : 0) << 5 | (f.separator != ',' ? 1 : 0) << 6
				| (exceptions ? 1 : 0) << 7);
		if (id == OTHER) {
			w.writeLengthPrefixed(e.name.getBytes(UTF8));
		}
		if (f.separator != ',') {
			w.writeVarint(f.separator);
		}

		QuoteRule[] rules = f.columnRules;
		boolean uniform = true;
		for (QuoteRule rule : rules) {
			uniform &= rule == rules[0];
		}
		int uniformRule = rules.length > 0 ? rules[0].ordinal() : 0;
		w.writeByte(terminatorKind(f.mainTerminator, e) | f.firstRecordRule.ordinal() << 2 | (uniform ? 1 : 0) << 4
				| (uniform ? uniformRule : 0) << 5);
		w.writeVarint(rules.length);
		if (!uniform) {
			for (int i = 0; i < rules.length; i += 4) {
				int packed = 0;
				for (int j = 0; j < 4 && i + j < rules.length; j++) {
					packed |= rules[i + j].ordinal() << (2 * j);
				}
				w.writeByte(packed);
			}
		}

		if (!exceptions) {
			return w.toByteArray();
		}

		long width = 1;
		for (long key : quotes) {
			width = Math.max(width, (key & 0xFFFFFFFFL) + 1);
		}
		for (long key : raws.keySet()) {
			width = Math.max(width, (key & 0xFFFFFFFFL) + 1);
		}

		w.writeVarint(terminators.size());
		w.writeVarint(quotes.size());
		w.writeVarint(raws.size());
		if (!quotes.isEmpty() || !raws.isEmpty()) {
			w.writeVarint(width);
		}

		int prev = -1;
		for (Map.Entry<Integer, byte[]> x : terminators.entrySet()) {
			w.writeVarint((long) (x.getKey() - prev - 1) * 3 + terminatorKind(x.getValue(), e));
			prev = x.getKey();
		}
		long prevLinear = -1;
		for (long key : quotes) {
			long linear = (key >>> 32) * width + (key & 0xFFFFFFFFL);
			w.writeVarint(linear - prevLinear - 1);
			prevLinear = linear;
		}
		prevLinear = -1;
		for (Map.Entry<Long, byte[]> x : raws.entrySet()) {
			long key = x.getKey();
			long linear = (key >>> 32) * width + (key & 0xFFFFFFFFL);
			w.writeVarint(linear - prevLinear - 1);
			w.writeLengthPrefixed(x.getValue());
			prevLinear = linear;
		}
		return w.toByteArray();
	}

	private static String readName(ByteReader r, int id) {
		if (id == OTHER) {
			return new String(r.readLengthPrefixed(), UTF8);
		}
		if (id < NAMES.length) {
			return NAMES[id];
		}
		throw new IllegalArgumentException("unknown encoding id: " + id);
	}

	private static CsvEncoding encodingFor(String name, int bomKind) {
		CsvEncoding enc = CsvEncoding.of(name, BOMS[bomKind]);
		if (!Arrays.equals(enc.bom, BOMS[bomKind])) {
			throw new IllegalArgumentException("inconsistent BOM");
		}
		return enc;
	}

	/** 書式情報の先頭から、文字コードだけを読む (本文の復号に先に必要)。 */
	public static CsvEncoding encodingOf(byte[] data) {
		ByteReader r = new ByteReader(data, 0);
		int b0 = r.readByte();
		String name = readName(r, b0 & 7);
		if ((b0 >> 6 & 1) != 0) {
			r.readCount(0xFFFF);
		}
		return encodingFor(name, (b0 >> 3) & 3);
	}

	/**
	 * @param recordCount 本文のレコード数
	 */
	public static CsvFormat read(byte[] data, int recordCount) {
		ByteReader r = new ByteReader(data, 0);
		int b0 = r.readByte();
		int id = b0 & 7;
		int bomKind = (b0 >> 3) & 3;
		boolean lastTerminated = (b0 >> 5 & 1) != 0;
		boolean customSeparator = (b0 >> 6 & 1) != 0;
		boolean exceptions = (b0 >> 7 & 1) != 0;

		String name = readName(r, id);
		char separator = customSeparator ? (char) r.readCount(0xFFFF) : ',';

		CsvEncoding enc = encodingFor(name, bomKind);

		int b1 = r.readByte();
		byte[] mainTerminator = terminatorBytes(b1 & 3, enc);
		QuoteRule[] all = QuoteRule.values();
		int firstRule = (b1 >> 2) & 3;
		boolean uniform = (b1 >> 4 & 1) != 0;
		int uniformRule = (b1 >> 5) & 3;

		int columns = r.readCount(MAX_COLUMNS);
		QuoteRule[] rules = new QuoteRule[columns];
		if (uniform) {
			if (columns > 0 && uniformRule >= all.length) {
				throw new IllegalArgumentException("bad quote rule");
			}
			Arrays.fill(rules, columns > 0 ? all[uniformRule] : null);
		}
		else {
			for (int i = 0; i < columns; i += 4) {
				int packed = r.readByte();
				for (int j = 0; j < 4 && i + j < columns; j++) {
					int rule = (packed >> (2 * j)) & 3;
					if (rule >= all.length) {
						throw new IllegalArgumentException("bad quote rule");
					}
					rules[i + j] = all[rule];
				}
			}
		}
		if (firstRule >= all.length) {
			throw new IllegalArgumentException("bad quote rule");
		}

		TreeMap<Integer, byte[]> terminators = new TreeMap<Integer, byte[]>();
		TreeSet<Long> quotes = new TreeSet<Long>();
		TreeMap<Long, byte[]> raws = new TreeMap<Long, byte[]>();
		if (exceptions) {
			int terminatorCount = r.readCount(Math.min(recordCount, r.remaining()));
			int quoteCount = r.readCount(r.remaining());
			int rawCount = r.readCount(r.remaining());
			long width = 1;
			if (quoteCount + rawCount > 0) {
				width = r.readCount(MAX_COLUMNS);
				if (width < 1) {
					throw new IllegalArgumentException("bad width");
				}
			}

			long prev = -1;
			for (int i = 0; i < terminatorCount; i++) {
				long v = r.readVarint();
				int kind = (int) (v % 3);
				prev = prev + 1 + v / 3;
				if (prev >= recordCount) {
					throw new IllegalArgumentException("terminator exception out of range");
				}
				terminators.put((int) prev, terminatorBytes(kind, enc));
			}
			prev = -1;
			for (int i = 0; i < quoteCount; i++) {
				prev = prev + 1 + r.readVarint();
				quotes.add(position(prev, width, recordCount));
			}
			prev = -1;
			for (int i = 0; i < rawCount; i++) {
				prev = prev + 1 + r.readVarint();
				raws.put(position(prev, width, recordCount), r.readLengthPrefixed());
			}
		}
		if (r.remaining() != 0) {
			throw new IllegalArgumentException("trailing data in format");
		}

		return new CsvFormat(enc, separator, recordCount, mainTerminator, lastTerminated, terminators, 0,
				new ArrayList<Integer>(), new TreeMap<Integer, Integer>(), all[firstRule], rules, quotes, raws);
	}

	private static long position(long linear, long width, int recordCount) {
		long record = linear / width;
		if (record >= recordCount) {
			throw new IllegalArgumentException("exception out of range");
		}
		return CsvFormat.key((int) record, (int) (linear % width));
	}
}
