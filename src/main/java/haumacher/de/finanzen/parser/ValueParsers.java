/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Blocks converting the texts of German bank documents to values.
 */
public final class ValueParsers {

	private static final String NUMBER = "[+\\-]?\\s*(?:\\d{1,3}(?:\\.\\d{3})+|\\d+)(?:,\\d+)?";

	private static final Pattern DECIMAL = Pattern.compile("^" + NUMBER + "$");

	private static final Pattern MONEY = Pattern.compile("^([A-Z]{3})\\s+(" + NUMBER + ")$");

	private static final Pattern QUANTITY = Pattern.compile("^(\\S+)\\s+(" + NUMBER + ")$");

	private static final Pattern DATE = Pattern.compile("(\\d{2})\\.(\\d{2})\\.(\\d{4})");

	private static final Pattern TIME = Pattern.compile("(\\d{2}):(\\d{2})(?::(\\d{2}))?");

	private static final Pattern ISIN_WKN = Pattern.compile("^([A-Z]{2}[A-Z0-9]{9}\\d)\\s*\\(([A-Z0-9]{6})\\)$");

	private static final Pattern IBAN = Pattern.compile("^[A-Z]{2}\\d{2}[A-Z0-9]{11,30}$");

	/**
	 * An amount with its ISO currency code.
	 */
	public record Money(BigDecimal amount, String currency) {
		// Pure data.
	}

	/**
	 * An amount with its unit, e.g. a number of shares.
	 */
	public record Quantity(BigDecimal amount, String unit) {
		// Pure data.
	}

	/**
	 * An ISIN with the WKN given with it.
	 */
	public record IsinWkn(String isin, String wkn) {
		// Pure data.
	}

	private ValueParsers() {
		// Static functions only.
	}

	/**
	 * Parses a German decimal number: <code>1.267,10</code>, <code>87,67325</code>,
	 * <code>- 7,87</code>.
	 *
	 * @throws ParseBlockException
	 *         If the text is no such number.
	 */
	public static BigDecimal decimal(String text) {
		String value = required(text, "Decimal number");
		if (!DECIMAL.matcher(value).matches()) {
			throw new ParseBlockException("Decimal number expected: '" + text + "'");
		}
		return new BigDecimal(value.replaceAll("\\s", "").replace(".", "").replace(",", "."));
	}

	/**
	 * Parses an amount of money written as currency code followed by a German decimal number:
	 * <code>EUR 1.267,10</code>, <code>EUR - 7,87</code>.
	 *
	 * @throws ParseBlockException
	 *         If the text has another form.
	 */
	public static Money money(String text) {
		Matcher matcher = MONEY.matcher(required(text, "Money"));
		if (!matcher.matches()) {
			throw new ParseBlockException("Money (currency and amount) expected: '" + text + "'");
		}
		return new Money(decimal(matcher.group(2)), matcher.group(1));
	}

	/**
	 * Parses a quantity written as unit followed by a German decimal number:
	 * <code>Stück 1,80072</code>.
	 *
	 * @throws ParseBlockException
	 *         If the text has another form.
	 */
	public static Quantity quantity(String text) {
		Matcher matcher = QUANTITY.matcher(required(text, "Quantity"));
		if (!matcher.matches()) {
			throw new ParseBlockException("Quantity (unit and amount) expected: '" + text + "'");
		}
		return new Quantity(decimal(matcher.group(2)), matcher.group(1));
	}

	/**
	 * Parses the first German date (<code>dd.MM.yyyy</code>) in the given text.
	 *
	 * @throws ParseBlockException
	 *         If the text contains no valid date.
	 */
	public static LocalDate date(String text) {
		Matcher matcher = DATE.matcher(required(text, "Date"));
		if (!matcher.find()) {
			throw new ParseBlockException("Date (dd.MM.yyyy) expected: '" + text + "'");
		}
		try {
			return LocalDate.of(Integer.parseInt(matcher.group(3)), Integer.parseInt(matcher.group(2)),
				Integer.parseInt(matcher.group(1)));
		} catch (DateTimeException ex) {
			throw new ParseBlockException("Invalid date: '" + text + "'", ex);
		}
	}

	/**
	 * Parses the first German date in the given text together with the first time of day
	 * (<code>HH:mm</code> or <code>HH:mm:ss</code>) following it:
	 * <code>15.04.2026 um 09:04:11 Uhr</code>.
	 *
	 * @return The date and time, <code>null</code> if no time of day follows the date.
	 * @throws ParseBlockException
	 *         If the text contains no valid date, or an invalid time.
	 */
	public static LocalDateTime findDateTime(String text) {
		LocalDate date = date(text);
		Matcher dateMatcher = DATE.matcher(text);
		dateMatcher.find();
		Matcher matcher = TIME.matcher(text);
		if (!matcher.find(dateMatcher.end())) {
			return null;
		}
		try {
			String seconds = matcher.group(3);
			return date.atTime(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)),
				seconds == null ? 0 : Integer.parseInt(seconds));
		} catch (DateTimeException ex) {
			throw new ParseBlockException("Invalid time: '" + text + "'", ex);
		}
	}

	/**
	 * Splits the text <code>ISIN (WKN)</code>.
	 *
	 * @throws ParseBlockException
	 *         If the text is not a syntactically valid ISIN (two letters, nine letters or digits, a
	 *         check digit) followed by a WKN (six letters or digits) in parentheses.
	 */
	public static IsinWkn isinWkn(String text) {
		Matcher matcher = ISIN_WKN.matcher(required(text, "ISIN (WKN)"));
		if (!matcher.matches()) {
			throw new ParseBlockException("ISIN (WKN) expected: '" + text + "'");
		}
		return new IsinWkn(matcher.group(1), matcher.group(2));
	}

	/**
	 * Normalizes an IBAN: removes the white space of the printed groups.
	 *
	 * @throws ParseBlockException
	 *         If the text has not the form of an IBAN (country code, two check digits, 11 to 30
	 *         letters or digits). The check digits are not verified.
	 */
	public static String iban(String text) {
		String value = required(text, "IBAN").replaceAll("\\s", "");
		if (!IBAN.matcher(value).matches()) {
			throw new ParseBlockException("IBAN expected: '" + text + "'");
		}
		return value;
	}

	private static String required(String text, String what) {
		if (text == null) {
			throw new ParseBlockException(what + " expected, but there is no text");
		}
		return text.strip();
	}
}
