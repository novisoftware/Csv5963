package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.github.novisoftware.compress.StandardDictionaries.Match;

/**
 * 列どうしの共有。前の列から導ける列は、前の列への参照だけで書く。
 * <pre>
 * 形式の番号 9, 前の列の番号, 0 (同じ内容の列)
 * 形式の番号 9, 前の列の番号, 元の辞書の ID, 版, 対応先の辞書の ID, 版 (同じ family の辞書で、項目の番号が対応する列)
 * 形式の番号 10, 前の列の番号, ColumnCodec の符号化結果 (関数従属: 前の列の値の種類を出現順に並べたときの、対応する値のリスト)
 * </pre>
 */
final class ColumnLink {
	private ColumnLink() {
	}

	static final int ID = 9;

	/** 前の列の値から、この列の値が決まる (関数従属)。 */
	static final int FUNCTION_ID = 10;

	static boolean isLink(byte[] payload) {
		return payload.length > 0 && ((payload[0] & 0xFF) == ID || (payload[0] & 0xFF) == FUNCTION_ID);
	}

	/** 列の値の種類を、出現順に 0, 1, ... と数えたときの、レコードごとの番号。 */
	static final class Ids {
		final int[] id;
		final int distinct;

		/** 異なる値 (出現順) と、その番号。 */
		final List<byte[]> distinctValues = new ArrayList<byte[]>();
		final Map<ByteKey, Integer> index = new HashMap<ByteKey, Integer>();

		Ids(List<byte[]> values) {
			id = new int[values.size()];
			for (int i = 0; i < id.length; i++) {
				ByteKey key = new ByteKey(values.get(i));
				Integer d = index.get(key);
				if (d == null) {
					d = index.size();
					index.put(key, d);
					distinctValues.add(values.get(i));
				}
				id[i] = d;
			}
			distinct = index.size();
		}
	}

	/** 値の並びの元の候補にする、前の列の数の上限。 */
	static final int MAX_REFERENCES = 3;

	/**
	 * 値の表を、前の列の値の並びで持つ候補を選ぶ。
	 * この列の異なる値のうち、前の列にもある値が 2 個以上で、半分以上のとき、その前の列を候補にする。
	 * 共通の値が多い順に、MAX_REFERENCES 個まで。実際に使うかどうかは、符号化したサイズを比べて決める。
	 */
	static List<ValueSource> references(int column, List<Ids> ids) {
		Ids target = ids.get(column);
		final List<int[]> found = new ArrayList<int[]>();
		for (int k = 0; k < column; k++) {
			Ids src = ids.get(k);
			int common = 0;
			for (byte[] v : target.distinctValues) {
				if (src.index.containsKey(new ByteKey(v))) {
					common++;
				}
			}
			if (common >= 2 && common * 2 >= target.distinct) {
				found.add(new int[] { k, common });
			}
		}
		java.util.Collections.sort(found, new java.util.Comparator<int[]>() {
			public int compare(int[] a, int[] b) {
				return b[1] != a[1] ? b[1] - a[1] : a[0] - b[0];
			}
		});
		List<ValueSource> result = new ArrayList<ValueSource>();
		for (int i = 0; i < found.size() && i < MAX_REFERENCES; i++) {
			int k = found.get(i)[0];
			result.add(ValueSource.ofColumn(k, ids.get(k).distinctValues, ids.get(k).index));
		}
		return result;
	}

	/**
	 * 前の列の値から決まる列を、関数従属のリンクにする。導ける前の列がない場合や、リンクが limit バイト以上になる場合は null。
	 *
	 * @param limit 比べる相手 (この列を単独で符号化した結果) のバイト数
	 */
	static byte[] tryEncodeFunction(int column, List<List<byte[]>> columns, List<Ids> ids, int unit, Charset charset, int limit) {
		List<byte[]> values = columns.get(column);
		Ids target = ids.get(column);
		byte[] best = null;
		for (int k = 0; k < column; k++) {
			Ids src = ids.get(k);
			if (src.id.length != values.size() || src.distinct >= values.size()) {
				continue;
			}
			int[] first = new int[src.distinct];
			Arrays.fill(first, -1);
			boolean ok = true;
			for (int i = 0; i < values.size() && ok; i++) {
				int s = src.id[i];
				if (first[s] < 0) {
					first[s] = i;
				}
				else {
					ok = target.id[first[s]] == target.id[i];
				}
			}
			if (!ok) {
				continue;
			}
			List<byte[]> mapping = new ArrayList<byte[]>(first.length);
			for (int row : first) {
				mapping.add(values.get(row));
			}
			ByteWriter w = new ByteWriter();
			w.writeByte(FUNCTION_ID);
			w.writeVarint(k);
			w.writeBytes(ColumnCodec.encodeBest(mapping, unit, charset));
			byte[] candidate = w.toByteArray();
			if (candidate.length < limit && (best == null || candidate.length < best.length)) {
				best = candidate;
			}
		}
		return best;
	}

