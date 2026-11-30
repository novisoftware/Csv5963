package com.github.novisoftware.compress;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 標準辞書の一覧。ID は、一度決めたら変えない (圧縮ファイルが参照する)。
 *
 * <pre>
 * 都道府県 (JIS X 0401): 1 名称 / 2 短縮名 / 3 コード 2 桁 / 4 コード (数値) / 5 ISO 3166-2:JP / 6 ローマ字
 * 曜日 (月曜始まり、ISO 8601): 10 月〜日 / 11 月曜日〜日曜日 / 12 Mon〜Sun / 13 Monday〜Sunday / 14 曜日番号 1〜7
 * 月: 20 1月〜12月 / 21 Jan〜Dec / 22 January〜December / 23 1〜12 / 24 01〜12
 * 国・地域 (ISO 3166-1 alpha-2): 30
 * 通貨 (ISO 4217、主要なもの): 31
 * 性別 (ISO 5218): 40 コード / 41 日本語 / 42 English
 * </pre>
 */
public final class StandardDictionaries {
	private StandardDictionaries() {
	}

	private static final List<StandardDictionary> ALL = new ArrayList<StandardDictionary>();

	private static String[] words(String s) {
		return s.split(" ");
	}

	private static String[] numbers(String prefix, int from, int to, int width) {
		String[] result = new String[to - from + 1];
		for (int i = from; i <= to; i++) {
			result[i - from] = prefix + String.format("%0" + width + "d", i);
		}
		return result;
	}

	private static void add(int id, String family, String name, String[] entries) {
		ALL.add(new StandardDictionary(id, 1, family, name, entries));
	}

	static {
		String family = "jp-prefecture";
		add(1, family, "都道府県名", words("北海道 青森県 岩手県 宮城県 秋田県 山形県 福島県 茨城県 栃木県 群馬県 埼玉県 千葉県 東京都 神奈川県 新潟県 富山県 石川県 福井県 山梨県 長野県 岐阜県 静岡県 愛知県 三重県 滋賀県 京都府 大阪府 兵庫県 奈良県 和歌山県 鳥取県 島根県 岡山県 広島県 山口県 徳島県 香川県 愛媛県 高知県 福岡県 佐賀県 長崎県 熊本県 大分県 宮崎県 鹿児島県 沖縄県"));
		add(2, family, "都道府県の短縮名", words("北海道 青森 岩手 宮城 秋田 山形 福島 茨城 栃木 群馬 埼玉 千葉 東京 神奈川 新潟 富山 石川 福井 山梨 長野 岐阜 静岡 愛知 三重 滋賀 京都 大阪 兵庫 奈良 和歌山 鳥取 島根 岡山 広島 山口 徳島 香川 愛媛 高知 福岡 佐賀 長崎 熊本 大分 宮崎 鹿児島 沖縄"));
		add(3, family, "都道府県コード(2 桁)", numbers("", 1, 47, 2));
		add(4, family, "都道府県コード(数値)", numbers("", 1, 47, 1));
		add(5, family, "ISO 3166-2:JP", numbers("JP-", 1, 47, 2));
		add(6, family, "都道府県のローマ字", words("Hokkaido Aomori Iwate Miyagi Akita Yamagata Fukushima Ibaraki Tochigi Gunma Saitama Chiba Tokyo Kanagawa Niigata Toyama Ishikawa Fukui Yamanashi Nagano Gifu Shizuoka Aichi Mie Shiga Kyoto Osaka Hyogo Nara Wakayama Tottori Shimane Okayama Hiroshima Yamaguchi Tokushima Kagawa Ehime Kochi Fukuoka Saga Nagasaki Kumamoto Oita Miyazaki Kagoshima Okinawa"));

		family = "weekday";
		add(10, family, "曜日(1 文字)", words("月 火 水 木 金 土 日"));
		add(11, family, "曜日", words("月曜日 火曜日 水曜日 木曜日 金曜日 土曜日 日曜日"));
		add(12, family, "曜日(英語の略称)", words("Mon Tue Wed Thu Fri Sat Sun"));
		add(13, family, "曜日(英語)", words("Monday Tuesday Wednesday Thursday Friday Saturday Sunday"));
		add(14, family, "曜日番号(ISO 8601)", numbers("", 1, 7, 1));

		family = "month";
		add(20, family, "月", words("1月 2月 3月 4月 5月 6月 7月 8月 9月 10月 11月 12月"));
		add(21, family, "月(英語の略称)", words("Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec"));
		add(22, family, "月(英語)", words("January February March April May June July August September October November December"));
		add(23, family, "月(数値)", numbers("", 1, 12, 1));
		add(24, family, "月(2 桁)", numbers("", 1, 12, 2));

		add(30, "iso3166-1-alpha2", "ISO 3166-1 alpha-2", words("AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ "
				+ "BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ "
				+ "CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ "
				+ "DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR "
				+ "GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY "
				+ "HK HM HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP "
				+ "KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY "
				+ "MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ "
				+ "NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA "
				+ "RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ "
				+ "TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM US UY UZ "
				+ "VA VC VE VG VI VN VU WF WS YE YT ZA ZM ZW"));

		add(31, "iso4217", "ISO 4217(主要な通貨)", words("AED AFN ALL AMD ANG AOA ARS AUD AWG AZN BAM BBD BDT BGN BHD BIF BMD BND BOB BRL BSD BTN BWP BYN BZD "
				+ "CAD CDF CHF CLP CNY COP CRC CUP CVE CZK DJF DKK DOP DZD EGP ERN ETB EUR FJD FKP GBP GEL GHS GIP GMD GNF GTQ GYD "
				+ "HKD HNL HTG HUF IDR ILS INR IQD IRR ISK JMD JOD JPY KES KGS KHR KMF KPW KRW KWD KYD KZT LAK LBP LKR LRD LSL LYD "
				+ "MAD MDL MGA MKD MMK MNT MOP MRU MUR MVR MWK MXN MYR MZN NAD NGN NIO NOK NPR NZD OMR PAB PEN PGK PHP PKR PLN PYG "
				+ "QAR RON RSD RUB RWF SAR SBD SCR SDG SEK SGD SHP SLE SOS SRD SSP STN SVC SYP SZL THB TJS TMT TND TOP TRY TTD TWD TZS "
				+ "UAH UGX USD UYU UZS VES VND VUV WST XAF XCD XOF XPF YER ZAR ZMW ZWL"));

		family = "iso5218";
		add(40, family, "ISO 5218 コード", words("0 1 2 9"));
		add(41, family, "ISO 5218(日本語)", words("不明 男性 女性 適用不能"));
		add(42, family, "ISO 5218(English)", new String[] { "Not known", "Male", "Female", "Not applicable" });
	}

