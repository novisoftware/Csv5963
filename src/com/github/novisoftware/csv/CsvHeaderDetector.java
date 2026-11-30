package com.github.novisoftware.csv;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 1 行目がヘッダー(列名)かどうかを、2 行目以降との違いから推定する。
 * 判定が外れても、可逆性には影響しない (圧縮率だけに影響する)。
 *
 * <pre>
 * 列ごとの手掛かり:
 *   2 行目以降が数値の列で、1 行目が数値でない: +2 / 1 行目も数値: -1
 *   2 行目以降が少ない種類の値 (4 行以上で、種類数が行数の半分以下) の列で、
 *     1 行目の値がその中にない: +1 / ある: -1
 *   1 行目と 2 行目以降で、引用符の有無の傾向が違う: +1
 * 全体の手掛かり:
 *   1 行目だけ列数が違う: +1
 *   1 行目に、同じ名前が複数ある: -1
 * </pre>
 * 合計が THRESHOLD 以上ならヘッダーとする。値の種類が多い文字列だけの表では、手掛かりがなく、ヘッダーなしと判定する。
 */
public final class CsvHeaderDetector {
	private CsvHeaderDetector() {
	}

	public static final int THRESHOLD = 2;

	/** 先頭に符号、数字、小数点が 1 つまでの文字列。 */
	static boolean isNumber(String s) {
		int digits = 0;
		int dots = 0;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c >= '0' && c <= '9') {
				digits++;
			}
			else if (c == '.' && ++dots == 1) {
				continue;
			}
			else if ((c == '+' || c == '-') && i == 0) {
				continue;
			}
			else {
				return false;
			}
		}
		return digits > 0;
	}

	public static int score(CsvDocument doc) {
		List<CsvRecord> records = doc.records;
		if (records.size() < 2 || records.get(0).items.isEmpty()) {
			return 0;
		}
		List<CsvItem> first = records.get(0).items;

		List<CsvRecord> data = new ArrayList<CsvRecord>();
		Map<Integer, Integer> sizes = new TreeMap<Integer, Integer>();
		for (int r = 1; r < records.size(); r++) {
			int size = records.get(r).items.size();
			if (size > 0) {
				data.add(records.get(r));
				Integer count = sizes.get(size);
				sizes.put(size, count == null ? 1 : count + 1);
			}
		}
		if (data.isEmpty()) {
			return 0;
		}

		int score = 0;
		int mode = 0;
		int modeCount = 0;
		for (Map.Entry<Integer, Integer> e : sizes.entrySet()) {
			if (e.getValue() >= modeCount) {
				mode = e.getKey();
				modeCount = e.getValue();
			}
		}
		if (first.size() != mode) {
			score++;
		}

		Set<String> names = new HashSet<String>();
		for (CsvItem item : first) {
			String text = item.getText();
			if (text != null && !text.isEmpty() && !names.add(text)) {
				score--;
				break;
			}
		}

		for (int c = 0; c < first.size(); c++) {
			CsvItem head = first.get(c);
			if (head.irregular) {
				continue;
			}

			List<String> texts = new ArrayList<String>();
			int quoted = 0;
			int plain = 0;
			for (CsvRecord record : data) {
				if (record.items.size() <= c || record.items.get(c).irregular) {
					continue;
				}
				CsvItem item = record.items.get(c);
				if (item.quoted) {
					quoted++;
				}
				else {
					plain++;
				}
				String text = item.getText();
				if (text != null && !text.isEmpty()) {
					texts.add(text);
				}
			}

			if (quoted != plain && head.quoted != quoted > plain) {
				score++;
			}

			String headText = head.getText();
			if (headText == null || headText.isEmpty() || texts.isEmpty()) {
				continue;
			}
			int numeric = 0;
			for (String text : texts) {
				if (isNumber(text)) {
					numeric++;
				}
			}
			if (numeric * 10 >= texts.size() * 9) {
				score += isNumber(headText) ? -1 : 2;
			}
			else if (texts.size() >= 4) {
				Set<String> values = new HashSet<String>(texts);
				if (values.size() * 2 <= texts.size()) {
					score += values.contains(headText) ? -1 : 1;
				}
			}
		}
		return score;
	}

	public static boolean hasHeader(CsvDocument doc) {
		return score(doc) >= THRESHOLD;
	}
}
