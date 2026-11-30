package com.github.novisoftware.compress;

import java.util.ArrayList;
import java.util.List;

/**
 * 表 (レコード × 項目の本文) を、列ごとにまとめて (カラムナー形式で) 保存する。
 *
 * 1 行目 (ヘッダーのことが多い) は 2 行目以降と別物として扱い、必要なら、列とは別の枠に、そのまま保存する。
 *
 * <pre>
 * ヘッダー 1 バイト (上位 4 ビット: 版 (1)、bit1: unit が 2、bit0: 1 行目を別枠にする)
 * レコード数
 * 形 (レコードごとの列数を、(列数, 連続するレコード数) の組で): 組の数, [列数, 個数] × 組の数
 * 別枠の 1 行目: [長さ, バイト列] × (1 行目の列数)
 * 列数 (別枠にした行を除く、レコードの最大の列数)
 * 列ごと: 長さ, ColumnCodec の符号化結果
 * </pre>
 */
public final class ColumnarTable {
	private ColumnarTable() {
	}

	private static final int VERSION = 1;
	private static final int MAX_COLUMNS = 1 << 20;

	/**
	 * @param bodies レコードごとの、項目の本文。空行は空のリスト。レコードごとに列数が違ってもよい。
	 * @param unit 文字コードの 1 単位のバイト数 (1 または 2)
	 * @param separateFirst 1 行目を、列とは別の枠に保存する
	 * @param forced 全列にこの形式を使う。null なら、列ごとに最小のものを選ぶ。列挙で書けない列は RAW になる。
	 */
	public static byte[] encode(List<List<byte[]>> bodies, int unit, boolean separateFirst, ColumnCodec.Kind forced) {
		if (unit != 1 && unit != 2) {
			throw new IllegalArgumentException("unit must be 1 or 2");
		}
		int n = bodies.size();

		ByteWriter w = new ByteWriter();
		w.writeByte((VERSION << 4) | (unit == 2 ? 2 : 0) | (separateFirst ? 1 : 0));
		w.writeVarint(n);

		// 形
		List<int[]> shape = new ArrayList<int[]>();
		for (List<byte[]> record : bodies) {
			int[] last = shape.isEmpty() ? null : shape.get(shape.size() - 1);
			if (last != null && last[0] == record.size()) {
				last[1]++;
			}
			else {
				shape.add(new int[] { record.size(), 1 });
			}
		}
		w.writeVarint(shape.size());
		for (int[] pair : shape) {
			w.writeVarint(pair[0]);
			w.writeVarint(pair[1]);
		}

		int dataStart = 0;
		if (separateFirst && n >= 1) {
			for (byte[] item : bodies.get(0)) {
				w.writeLengthPrefixed(item);
			}
			dataStart = 1;
		}

		int maxColumns = 0;
		for (int r = dataStart; r < n; r++) {
			maxColumns = Math.max(maxColumns, bodies.get(r).size());
		}
		w.writeVarint(maxColumns);

		for (int c = 0; c < maxColumns; c++) {
			List<byte[]> values = new ArrayList<byte[]>();
			for (int r = dataStart; r < n; r++) {
				List<byte[]> record = bodies.get(r);
				if (record.size() > c) {
					values.add(record.get(c));
				}
			}
			byte[] payload = forced == null
					? ColumnCodec.encodeBest(values, unit)
					: ColumnCodec.encodeOrRaw(forced, values, unit);
			w.writeLengthPrefixed(payload);
		}

		return w.toByteArray();
	}

	public static List<List<byte[]>> decode(byte[] data) {
		ByteReader r = new ByteReader(data, 0);
		int head = r.readByte();
		if (head >> 4 != VERSION || (head & 0x0C) != 0) {
			throw new IllegalArgumentException("unsupported table header");
		}
		boolean separateFirst = (head & 1) != 0;
		int unit = (head & 2) != 0 ? 2 : 1;
		int n = r.readCount(ColumnCodec.MAX_RECORDS);

		int[] counts = new int[n];
		int pairs = r.readCount(n);
		int pos = 0;
		for (int i = 0; i < pairs; i++) {
			int columns = r.readCount(MAX_COLUMNS);
			int run = r.readCount(n - pos);
			for (int j = 0; j < run; j++) {
				counts[pos++] = columns;
			}
		}
		if (pos != n) {
			throw new IllegalArgumentException("bad record shape");
		}

		List<List<byte[]>> result = new ArrayList<List<byte[]>>(n);
		for (int i = 0; i < n; i++) {
			result.add(new ArrayList<byte[]>(Math.min(counts[i], 16)));
		}

		int dataStart = 0;
		if (separateFirst && n >= 1) {
			for (int c = 0; c < counts[0]; c++) {
				result.get(0).add(r.readLengthPrefixed());
			}
			dataStart = 1;
		}

		int maxColumns = r.readCount(MAX_COLUMNS);
		int expectedMax = 0;
		for (int i = dataStart; i < n; i++) {
			expectedMax = Math.max(expectedMax, counts[i]);
		}
		if (maxColumns != expectedMax) {
			throw new IllegalArgumentException("bad column count");
		}

		// 列ごとに復号して、レコードの順に、項目を戻す。列 c を持つレコードは、列の値を先頭から順に使う。
		for (int c = 0; c < maxColumns; c++) {
			byte[] payload = r.readLengthPrefixed();
			List<byte[]> values = ColumnCodec.decode(payload, unit);
			int next = 0;
			for (int i = dataStart; i < n; i++) {
				if (counts[i] > c) {
					if (next >= values.size()) {
						throw new IllegalArgumentException("too few values in column " + c);
					}
					result.get(i).add(values.get(next++));
				}
			}
			if (next != values.size()) {
				throw new IllegalArgumentException("too many values in column " + c);
			}
		}

		if (r.remaining() != 0) {
			throw new IllegalArgumentException("trailing data");
		}
		return result;
	}
}