	public static List<StandardDictionary> all() {
		return Collections.unmodifiableList(ALL);
	}

	public static StandardDictionary get(int id, int version) {
		for (StandardDictionary d : ALL) {
			if (d.id == id && d.version == version) {
				return d;
			}
		}
		return null;
	}

	/** 列の値の種類のうち、辞書と一致する数が多い辞書 (種類数の半分以上、2 つ以上一致するもの。最大 3 つ)。 */
	static List<StandardDictionary> candidates(List<byte[]> distinct, Charset charset) {
		final List<int[]> scored = new ArrayList<int[]>();
		for (int i = 0; i < ALL.size(); i++) {
			int matched = 0;
			for (byte[] value : distinct) {
				if (ALL.get(i).ordinalOf(value, charset) >= 0) {
					matched++;
				}
			}
			if (matched >= 2 && matched * 2 >= distinct.size()) {
				scored.add(new int[] { i, matched });
			}
		}
		Collections.sort(scored, new Comparator<int[]>() {
			public int compare(int[] a, int[] b) {
				return a[1] != b[1] ? b[1] - a[1] : a[0] - b[0];
			}
		});
		List<StandardDictionary> result = new ArrayList<StandardDictionary>();
		for (int k = 0; k < scored.size() && k < 3; k++) {
			result.add(ALL.get(scored.get(k)[0]));
		}
		return result;
	}

	/** 列のすべての値が一致する辞書と、各値の項目の番号。 */
	static final class Match {
		final StandardDictionary dict;
		final int[] ordinals;

		Match(StandardDictionary dict, int[] ordinals) {
			this.dict = dict;
			this.ordinals = ordinals;
		}
	}

	static List<Match> fullMatches(List<byte[]> values, Charset charset) {
		List<Match> result = new ArrayList<Match>();
		if (values.isEmpty()) {
			return result;
		}
		for (StandardDictionary dict : ALL) {
			int[] ordinals = new int[values.size()];
			boolean all = true;
			for (int i = 0; i < ordinals.length && all; i++) {
				ordinals[i] = dict.ordinalOf(values.get(i), charset);
				all = ordinals[i] >= 0;
			}
			if (all) {
				result.add(new Match(dict, ordinals));
			}
		}
		return result;
	}
}
