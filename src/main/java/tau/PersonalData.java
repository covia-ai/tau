package tau;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text shaped like personal data that should not go into a chat by accident:
 * a payment card number, an IBAN, a Singapore NRIC or FIN (S, T, F and G
 * series), a US social
 * security number, or a UK National Insurance number. A message holding one
 * is stopped before it is sent, as a key is ({@link KeyShapes}), and the owner
 * chooses what happens.
 *
 * <p>Conservative on purpose: a false stop costs one question, but frequent
 * ones would teach the owner to click through. Every shape with a checksum
 * must pass it (Luhn for cards, mod 97 and the country's length for IBANs,
 * the check letter for NRIC and FIN); the US number is taken only in its
 * written ddd-dd-dddd form outside the ranges never issued; the UK number
 * only with the prefixes and suffix letters it may have.</p>
 */
public final class PersonalData {

	private PersonalData() {
	}

	/** Personal data found: what it looks like, in words ("a card number"), and the text itself. */
	public record Found(String kind, String text) {
	}

	/** A card number: 13 to 19 digits, optionally in groups split by single spaces or hyphens. */
	private static final Pattern CARD = Pattern.compile("(?<![\\d-])(?:\\d[ -]?){12,18}\\d(?![\\d-])");
	/** An IBAN: country, check digits, then the account, optionally in groups of four. */
	private static final Pattern IBAN = Pattern.compile("\\b([A-Z]{2})(\\d{2})((?: ?[A-Z0-9]{1,4}){3,8})\\b");
	/** A Singapore NRIC or FIN. */
	private static final Pattern NRIC = Pattern.compile("\\b([STFG])(\\d{7})([A-Z])\\b");
	/** A US social security number, written ddd-dd-dddd. */
	private static final Pattern SSN = Pattern.compile("(?<![\\d-])(\\d{3})-(\\d{2})-(\\d{4})(?![\\d-])");
	/** A UK National Insurance number: two letters, six digits (spaced in pairs or not), A to D. */
	private static final Pattern NINO = Pattern.compile(
		"\\b([A-CEGHJ-PR-TW-Z][A-CEGHJ-NPR-TW-Z]) ?(\\d{2}) ?(\\d{2}) ?(\\d{2}) ?([A-D])\\b");

	/** IBAN lengths by country, for the countries that issue them. */
	private static final Map<String, Integer> IBAN_LENGTH = Map.ofEntries(
		Map.entry("AD", 24), Map.entry("AE", 23), Map.entry("AL", 28), Map.entry("AT", 20), Map.entry("AZ", 28),
		Map.entry("BA", 20), Map.entry("BE", 16), Map.entry("BG", 22), Map.entry("BH", 22), Map.entry("BR", 29),
		Map.entry("CH", 21), Map.entry("CR", 22), Map.entry("CY", 28), Map.entry("CZ", 24), Map.entry("DE", 22),
		Map.entry("DK", 18), Map.entry("DO", 28), Map.entry("EE", 20), Map.entry("EG", 29), Map.entry("ES", 24),
		Map.entry("FI", 18), Map.entry("FO", 18), Map.entry("FR", 27), Map.entry("GB", 22), Map.entry("GE", 22),
		Map.entry("GI", 23), Map.entry("GL", 18), Map.entry("GR", 27), Map.entry("GT", 28), Map.entry("HR", 21),
		Map.entry("HU", 28), Map.entry("IE", 22), Map.entry("IL", 23), Map.entry("IS", 26), Map.entry("IT", 27),
		Map.entry("JO", 30), Map.entry("KW", 30), Map.entry("KZ", 20), Map.entry("LB", 28), Map.entry("LI", 21),
		Map.entry("LT", 20), Map.entry("LU", 20), Map.entry("LV", 21), Map.entry("MC", 27), Map.entry("MD", 24),
		Map.entry("ME", 22), Map.entry("MK", 19), Map.entry("MR", 27), Map.entry("MT", 31), Map.entry("MU", 30),
		Map.entry("NL", 18), Map.entry("NO", 15), Map.entry("PK", 24), Map.entry("PL", 28), Map.entry("PS", 29),
		Map.entry("PT", 25), Map.entry("QA", 29), Map.entry("RO", 24), Map.entry("RS", 22), Map.entry("SA", 24),
		Map.entry("SE", 24), Map.entry("SI", 19), Map.entry("SK", 24), Map.entry("SM", 27), Map.entry("TN", 24),
		Map.entry("TR", 26), Map.entry("UA", 29), Map.entry("VG", 24), Map.entry("XK", 20));

