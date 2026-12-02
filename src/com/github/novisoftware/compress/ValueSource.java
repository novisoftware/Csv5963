package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 値の表を、番号で参照する元になる、バイト列の並び。標準辞書か、前の列の異なる値 (出現順)。
 * 列は、この並びの番号で値を表し、並びにない値だけを文字列として持つ。
 */
final class ValueSource {
	/** 標準辞書を使う場合。そうでなければ null。 */
	final StandardDictionary standard;

	/** 前の列を使う場合の、その列の番号。そうでなければ -1。 */
	final int column;

	/** 並び。標準辞書で、その文字コードで表せない項目は null。 */
	final byte[][] entries;

	private final Charset charset;
	private final Map<ByteKey, Integer> index;

	private ValueSource(StandardDictionary standard, Charset charset, int column, byte[][] entries, Map<ByteKey, Integer> index) {
		this.standard = standard;
		this.charset = charset;
		this.column = column;
		this.entries = entries;
		this.index = index;
	}

	static ValueSource ofStandard(StandardDictionary dict, Charset charset) {
		return new ValueSource(dict, charset, -1, dict.bytes(charset), null);
	}

	/** 前の列の、異なる値 (出現順) とその番号の対応から作る。 */
	static ValueSource ofColumn(int column, List<byte[]> distinct, Map<ByteKey, Integer> index) {
		return new ValueSource(null, null, column, distinct.toArray(new byte[0][]), index);
	}

	/** 前の列の値 (レコード順) から作る (復号側)。 */
	static ValueSource ofColumn(int column, List<byte[]> values) {
		List<byte[]> distinct = new ArrayList<byte[]>();
		Map<ByteKey, Integer> index = new HashMap<ByteKey, Integer>();
		for (byte[] v : values) {
			ByteKey key = new ByteKey(v);
			if (!index.containsKey(key)) {
				index.put(key, distinct.size());
				distinct.add(v);
			}
		}
		return ofColumn(column, distinct, index);
	}

	/** v の番号。ないときは -1。 */
	int ordinalOf(byte[] v) {
		if (standard != null) {
			return standard.ordinalOf(v, charset);
		}
		Integer i = index.get(new ByteKey(v));
		return i == null ? -1 : i;
	}

	/** 形式の番号のバイトに加える印。 */
	int flag() {
		return standard != null ? ColumnCodec.DICT_FLAG : ColumnCodec.REF_FLAG;
	}

	void writeHeader(ByteWriter w) {
		if (standard != null) {
			w.writeVarint(standard.id);
			w.writeVarint(standard.version);
		}
		else {
			w.writeVarint(column);
		}
	}
}
