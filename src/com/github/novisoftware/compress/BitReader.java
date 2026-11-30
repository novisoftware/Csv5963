package com.github.novisoftware.compress;

/**
 * ビット単位の読み取り (上位ビットから)。不正なデータは IllegalArgumentException にする。
 */
public final class BitReader {
	private final byte[] data;
	private final int start;
	private long bitPos = 0;

	public BitReader(byte[] data, int start) {
		this.data = data;
		this.start = start;
	}

	public int readBit() {
		long idx = start + (bitPos >> 3);
		if (idx >= data.length) {
			throw new IllegalArgumentException("unexpected end of data");
		}
		int bit = (data[(int) idx] >> (7 - (int) (bitPos & 7))) & 1;
		bitPos++;
		return bit;
	}

	public long readBits(int n) {
		long v = 0;
		for (int i = 0; i < n; i++) {
			v = (v << 1) | readBit();
		}
		return v;
	}

	/** エリアスのガンマ符号を読む。 */
	public long readGamma() {
		int zeros = 0;
		while (readBit() == 0) {
			zeros++;
			if (zeros > 62) {
				throw new IllegalArgumentException("bad gamma code");
			}
		}
		return (1L << zeros) | readBits(zeros);
	}

	/** 読んでいる途中で、終端の 0 までの 1 の個数を数える。 */
	private int readOnes(int limit) {
		int ones = 0;
		while (readBit() == 1) {
			ones++;
			if (ones > limit) {
				throw new IllegalArgumentException("bad Wyle code");
			}
		}
		return ones;
	}

	/** Wyle 符号を読む (BitWriter.writeWyle)。 */
	public long readWyle() {
		int n = readOnes(60) + 2;
		return readBits(n) + 1;
	}

	/** 詰めた Wyle 符号を読む (BitWriter.writeWylePacked)。 */
	public long readWylePacked() {
		int n = readOnes(59) + 2;
		return ((1L << n) | readBits(n)) - 3;
	}

	/** 読み終えた位置を、バイト境界に切り上げた、data 上の位置。 */
	public int alignedPosition() {
		return start + (int) ((bitPos + 7) >> 3);
	}
}
