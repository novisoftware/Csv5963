package com.github.novisoftware.compress;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * 標準辞書 (ISO / JIS などの、決まった値の並び)。圧縮ファイルは、辞書の ID と版で参照する。
 * 一度公開した (id, version) の内容は、決して変えない。変更するときは、新しい版 (または ID) を追加する。
 *
 * 同じ family の辞書は、項目の番号が対応している (都道府県のコードと名前など)。
 */
public final class StandardDictionary {
	public final int id;
	public final int version;
	public final String family;
	public final String name;
	public final String[] entries;

	private final Map<Charset, byte[][]> bytes = new HashMap<Charset, byte[][]>();
	private final Map<Charset, Map<ByteKey, Integer>> index = new HashMap<Charset, Map<ByteKey, Integer>>();

	StandardDictionary(int id, int version, String family, String name, String[] entries) {
		this.id = id;
		this.version = version;
		this.family = family;
		this.name = name;
		this.entries = entries;
	}

	/** 文字コードごとの、項目のバイト列。その文字コードで表せない項目は null。 */
	public synchronized byte[][] bytes(Charset charset) {
		byte[][] result = bytes.get(charset);
		if (result == null) {
			result = new byte[entries.length][];
			Map<ByteKey, Integer> map = new HashMap<ByteKey, Integer>();
			for (int i = 0; i < entries.length; i++) {
				try {
					java.nio.ByteBuffer buffer = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
							.onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(entries[i]));
					result[i] = new byte[buffer.remaining()];
					buffer.get(result[i]);
					map.put(new ByteKey(result[i]), i);
				} catch (CharacterCodingException e) {
					result[i] = null;
				}
			}
			bytes.put(charset, result);
			index.put(charset, map);
		}
		return result;
	}

	/** バイト列と一致する項目の番号。なければ -1。 */
	synchronized int ordinalOf(byte[] body, Charset charset) {
		bytes(charset);
		Integer ordinal = index.get(charset).get(new ByteKey(body));
		return ordinal == null ? -1 : ordinal;
	}

	/** 項目の並びの CRC32 (内容を固定するテストに使う)。 */
	public long crc() {
		CRC32 crc = new CRC32();
		for (String entry : entries) {
			crc.update(entry.getBytes(Charset.forName("UTF-8")));
			crc.update('\n');
		}
		return crc.getValue();
	}
}