	private static List<byte[]> decodeFunction(ByteReader r, int column, List<List<byte[]>> earlier, int unit, Charset charset) {
		int ref = r.readCount(0xFFFFF);
		if (ref >= column || ref >= earlier.size()) {
			throw new IllegalArgumentException("bad column link");
		}
		List<byte[]> mapping = ColumnCodec.decode(r.readBytes(r.remaining()), unit, charset, earlier);
		Map<ByteKey, Integer> seen = new HashMap<ByteKey, Integer>();
		List<byte[]> result = new ArrayList<byte[]>(earlier.get(ref).size());
		for (byte[] value : earlier.get(ref)) {
			ByteKey key = new ByteKey(value);
			Integer d = seen.get(key);
			if (d == null) {
				d = seen.size();
				if (d >= mapping.size()) {
					throw new IllegalArgumentException("too few values in a function link");
				}
				seen.put(key, d);
			}
			result.add(mapping.get(d));
		}
		if (seen.size() != mapping.size()) {
			throw new IllegalArgumentException("too many values in a function link");
		}
		return result;
	}

	static boolean sameValues(List<byte[]> a, List<byte[]> b) {
		if (a.size() != b.size()) {
			return false;
		}
		for (int i = 0; i < a.size(); i++) {
			if (!Arrays.equals(a.get(i), b.get(i))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 前の列から導ける列のリンクを作る。導けなければ null。
	 *
	 * @param columns すべての列の値
	 * @param matches 列ごとの、すべての値が一致する辞書 (charset が null なら辞書による共有はしない)
	 */
	static byte[] tryEncode(int column, List<List<byte[]>> columns, List<List<Match>> matches) {
		List<byte[]> values = columns.get(column);
		if (values.isEmpty()) {
			return null;
		}
		for (int k = 0; k < column; k++) {
			if (sameValues(columns.get(k), values)) {
				ByteWriter w = new ByteWriter();
				w.writeByte(ID);
				w.writeVarint(k);
				w.writeVarint(0);
				return w.toByteArray();
			}
		}
		if (matches == null) {
			return null;
		}
		for (int k = 0; k < column; k++) {
			for (Match src : matches.get(k)) {
				for (Match dst : matches.get(column)) {
					if (src.dict.family.equals(dst.dict.family) && Arrays.equals(src.ordinals, dst.ordinals)) {
						ByteWriter w = new ByteWriter();
						w.writeByte(ID);
						w.writeVarint(k);
						w.writeVarint(src.dict.id);
						w.writeVarint(src.dict.version);
						w.writeVarint(dst.dict.id);
						w.writeVarint(dst.dict.version);
						return w.toByteArray();
					}
				}
			}
		}
		return null;
	}

	static List<byte[]> decode(byte[] payload, int column, List<List<byte[]>> earlier, int unit, Charset charset) {
		ByteReader r = new ByteReader(payload, 0);
		int id = r.readByte();
		if (id == FUNCTION_ID) {
			return decodeFunction(r, column, earlier, unit, charset);
		}
		if (id != ID) {
			throw new IllegalArgumentException("not a column link");
		}
		int ref = r.readCount(0xFFFFF);
		if (ref >= column || ref >= earlier.size()) {
			throw new IllegalArgumentException("bad column link");
		}
		List<byte[]> source = earlier.get(ref);

		List<byte[]> result;
		int srcId = r.readCount(0xFFFF);
		if (srcId == 0) {
			result = new ArrayList<byte[]>(source);
		}
		else {
			if (charset == null) {
				throw new IllegalArgumentException("cannot read a column link that uses a standard dictionary");
			}
			StandardDictionary src = StandardDictionaries.get(srcId, r.readCount(0xFFFF));
			StandardDictionary dst = StandardDictionaries.get(r.readCount(0xFFFF), r.readCount(0xFFFF));
			if (src == null || dst == null || !src.family.equals(dst.family)) {
				throw new IllegalArgumentException("bad dictionaries in a column link");
			}
			byte[][] target = dst.bytes(charset);
			result = new ArrayList<byte[]>(source.size());
			for (byte[] value : source) {
				int ordinal = src.ordinalOf(value, charset);
				if (ordinal < 0 || target[ordinal] == null) {
					throw new IllegalArgumentException("value not in the dictionary");
				}
				result.add(target[ordinal]);
			}
		}
		if (r.remaining() != 0) {
			throw new IllegalArgumentException("trailing data in column link");
		}
		return result;
	}
}
