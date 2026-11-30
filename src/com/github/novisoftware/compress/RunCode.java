package com.github.novisoftware.compress;

/**
 * ラン長 (1 以上の整数) の符号。
 */
public enum RunCode {
	/** エリアスのガンマ符号。 */
	GAMMA,
	/** Wyle 符号。 */
	WYLE,
	/** 使われない符号語を詰めた Wyle 符号。 */
	WYLE_PACKED;

	void write(BitWriter w, long v) {
		switch (this) {
		case GAMMA:
			w.writeGamma(v);
			break;
		case WYLE:
			w.writeWyle(v);
			break;
		default:
			w.writeWylePacked(v);
		}
	}

	long read(BitReader r) {
		switch (this) {
		case GAMMA:
			return r.readGamma();
		case WYLE:
			return r.readWyle();
		default:
			return r.readWylePacked();
		}
	}
}