	/** UK National Insurance prefixes never issued. */
	private static final List<String> NINO_NEVER = List.of("BG", "GB", "NK", "KN", "TN", "NT", "ZZ");

	/** The first personal data in {@code text}, or null when there is none. */
	public static Found find(String text) {
		if (text == null || text.isEmpty()) return null;
		Matcher m = CARD.matcher(text);
		while (m.find()) {
			String hit = shortest(m.group(), PersonalData::card);
			if (hit != null) return new Found("a card number", hit);
		}
		m = IBAN.matcher(text);
		while (m.find()) {
			String hit = shortest(m.group(), PersonalData::iban);
			if (hit != null) return new Found("a bank account number (IBAN)", hit);
		}
		m = NRIC.matcher(text);
		while (m.find()) {
			if (nric(m.group(1).charAt(0), m.group(2), m.group(3).charAt(0))) return new Found("an NRIC or FIN number", m.group());
		}
		m = SSN.matcher(text);
		while (m.find()) {
			if (ssn(m.group(1), m.group(2), m.group(3))) return new Found("a social security number", m.group());
		}
		m = NINO.matcher(text);
		while (m.find()) {
			if (!NINO_NEVER.contains(m.group(1))) return new Found("a National Insurance number", m.group());
		}
		return null;
	}

	/**
	 * {@code match}, or the longest of its prefixes cut at a space or hyphen,
	 * that passes {@code check}; null when none does. A card followed by its
	 * expiry, or an IBAN by its BIC, is taken in by the pattern, and only the
	 * number itself passes.
	 */
	private static String shortest(String match, java.util.function.Predicate<String> check) {
		String candidate = match;
		while (true) {
			if (check.test(candidate)) return candidate;
			int cut = Math.max(candidate.lastIndexOf(' '), candidate.lastIndexOf('-'));
			if (cut <= 0) return null;
			candidate = candidate.substring(0, cut);
		}
	}

	/** A card number: a known leading digit, not one digit repeated, and the Luhn check. */
	static boolean card(String text) {
		String digits = text.replaceAll("[ -]", "");
		if (digits.length() < 13 || digits.length() > 19) return false;
		// A single separator style, as a card is written: 4111 1111 1111 1111 or 4111-1111-...
		if (text.contains(" ") && text.contains("-")) return false;
		char first = digits.charAt(0);
		if (first < '2' || first > '6') return false;
		if (digits.chars().distinct().count() == 1) return false;
		int sum = 0;
		boolean twice = false;
		for (int i = digits.length() - 1; i >= 0; i--) {
			int d = digits.charAt(i) - '0';
			if (twice) {
				d *= 2;
				if (d > 9) d -= 9;
			}
			sum += d;
			twice = !twice;
		}
		return sum % 10 == 0;
	}

	/** An IBAN: the country's length and the mod 97 check. */
	static boolean iban(String text) {
		String s = text.replace(" ", "");
		Integer length = IBAN_LENGTH.get(s.substring(0, 2));
		if (length == null || s.length() != length) return false;
		String moved = s.substring(4) + s.substring(0, 4);
		StringBuilder n = new StringBuilder();
		for (char c : moved.toCharArray()) {
			if (Character.isDigit(c)) n.append(c);
			else n.append(c - 'A' + 10);
		}
		return new BigInteger(n.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
	}

	/** A Singapore NRIC or FIN: its check letter. */
	static boolean nric(char prefix, String digits, char check) {
		int[] weights = { 2, 7, 6, 5, 4, 3, 2 };
		int sum = 0;
		for (int i = 0; i < 7; i++) sum += (digits.charAt(i) - '0') * weights[i];
		if (prefix == 'T' || prefix == 'G') sum += 4;
		String letters = (prefix == 'S' || prefix == 'T') ? "JZIHGFEDCBA" : "XWUTRQPNMLK";
		return letters.charAt(sum % 11) == check;
	}

	/** A US social security number outside the ranges never issued. */
	static boolean ssn(String area, String group, String serial) {
		if (area.equals("000") || area.equals("666") || area.charAt(0) == '9') return false;
		if (group.equals("00") || serial.equals("0000")) return false;
		// The numbers used in advertising and examples.
		String n = area + group + serial;
		return !n.equals("078051120") && !n.equals("123456789");
	}
}
