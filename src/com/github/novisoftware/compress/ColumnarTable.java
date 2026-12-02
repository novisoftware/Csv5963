package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

import com.github.novisoftware.compress.StandardDictionaries.Match;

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
 * 列ごと: 長さ, ColumnCodec の符号化結果 (または、ColumnLink: 前の列から導ける列への参照、前の列の値から決まる列)
 * </pre>
 */
public final class ColumnarTable {
	private ColumnarTable() {
	}

	private static final int VERSION = 1;
	private static final int MAX_COLUMNS = 1 << 20;

	public static byte[] encode(List<List<byte[]>> bodies, int unit, boolean separateFirst, ColumnCodec.Kind forced) {
		return encode(bodies, unit, separateFirst, forced, null);
	}

	/**
	 * @param bodies レコードごとの、項目の本文。空行は空のリスト。レコードごとに列数が違ってもよい。
	 * @param unit 文字コードの 1 単位のバイト数 (1 または 2)
	 * @param separateFirst 1 行目を、列とは別の枠に保存する
	 * @param forced 全列にこの形式を使う (標準辞書と列の共有は使わない)。null なら、列ごとに最小のものを選ぶ。列挙で書けない列は RAW になる。
	 * @param charset 指定すると、標準辞書を使う形式と、列どうしの共有 (前の列から導ける列) も候補にする。
	 * 復号でも同じ charset が必要。
	 */
	public static byte[] encode(List<List<byte[]>> bodies, int unit, boolean separateFirst, ColumnCodec.Kind forced,
			Charset charset) {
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

		List<List<byte[]>> columns = new ArrayList<List<byte[]>>();
		for (int c = 0; c < maxColumns; c++) {
			List<byte[]> values = new ArrayList<byte[]>();
			for (int r = dataStart; r < n; r++) {
				List<byte[]> record = bodies.get(r);
				if (record.size() > c) {
					values.add(record.get(c));
				}
			}
			columns.add(values);
		}

		boolean share = forced == null;

		// 連結で決まる列 (部品は、前後どちらの列でもよい)。他の列のリンクの参照先には、しない (復号の順序が循環しないように)。
		boolean[] derived = new boolean[maxColumns];
		byte[][] concatenations = new byte[maxColumns][];
		List<List<byte[]>> linkable = columns;
		if (share) {
			for (int c = 0; c < maxColumns; c++) {
				concatenations[c] = ColumnLink.tryEncodeConcat(c, columns, derived);
				derived[c] = concatenations[c] != null;
			}
			linkable = new ArrayList<List<byte[]>>(columns);
			for (int c = 0; c < maxColumns; c++) {
				if (derived[c]) {
					linkable.set(c, new ArrayList<byte[]>());
				}
			}
		}

		List<List<Match>> matches = null;
		if (share && charset != null) {
			matches = new ArrayList<List<Match>>();
			for (int c = 0; c < maxColumns; c++) {
				matches.add(derived[c] ? new ArrayList<Match>() : StandardDictionaries.fullMatches(columns.get(c), charset));
			}
		}

		List<ColumnLink.Ids> ids = null;
		if (share) {
			ids = new ArrayList<ColumnLink.Ids>();
			for (List<byte[]> values : linkable) {
				ids.add(new ColumnLink.Ids(values));
			}
		}

		for (int c = 0; c < maxColumns; c++) {
			List<byte[]> values = columns.get(c);
			byte[] payload = share ? concatenations[c] : null;
			if (payload == null && share) {
				payload = ColumnLink.tryEncode(c, linkable, matches);
			}
			if (payload == null) {
				payload = forced == null
						? ColumnCodec.encodeBest(values, unit, charset, ColumnLink.references(c, ids))
						: ColumnCodec.encodeOrRaw(forced, values, unit);
				byte[] function = share ? ColumnLink.tryEncodeFunction(c, linkable, ids, unit, charset, payload.length) : null;
				if (function != null) {
					payload = function;
				}
			}
			w.writeLengthPrefixed(payload);
		}

		return w.toByteArray();
	}

	public static List<List<byte[]>> decode(byte[] data) {
		return decode(data, null);
	}

	/**
	 * @param charset 標準辞書を使った列や、辞書で共有した列の復号に必要。使っていない表では null でよい。
	 */
	public static List<List<byte[]>> decode(byte[] data, Charset charset) {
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

		// 列ごとに復号する。連結の列は、部品の列 (前後どちらでもよい) を復号した後に復号する。
		List<byte[]> payloads = new ArrayList<byte[]>();
		for (int c = 0; c < maxColumns; c++) {
			payloads.add(r.readLengthPrefixed());
		}
		List<List<byte[]>> decoded = new ArrayList<List<byte[]>>();
		List<Integer> pending = new ArrayList<Integer>();
		for (int c = 0; c < maxColumns; c++) {
			byte[] payload = payloads.get(c);
			if (ColumnLink.isConcat(payload)) {
				decoded.add(null);
				pending.add(c);
			}
			else {
				decoded.add(ColumnLink.isLink(payload)
						? ColumnLink.decode(payload, c, decoded, unit, charset)
						: ColumnCodec.decode(payload, unit, charset, decoded));
			}
		}
		while (!pending.isEmpty()) {
			boolean progress = false;
			for (int i = 0; i < pending.size(); i++) {
				int c = pending.get(i);
				byte[] payload = payloads.get(c);
				boolean ready = true;
				for (int part : ColumnLink.concatParts(payload)) {
					ready &= part < maxColumns && decoded.get(part) != null;
				}
				if (ready) {
					decoded.set(c, ColumnLink.decode(payload, c, decoded, unit, charset));
					pending.remove(i--);
					progress = true;
				}
			}
			if (!progress) {
				throw new IllegalArgumentException("unresolved concatenation");
			}
		}

		// レコードの順に、項目を戻す。列 c を持つレコードは、列の値を先頭から順に使う。
		for (int c = 0; c < maxColumns; c++) {
			List<byte[]> values = decoded.get(c);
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
