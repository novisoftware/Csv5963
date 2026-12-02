package com.github.novisoftware.compress;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 文字列の部分の汎用圧縮 (Deflate。zlib のヘッダーなし)。展開後のバイト数を先に知らせて、不正なデータでの巨大な確保を防ぐ。
 */
final class Deflate {
	private Deflate() {
	}

	/** 展開後のバイト数の上限。 */
	static final int MAX_LENGTH = 1 << 28;

	static byte[] compress(byte[] data) {
		Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION, true);
		try {
			deflater.setInput(data);
			deflater.finish();
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			byte[] buffer = new byte[4096];
			while (!deflater.finished()) {
				out.write(buffer, 0, deflater.deflate(buffer));
			}
			return out.toByteArray();
		} finally {
			deflater.end();
		}
	}

	/** 展開後が、ちょうど rawLength バイトになるデータだけを受け付ける。 */
	static byte[] inflate(byte[] compressed, int rawLength) {
		if (rawLength < 0 || rawLength > MAX_LENGTH || rawLength > compressed.length * 1032L + 64) {
			throw new IllegalArgumentException("bad inflated length: " + rawLength);
		}
		Inflater inflater = new Inflater(true);
		try {
			// zlib のヘッダーなしの場合、入力の末尾に 1 バイト余分に必要 (Inflater の説明)
			inflater.setInput(Arrays.copyOf(compressed, compressed.length + 1));
			byte[] out = new byte[rawLength];
			int pos = 0;
			while (pos < rawLength) {
				int n = inflater.inflate(out, pos, rawLength - pos);
				if (n == 0) {
					throw new IllegalArgumentException("inflated data is too short");
				}
				pos += n;
			}
			if (inflater.inflate(new byte[1]) != 0 || !inflater.finished()) {
				throw new IllegalArgumentException("inflated data is too long");
			}
			return out;
		} catch (DataFormatException e) {
			throw new IllegalArgumentException("bad compressed data: " + e.getMessage());
		} finally {
			inflater.end();
		}
	}
}
