package com.github.novisoftware.compress;

import java.io.ByteArrayOutputStream;

/**
 * ビット単位の書き出し (上位ビットから)。最後の端数は、0 で埋めてバイト境界に揃える。
 */
public final class BitWriter {
	private final ByteArrayOutputStream out = new ByteArrayOutputStream();
	private int current = 0;
	private int count = 0;
	private long total = 0;

	public void writeBit(int bit) {
		current = (current << 1) | (bit & 1);
		count++;
		total++;
		if (count == 8) {
			out.write(current);
			current = 0;
			count = 0;
		}
	}

	public byte[] toByteArray() {
		if (count > 0) {
			out.write(current << (8 - count));
			current = 0;
			count = 0;
		}
		return out.toByteArray();
	}

	/** これまでに書いたビット数 (端数の埋めは含まない)。 */
	public long bitCount() {
		return total;
	}

	/** 下位 n ビットを、上位から書く (n は 0〜63)。 */
	public void writeBits(long value, int n) {
		for (int i = n - 1; i >= 0; i--) {
			writeBit((int) (value >>> i) & 1);
		}
	}

	/**
	 * エリアスのガンマ符号で、1 以上の整数を書く。
	 * 桁数 n + 1 の値を、n 個の 0 と、値そのもの (n + 1 ビット) で表す。
	 */
	public void writeGamma(long x) {
		if (x < 1) {
			throw new IllegalArgumentException("gamma code needs x >= 1: " + x);
		}
		int n = 63 - Long.numberOfLeadingZeros(x);
		writeBits(0, n);
		writeBits(x, n + 1);
	}

	/**
	 * Wyle 符号で、1 以上の整数を書く。小さい値に短い符号を割り当てる可変長符号。
	 * u = x - 1 の桁数を n (2 以上) として、(n - 2) 個の 1、0、u (n ビット) の順に書く。
	 * 0xx: 1〜4, 10xxx: 5〜8 (10000〜10011 は使わない), 110xxxx: 9〜16, ...
	 */
	public void writeWyle(long x) {
		if (x < 1) {
			throw new IllegalArgumentException("Wyle code needs x >= 1: " + x);
		}
		long u = x - 1;
		int n = Math.max(2, 64 - Long.numberOfLeadingZeros(u));
		writeBits(-1L, n - 2);
		writeBit(0);
		writeBits(u, n);
	}

	/**
	 * Wyle 符号の、使われない符号語を詰めた形で、1 以上の整数を書く。
	 * 0xx: 1〜4, 10xxx: 5〜12, 110xxxx: 13〜28, ... (k 個の 1、0、k + 2 ビットで、2^(k+2) 個の値)。
	 * x + 3 の 2 進表記から、先頭の 1 を除いたものを、k 個の 1 と 0 の後に書く。
	 */
	public void writeWylePacked(long x) {
		if (x < 1) {
			throw new IllegalArgumentException("Wyle code needs x >= 1: " + x);
		}
		long w = x + 3;
		int length = 64 - Long.numberOfLeadingZeros(w);
		writeBits(-1L, length - 3);
		writeBit(0);
		writeBits(w, length - 1);
	}
}
