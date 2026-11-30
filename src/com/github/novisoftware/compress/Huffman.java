package com.github.novisoftware.compress;

import java.util.Arrays;
import java.util.PriorityQueue;

/**
 * 正準ハフマン符号。符号長を、符号長ごとの記号の数と、(符号長, 記号の番号) の順に並べた記号の並びで表す。
 * 符号長が同じ記号は、並びの順に、数値が 1 ずつ増える符号語を持つ。
 */
final class Huffman {
	private Huffman() {
	}

	static final int MAX_LENGTH = 62;

	/** 頻度 (すべて 1 以上、2 種類以上) から、ハフマン符号の符号長を求める。 */
	static int[] lengths(long[] freq) {
		int n = freq.length;
		PriorityQueue<long[]> queue = new PriorityQueue<long[]>(n, (a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
		for (int i = 0; i < n; i++) {
			queue.add(new long[] { freq[i], i });
		}

		int[] left = new int[2 * n];
		int[] right = new int[2 * n];
		int next = n;
		while (queue.size() > 1) {
			long[] a = queue.poll();
			long[] b = queue.poll();
			left[next] = (int) a[1];
			right[next] = (int) b[1];
			queue.add(new long[] { a[0] + b[0], next });
			next++;
		}

		// 子は親より先に作られるので、根から順に、深さを決められる。
		int[] depth = new int[2 * n];
		for (int id = next - 1; id >= n; id--) {
			depth[left[id]] = depth[id] + 1;
			depth[right[id]] = depth[id] + 1;
		}
		return Arrays.copyOf(depth, n);
	}

	/** 符号長ごとの記号の数 (添字 1 〜 maxLen)。 */
	static int[] counts(int[] lens, int maxLen) {
		int[] counts = new int[maxLen + 1];
		for (int len : lens) {
			counts[len]++;
		}
		return counts;
	}

	/** (符号長, 記号の番号) の順に並べた、記号の番号。 */
	static int[] order(int[] lens, int[] counts) {
		int[] start = new int[counts.length + 1];
		for (int len = 1; len < counts.length; len++) {
			start[len + 1] = start[len] + counts[len];
		}
		int[] order = new int[lens.length];
		for (int symbol = 0; symbol < lens.length; symbol++) {
			order[start[lens[symbol]]++] = symbol;
		}
		return order;
	}

	/** 記号の番号ごとの、正準ハフマン符号の符号語。 */
	static long[] codes(int[] lens, int[] order) {
		long[] codes = new long[lens.length];
		long code = 0;
		int prev = lens[order[0]];
		for (int k = 0; k < order.length; k++) {
			int symbol = order[k];
			int len = lens[symbol];
			if (k > 0) {
				code = (code + 1) << (len - prev);
			}
			codes[symbol] = code;
			prev = len;
		}
		return codes;
	}

	/** 符号長ごとの記号の数が、n 個の記号の、完全な符号 (すき間も重なりもない) になっているか調べる。 */
	static void validate(int[] counts, int maxLen, int n) {
		long free = 1;
		int assigned = 0;
		for (int len = 1; len <= maxLen; len++) {
			free = (free << 1) - counts[len];
			assigned += counts[len];
			if (free < 0 || free > n - assigned) {
				throw new IllegalArgumentException("bad Huffman table");
			}
		}
		if (free != 0 || assigned != n) {
			throw new IllegalArgumentException("bad Huffman table");
		}
	}

	/** 1 つの符号語を読み、(符号長, 記号の番号) の並びでの位置を返す。 */
	static int decode(BitReader r, int[] counts, int maxLen) {
		long code = 0;
		long first = 0;
		int index = 0;
		for (int len = 1; len <= maxLen; len++) {
			code = (code << 1) | r.readBit();
			int count = counts[len];
			if (code - first < count) {
				return index + (int) (code - first);
			}
			index += count;
			first = (first + count) << 1;
		}
		throw new IllegalArgumentException("bad Huffman code");
	}
}
