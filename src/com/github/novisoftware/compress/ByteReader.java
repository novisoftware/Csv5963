package com.github.novisoftware.compress;

import java.util.Arrays;

/**
 * バイト単位の読み取り。不正なデータは IllegalArgumentException にする。
 */
public final class ByteReader {
	private final byte[] data;
	private int pos;

	public ByteReader(byte[] data, int pos) {
		this.data = data;
		this.pos = pos;
	}

	public byte[] data() {
		return data;
	}

	public int position() {
		return pos;
	}

	public void setPosition(int pos) {
		if (pos < 0 || pos > data.length) {
			throw new IllegalArgumentException("bad position: " + pos);
		}
		this.pos = pos;
	}

	public int remaining() {
		return data.length - pos;
	}

	public int readByte() {
		if (pos >= data.length) {
			throw new IllegalArgumentException("unexpected end of data");
		}
		return data[pos++] & 0xFF;
	}

	public long readVarint() {
		long result = 0;
		int shift = 0;
		while (true) {
			int b = readByte();
			if (shift == 63 && (b & 0x7E) != 0) {
				throw new IllegalArgumentException("varint overflow");
			}
			result |= (long) (b & 0x7F) << shift;
			if ((b & 0x80) == 0) {
				break;
			}
			shift += 7;
			if (shift > 63) {
				throw new IllegalArgumentException("varint too long");
			}
		}
		if (result < 0) {
			throw new IllegalArgumentException("varint overflow");
		}
		return result;
	}

	/** 上限を超える値は不正とする。 */
	public int readCount(long limit) {
		long v = readVarint();
		if (v > limit) {
			throw new IllegalArgumentException("count too large: " + v);
		}
		return (int) v;
	}

	public byte[] readBytes(int n) {
		if (n < 0 || n > remaining()) {
			throw new IllegalArgumentException("unexpected end of data");
		}
		byte[] b = Arrays.copyOfRange(data, pos, pos + n);
		pos += n;
		return b;
	}

	public byte[] readLengthPrefixed() {
		return readBytes(readCount(remaining()));
	}

	/** unit バイトが連続して 0 になる位置 (unit バイト単位) までを読み、終端を読み飛ばす。 */
	public byte[] readZeroTerminated(int unit) {
		int start = pos;
		int p = pos;
		while (true) {
			if (p + unit > data.length) {
				throw new IllegalArgumentException("unterminated string");
			}
			boolean zero = true;
			for (int i = 0; i < unit; i++) {
				if (data[p + i] != 0) {
					zero = false;
					break;
				}
			}
			if (zero) {
				break;
			}
			p += unit;
		}
		pos = p + unit;
		return Arrays.copyOfRange(data, start, p);
	}
}
