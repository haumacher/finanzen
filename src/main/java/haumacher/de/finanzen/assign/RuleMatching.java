/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.assign;

import haumacher.de.finanzen.importer.BookingTexts;
import haumacher.de.finanzen.ledger.BalanceStatusRule;

/**
 * Whether a booking rule matches a statement line. Pure: nothing here reads the model.
 *
 * <p>
 * A rule matches a line, if every condition it states holds:
 * </p>
 * <ul>
 * <li><b>Texts</b> (counterparty, purpose, booking text "contains"): the normal form of the
 * condition ({@link BookingTexts#normalize(String)}: upper case, umlauts transliterated, only
 * letters and digits) occurs in the normal form of the text of the line. A condition without a
 * letter or digit is no condition.</li>
 * <li><b>Direction</b>: <code>Incoming</code> asks for a positive amount (money arrives on the
 * account of the line), <code>Outgoing</code> for a negative one; <code>Any</code> or nothing for
 * neither.</li>
 * <li><b>Amount range</b>: the amount of the line without sign is within the bounds, each of them
 * optional and inclusive.</li>
 * <li><b>Account of the line</b>: the line is on exactly that account. It is compared by the caller
 * and passed as {@link Conditions#accountMatches()}.</li>
 * </ul>
 * <p>
 * A rule that states no condition at all matches nothing: a rule for every line would categorize
 * the whole inbox.
 * </p>
 */
public final class RuleMatching {

	/** Name of the direction asking for a positive amount. */
	public static final String INCOMING = "Incoming";

	/** Name of the direction asking for a negative amount. */
	public static final String OUTGOING = "Outgoing";

	private RuleMatching() {
		// Static functions only.
	}

	/**
	 * What a statement line says, as far as rules look at it.
	 *
	 * @param counterparty
	 *        The name of the other side, <code>null</code> for none.
	 * @param purpose
	 *        The purpose, <code>null</code> for none.
	 * @param bookingText
	 *        The booking text of the bank, <code>null</code> for none.
	 * @param amount
	 *        The open amount of the line in EUR with its sign.
	 */
	public record Line(String counterparty, String purpose, String bookingText, double amount) {
		// Pure data.
	}

	/**
	 * The conditions of a rule.
	 *
	 * @param restrictsAccount
	 *        Whether the rule names the account of the line.
	 * @param accountMatches
	 *        Whether the line is on that account; without meaning if the rule names none.
	 * @param counterpartyContains
	 *        Text the counterparty must contain, <code>null</code> for no condition.
	 * @param purposeContains
	 *        Text the purpose must contain, <code>null</code> for no condition.
	 * @param bookingTextContains
	 *        Text the booking text must contain, <code>null</code> for no condition.
	 * @param direction
	 *        {@link RuleMatching#INCOMING}, {@link RuleMatching#OUTGOING}, anything else for both.
	 * @param amountFrom
	 *        The smallest amount without sign, <code>null</code> for no bound.
	 * @param amountTo
	 *        The largest amount without sign, <code>null</code> for no bound.
	 */
	public record Conditions(boolean restrictsAccount, boolean accountMatches, String counterpartyContains,
			String purposeContains, String bookingTextContains, String direction, Double amountFrom,
			Double amountTo) {

		/** Whether the rule states at least one condition. */
		public boolean any() {
			return restrictsAccount || !BookingTexts.normalize(counterpartyContains).isEmpty()
				|| !BookingTexts.normalize(purposeContains).isEmpty()
				|| !BookingTexts.normalize(bookingTextContains).isEmpty() || INCOMING.equals(direction)
				|| OUTGOING.equals(direction) || amountFrom != null || amountTo != null;
		}
	}

	/**
	 * Whether the rule with the given conditions matches the line, see {@link RuleMatching}.
	 */
	public static boolean matches(Conditions rule, Line line) {
		if (!rule.any()) {
			return false;
		}
		if (rule.restrictsAccount() && !rule.accountMatches()) {
			return false;
		}
		if (INCOMING.equals(rule.direction()) && !(line.amount() > 0)) {
			return false;
		}
		if (OUTGOING.equals(rule.direction()) && !(line.amount() < 0)) {
			return false;
		}
		double absolute = Math.abs(line.amount());
		if (rule.amountFrom() != null && absolute < rule.amountFrom().doubleValue() - BalanceStatusRule.TOLERANCE) {
			return false;
		}
		if (rule.amountTo() != null && absolute > rule.amountTo().doubleValue() + BalanceStatusRule.TOLERANCE) {
			return false;
		}
		return contains(line.counterparty(), rule.counterpartyContains())
			&& contains(line.purpose(), rule.purposeContains())
			&& contains(line.bookingText(), rule.bookingTextContains());
	}

	/**
	 * Whether the text contains the condition, both in normal form; a condition without letter or
	 * digit holds for every text.
	 */
	public static boolean contains(String text, String condition) {
		String wanted = BookingTexts.normalize(condition);
		return wanted.isEmpty() || BookingTexts.normalize(text).contains(wanted);
	}
}
