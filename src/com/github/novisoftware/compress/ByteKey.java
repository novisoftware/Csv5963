package com.github.novisoftware.compress;

import java.util.Arrays;

/** バイト列を、HashMap のキーにするための包み。 */
final class ByteKey {
	final byte[] bytes;
	private final int hash;

	ByteKey(byte[] bytes) {
		this.bytes = bytes;
		this.hash = Arrays.hashCode(bytes);
	}

	@Override
	public int hashCode() {
		return hash;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof ByteKey && Arrays.equals(bytes, ((ByteKey) o).bytes);
	}
}
