package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.github.novisoftware.compress.StandardDictionaries.Match;

/**
 * 列どうしの共有。前の列から導ける列は、前の列への参照だけで書く。
 * <pre>
 * 形式の番号 9, 前の列の番号, 0 (同じ内容の列)
 * 形式の番号 9, 前の列の番号, 元の辞書の ID, 版, 対応先の辞書の ID, 版 (同じ family の辞書で、項目の番号が対応する列)
 * </pre>
 */
final class ColumnLink {
	private ColumnLink() {
	}

	static final int ID = 9;

	static boolean isLink(byte[] payload) {
		return payload.length > 0 && (payload[0] & 0xFF) == ID;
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

	static List<byte[]> decode(byte[] payload, int column, List<List<byte[]>> earlier, Charset charset) {
		ByteReader r = new ByteReader(payload, 0);
		if (r.readByte() != ID) {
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
