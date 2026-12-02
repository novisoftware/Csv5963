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
 * 形式の番号 13, 区切りの長さ, 区切り, 部品の列の数, 部品の列の番号 × 部品の列の数 (連結: 部品の列の値を、区切りを挟んで並べた列。部品は、前後どちらの列でもよい)
 * </pre>
 */
final class ColumnLink {
	private ColumnLink() {
	}

	static final int ID = 9;

	/** 前の列の値から、この列の値が決まる (関数従属)。 */
	static final int FUNCTION_ID = 10;

	/** 他の列の値を連結した列。 */
	static final int CONCAT_ID = 13;

	static boolean isLink(byte[] payload) {
		return payload.length > 0
				&& ((payload[0] & 0xFF) == ID || (payload[0] & 0xFF) == FUNCTION_ID || (payload[0] & 0xFF) == CONCAT_ID);
	}

	/** 連結の列か。連結の列は、前の列を参照する他の列より後に復号する。 */
	static boolean isConcat(byte[] payload) {
		return payload.length > 0 && (payload[0] & 0xFF) == CONCAT_ID;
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
		if (ref >= column || ref >= earlier.size() || earlier.get(ref) == null) {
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

	/** 連結の部品にする列の数の上限。 */
	static final int MAX_PARTS = 4;

	/** 連結の区切りの長さの上限 (バイト)。 */
	static final int MAX_SEPARATOR = 16;

	/** 1 つの列について、調べる連結の組み合わせの数の上限。 */
	private static final int MAX_RULES = 8;
	private static final int MAX_STEPS = 10000;

	/** 連結の組み合わせ (部品の列の番号と、区切り)。 */
	private static final class Rule {
		final int[] columns;
		final byte[] separator;

		Rule(int[] columns, byte[] separator) {
			this.columns = columns;
			this.separator = separator;
		}
	}

	private static boolean startsWith(byte[] a, int pos, byte[] prefix) {
		if (pos + prefix.length > a.length) {
			return false;
		}
		for (int i = 0; i < prefix.length; i++) {
			if (a[pos + i] != prefix[i]) {
				return false;
			}
		}
		return true;
	}

	private static boolean contains(byte[] a, byte[] part) {
		for (int pos = 0; pos + part.length <= a.length; pos++) {
			if (startsWith(a, pos, part)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 1 つのレコード (t) を、部品の列の値 (pivot) を並べたものとして分解する組み合わせを探す。
	 * 最初の部品の後で、区切り (0 〜 MAX_SEPARATOR バイト) を決め、以降は同じ区切りで、部品を並べる。
	 */
	private static void search(byte[] t, byte[][] pivot, int[] candidates, int[] chosen, int depth, int pos, byte[] separator,
			List<Rule> rules, int[] steps) {
		for (int c = 0; c < candidates.length; c++) {
			if (++steps[0] > MAX_STEPS || rules.size() >= MAX_RULES) {
				return;
			}
			byte[] part = pivot[c];
			if (!startsWith(t, pos, part)) {
				continue;
			}
			chosen[depth] = candidates[c];
			int end = pos + part.length;
			if (end == t.length) {
				if (depth >= 1) {
					rules.add(new Rule(Arrays.copyOf(chosen, depth + 1), separator));
				}
				continue;
			}
			if (depth + 1 >= MAX_PARTS) {
				continue;
			}
			if (depth == 0) {
				for (int s = 0; s <= MAX_SEPARATOR && end + s < t.length; s++) {
					search(t, pivot, candidates, chosen, 1, end + s, Arrays.copyOfRange(t, end, end + s), rules, steps);
				}
			}
			else if (startsWith(t, end, separator) && end + separator.length < t.length) {
				search(t, pivot, candidates, chosen, depth + 1, end + separator.length, separator, rules, steps);
			}
		}
	}

	/** rule で、列のすべてのレコードが再現できるか。 */
	private static boolean verify(Rule rule, List<byte[]> values, List<List<byte[]>> columns) {
		for (int r = 0; r < values.size(); r++) {
			byte[] t = values.get(r);
			int pos = 0;
			for (int j = 0; j < rule.columns.length; j++) {
				if (j > 0) {
					if (!startsWith(t, pos, rule.separator)) {
						return false;
					}
					pos += rule.separator.length;
				}
				byte[] part = columns.get(rule.columns[j]).get(r);
				if (!startsWith(t, pos, part)) {
					return false;
				}
				pos += part.length;
			}
			if (pos != t.length) {
				return false;
			}
		}
		return true;
	}

	/**
	 * 他の列の値を連結した列を、部品の列の番号だけにする。連結で決まらなければ null。
	 * 部品は、前後どちらの列でもよいが、連結の列として決まった列 (derived) は、部品にしない (復号の順序が循環しないため)。
	 * すべての組み合わせを試すのではなく、最も長い値のレコード 1 つを分解して、組み合わせの候補を作り、全レコードで確かめる。
	 *
	 * @param derived 連結の列として決まった列
	 */
	static byte[] tryEncodeConcat(int column, List<List<byte[]>> columns, boolean[] derived) {
		List<byte[]> values = columns.get(column);
		int n = values.size();
		if (n < 2) {
			return null;
		}
		int pivotRow = -1;
		int longest = 0;
		for (int r = 0; r < n; r++) {
			if (values.get(r).length > longest) {
				longest = values.get(r).length;
				pivotRow = r;
			}
		}
		if (pivotRow < 0) {
			return null;
		}
		byte[] t = values.get(pivotRow);

		List<Integer> usable = new ArrayList<Integer>();
		for (int k = 0; k < columns.size(); k++) {
			if (k == column || derived[k] || columns.get(k).size() != n) {
				continue;
			}
			byte[] part = columns.get(k).get(pivotRow);
			if (part.length > 0 && part.length < t.length && contains(t, part)) {
				usable.add(k);
			}
		}
		if (usable.size() < 2) {
			return null;
		}
		int[] candidates = new int[usable.size()];
		byte[][] pivot = new byte[candidates.length][];
		for (int i = 0; i < candidates.length; i++) {
			candidates[i] = usable.get(i);
			pivot[i] = columns.get(candidates[i]).get(pivotRow);
		}

		List<Rule> rules = new ArrayList<Rule>();
		search(t, pivot, candidates, new int[MAX_PARTS], 0, 0, new byte[0], rules, new int[1]);

		Rule best = null;
		for (Rule rule : rules) {
			if ((best == null || rule.columns.length < best.columns.length) && verify(rule, values, columns)) {
				best = rule;
			}
		}
		if (best == null) {
			return null;
		}
		ByteWriter w = new ByteWriter();
		w.writeByte(CONCAT_ID);
		w.writeLengthPrefixed(best.separator);
		w.writeVarint(best.columns.length);
		for (int k : best.columns) {
			w.writeVarint(k);
		}
		return w.toByteArray();
	}

	/** 連結の列の、部品の列の番号。 */
	static int[] concatParts(byte[] payload) {
		ByteReader r = new ByteReader(payload, 0);
		if (r.readByte() != CONCAT_ID) {
			throw new IllegalArgumentException("not a concatenation");
		}
		r.readBytes(r.readCount(MAX_SEPARATOR));
		int count = r.readCount(MAX_PARTS);
		if (count < 2) {
			throw new IllegalArgumentException("bad concatenation");
		}
		int[] columns = new int[count];
		for (int i = 0; i < count; i++) {
			columns[i] = r.readCount(0xFFFFF);
		}
		return columns;
	}

	private static List<byte[]> decodeConcat(ByteReader r, int column, List<List<byte[]>> columns) {
		byte[] separator = r.readBytes(r.readCount(MAX_SEPARATOR));
		int count = r.readCount(MAX_PARTS);
		if (count < 2) {
			throw new IllegalArgumentException("bad concatenation");
		}
		List<List<byte[]>> parts = new ArrayList<List<byte[]>>();
		for (int i = 0; i < count; i++) {
			int k = r.readCount(0xFFFFF);
			if (k == column || k >= columns.size() || columns.get(k) == null) {
				throw new IllegalArgumentException("bad part of a concatenation");
			}
			parts.add(columns.get(k));
		}
		if (r.remaining() != 0) {
			throw new IllegalArgumentException("trailing data in a concatenation");
		}
		int n = parts.get(0).size();
		for (List<byte[]> part : parts) {
			if (part.size() != n) {
				throw new IllegalArgumentException("parts of a concatenation differ in length");
			}
		}
		List<byte[]> result = new ArrayList<byte[]>(n);
		for (int i = 0; i < n; i++) {
			int length = separator.length * (count - 1);
			for (List<byte[]> part : parts) {
				length += part.get(i).length;
			}
			byte[] value = new byte[length];
			int pos = 0;
			for (int j = 0; j < count; j++) {
				if (j > 0) {
					System.arraycopy(separator, 0, value, pos, separator.length);
					pos += separator.length;
				}
				byte[] p = parts.get(j).get(i);
				System.arraycopy(p, 0, value, pos, p.length);
				pos += p.length;
			}
			result.add(value);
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
		if (id == CONCAT_ID) {
			return decodeConcat(r, column, earlier);
		}
		if (id != ID) {
			throw new IllegalArgumentException("not a column link");
		}
		int ref = r.readCount(0xFFFFF);
		if (ref >= column || ref >= earlier.size() || earlier.get(ref) == null) {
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
