package com.github.novisoftware.compress;

import java.io.ByteArrayOutputStream;

/**
 * バイト単位の書き出し。整数は LEB128 の可変長整数 (7 ビットずつ、下位から) で書く。
 */
public final class ByteWriter {
	private final ByteArrayOutputStream out = new ByteArrayOutputStream();

	public void writeByte(int b) {
		out.write(b);
	}

	public void writeBytes(byte[] b) {
		out.write(b, 0, b.length);
	}

	public void writeBytes(byte[] b, int off, int len) {
		out.write(b, off, len);
	}

	/** 0 以上の整数を、可変長整数で書く。 */
	public void writeVarint(long v) {
		if (v < 0) {
			throw new IllegalArgumentException("negative: " + v);
		}
		while (v >= 0x80) {
			out.write((int) (v & 0x7F) | 0x80);
			v >>>= 7;
		}
		out.write((int) v);
	}

	/** 長さ + バイト列。 */
	public void writeLengthPrefixed(byte[] b) {
		writeVarint(b.length);
		writeBytes(b);
	}

	/** バイト列と、終端の 0 (unit バイト) を書く。 */
	public void writeZeroTerminated(byte[] value, int unit) {
		writeBytes(value);
		for (int i = 0; i < unit; i++) {
			out.write(0);
		}
	}

	public int size() {
		return out.size();
	}

	public byte[] toByteArray() {
		return out.toByteArray();
	}
}
