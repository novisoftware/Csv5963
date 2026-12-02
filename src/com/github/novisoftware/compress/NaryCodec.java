package com.github.novisoftware.compress;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;

/**
 * N 進数の桁の並びと、バイナリ (大きな整数のバイト列) の相互変換。
 *
 * 桁 d[0], d[1], ..., d[count-1] (各 0 以上 N 未満) を、d[0] を最上位の桁とする N 進数の整数として、
 * 必要な最小のバイト数 (上位に 0 を埋める) のビッグエンディアンで表す。
 * バイト数は N と桁数から決まるので、バイト数そのものは保存しなくてよい。
 */
public final class NaryCodec {
	private NaryCodec() {
	}

	private static BigInteger limit(int n, int count) {
		return BigInteger.valueOf(n).pow(count);
	}

	/** N 進数 count 桁を表すのに必要なバイト数。 */
	public static int byteLength(int n, int count) {
		if (n <= 1 || count == 0) {
			return 0;
		}
		return (limit(n, count).subtract(BigInteger.ONE).bitLength() + 7) / 8;
	}

	/**
	 * 1 つのかたまり (チャンク) にまとめる桁数 k。k 桁を 1 つの long にまとめ、かたまりどうしを BigInteger で結合する。
	 * 1 桁を表すビット数を bits として k = 62 / bits とするので、N^k < 2^62 になる。
	 * 63 にしないのは、N が 2 のべき乗のとき N^k が 2^63 になり、long からあふれるため。
	 */
	private static int chunkDigits(int n) {
		int bits = 32 - Integer.numberOfLeadingZeros(n - 1);
		return Math.max(1, 62 / bits);
	}

	private static long power(int n, int k) {
		long v = 1;
		for (int i = 0; i < k; i++) {
			v *= n;
		}
		return v;
	}

	private static BigInteger basePow(Map<Integer, BigInteger> cache, long base, int exponent) {
		BigInteger p = cache.get(exponent);
		if (p == null) {
			p = BigInteger.valueOf(base).pow(exponent);
			cache.put(exponent, p);
		}
		return p;
	}

	public static byte[] toBytes(int[] digits, int n) {
		int count = digits.length;
		int byteLen = byteLength(n, count);
		if (byteLen == 0) {
			return new byte[0];
		}

		int k = chunkDigits(n);
		long base = power(n, k);
		int chunks = (count + k - 1) / k;
		int pad = chunks * k - count;

		long[] values = new long[chunks];
		for (int ci = 0; ci < chunks; ci++) {
			long v = 0;
			for (int j = 0; j < k; j++) {
				int idx = ci * k + j - pad;
				int d = idx < 0 ? 0 : digits[idx];
				if (d < 0 || d >= n) {
					throw new IllegalArgumentException("digit out of range: " + d);
				}
				v = v * n + d;
			}
			values[ci] = v;
		}

		BigInteger value = combine(values, 0, chunks, base, new HashMap<Integer, BigInteger>());

		byte[] b = value.toByteArray();
		byte[] out = new byte[byteLen];
		int srcStart = Math.max(0, b.length - byteLen);
		int len = b.length - srcStart;
		System.arraycopy(b, srcStart, out, byteLen - len, len);
		return out;
	}

	private static BigInteger combine(long[] values, int lo, int hi, long base, Map<Integer, BigInteger> cache) {
		if (hi - lo == 1) {
			return BigInteger.valueOf(values[lo]);
		}
		int mid = (lo + hi) >>> 1;
		BigInteger left = combine(values, lo, mid, base, cache);
		BigInteger right = combine(values, mid, hi, base, cache);
		return left.multiply(basePow(cache, base, hi - mid)).add(right);
	}

	public static int[] fromBytes(byte[] bytes, int n, int count) {
		int[] digits = new int[count];
		if (count == 0) {
			return digits;
		}
		if (n <= 0) {
			throw new IllegalArgumentException("no digits can be decoded when n = " + n);
		}
		if (n == 1) {
			return digits;
		}
		if (bytes.length != byteLength(n, count)) {
			throw new IllegalArgumentException("bad binary length");
		}

		BigInteger value = new BigInteger(1, bytes);
		if (value.compareTo(limit(n, count)) >= 0) {
			throw new IllegalArgumentException("binary value out of range");
		}

		int k = chunkDigits(n);
		long base = power(n, k);
		int chunks = (count + k - 1) / k;
		int pad = chunks * k - count;

		long[] values = new long[chunks];
		split(value, values, 0, chunks, base, new HashMap<Integer, BigInteger>());

		for (int ci = 0; ci < chunks; ci++) {
			long v = values[ci];
			for (int j = k - 1; j >= 0; j--) {
				int idx = ci * k + j - pad;
				int d = (int) (v % n);
				v /= n;
				if (idx >= 0) {
					digits[idx] = d;
				}
			}
		}
		return digits;
	}

	private static void split(BigInteger value, long[] out, int lo, int hi, long base, Map<Integer, BigInteger> cache) {
		if (hi - lo == 1) {
			out[lo] = value.longValue();
			return;
		}
		int mid = (lo + hi) >>> 1;
		BigInteger[] qr = value.divideAndRemainder(basePow(cache, base, hi - mid));
		split(qr[0], out, lo, mid, base, cache);
		split(qr[1], out, mid, hi, base, cache);
	}
}
