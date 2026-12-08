/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.receipt;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import haumacher.de.finanzen.importer.BookingTexts;

/**
 * The rules that decide what the facts of a receipt mean in the books: which open payment is the
 * payment of the receipt, and which account the identifiers it names belong to. Pure functions; the
 * assistant supplies facts only and takes no part here.
 *
 * <p>
 * <b>The payment of a receipt</b> ({@link #payment}) is looked for among the open one-sided
 * transactions. A transaction can be the payment, if
 * </p>
 * <ul>
 * <li>its open amount is the negated total of the receipt (up to {@link #TOLERANCE}): what left the
 * bank account is what the receipt asks for, and</li>
 * <li>one of its days is at most {@link #DAYS_BEFORE} days before and at most {@link #DAYS_AFTER}
 * days after the date of the receipt: a receipt is paid on the spot, within its term of payment, or
 * - rarely - a few days in advance.</li>
 * </ul>
 * <p>
 * Of these, the ones whose <b>texts name the receipt</b> come first: the purpose names the invoice
 * number, or counterparty and purpose name the issuer ({@link #namesIssuer}). If there are none,
 * all of them are looked at - amount and date alone then carry the proposal, which says so. Among
 * the transactions looked at, the one nearest in time to the date of the receipt is the payment. If
 * several are equally near, the receipt has <b>no</b> payment proposed: they are reported as
 * candidates and the user chooses.
 * </p>
 *
 * <p>
 * <b>The account of a receipt</b> ({@link #accounts}): an account one of whose user-defined
 * identifiers the receipt names. Identifiers are compared in the normal form of
 * {@link BookingTexts#normalize(String)}: case, spacing and punctuation do not count
 * (<code>S-XY 1234</code> is <code>SXY1234</code>).
 * </p>
 */
public final class ReceiptMatching {

	/** The number of days a payment may be older than its receipt. */
	public static final int DAYS_BEFORE = 7;

	/** The number of days a payment may be younger than its receipt. */
	public static final int DAYS_AFTER = 60;

	/** The difference in EUR up to which two amounts are the same. */
	public static final double TOLERANCE = 0.005;

	/** The length from which on a word of the name of an issuer counts. */
	private static final int MIN_WORD = 4;

	/** Words of company names that say nothing about who it is. */
	private static final Set<String> LEGAL_FORMS = Set.of("GMBH", "MBH", "GBR", "OHG", "UND", "FIRMA", "GESELLSCHAFT",
		"LIMITED", "GROUP", "HOLDING", "DEUTSCHLAND", "GERMANY", "EUROPE");

	private ReceiptMatching() {
		// Static functions only.
	}

	/**
	 * An open one-sided transaction that may be the payment of a receipt.
	 *
	 * @param days
	 *        The days the transaction states: its day and the booking and value dates of its
	 *        postings.
	 * @param openAmount
	 *        Its open amount: the sum of the values of its postings.
	 * @param counterparty
	 *        The counterparty its line states, <code>null</code> for none.
	 * @param purpose
	 *        The purpose its line states and its description, <code>null</code> for none.
	 */
	public record Payment(Collection<LocalDate> days, double openAmount, String counterparty, String purpose) {
		// Pure data.
	}

	/**
	 * What the open transactions say about the payment of a receipt.
	 *
	 * @param match
	 *        The index of the payment, <code>-1</code> if none is proposed.
	 * @param candidates
	 *        The indexes of the payments that fit equally well, if none is proposed for that reason;
	 *        otherwise empty.
	 * @param byText
	 *        Whether the texts of the payment name the receipt; <code>false</code> if amount and date
	 *        alone speak for it.
	 */
	public record Decision(int match, List<Integer> candidates, boolean byText) {

		/** Whether a payment is proposed. */
		public boolean matched() {
			return match >= 0;
		}

		/** Whether several payments fit equally well. */
		public boolean ambiguous() {
			return !candidates.isEmpty();
		}
	}

	/**
	 * Decides which of the open transactions is the payment of a receipt, see
	 * {@link ReceiptMatching}.
	 *
	 * @param date
	 *        The date of the receipt; without it nothing matches.
	 * @param total
	 *        The total of the receipt, negative for a credit note.
	 * @param issuer
	 *        Who issued the receipt, <code>null</code> if unknown.
	 * @param invoiceNumber
	 *        The number of the receipt, <code>null</code> if unknown.
	 * @param payments
	 *        The open transactions.
	 */
	public static Decision payment(LocalDate date, double total, String issuer, String invoiceNumber,
			List<Payment> payments) {
		if (date == null) {
			return new Decision(-1, List.of(), false);
		}
		List<Integer> possible = new ArrayList<>();
		List<Integer> named = new ArrayList<>();
		for (int n = 0; n < payments.size(); n++) {
			Payment payment = payments.get(n);
			if (Math.abs(payment.openAmount() + total) >= TOLERANCE || distance(date, payment) == Long.MAX_VALUE) {
				continue;
			}
			possible.add(Integer.valueOf(n));
			if (namesReceipt(payment, issuer, invoiceNumber)) {
				named.add(Integer.valueOf(n));
			}
		}
		boolean byText = !named.isEmpty();
		List<Integer> best = new ArrayList<>();
		long nearest = Long.MAX_VALUE;
		for (Integer index : byText ? named : possible) {
			long distance = distance(date, payments.get(index.intValue()));
			if (distance < nearest) {
				best.clear();
				nearest = distance;
			}
			if (distance == nearest) {
				best.add(index);
			}
		}
		if (best.size() == 1) {
			return new Decision(best.get(0).intValue(), List.of(), byText);
		}
		return new Decision(-1, List.copyOf(best), byText);
	}

	/**
	 * The number of days between the date of a receipt and the nearest day of a payment within the
	 * window.
	 *
	 * @return The distance, {@link Long#MAX_VALUE} if no day of the payment is within the window.
	 */
	static long distance(LocalDate date, Payment payment) {
		return distance(date, payment.days());
	}

	/**
	 * Whether a payment with the given days can be the payment of a receipt of the given date: one
	 * of its days is at most {@link #DAYS_BEFORE} days before and {@link #DAYS_AFTER} days after it.
	 */
	public static boolean inWindow(LocalDate date, Collection<LocalDate> days) {
		return date != null && distance(date, days) != Long.MAX_VALUE;
	}

	private static long distance(LocalDate date, Collection<LocalDate> days) {
		long result = Long.MAX_VALUE;
		for (LocalDate day : days) {
			long after = ChronoUnit.DAYS.between(date, day);
			if (after >= -DAYS_BEFORE && after <= DAYS_AFTER) {
				result = Math.min(result, Math.abs(after));
			}
		}
		return result;
	}

	private static boolean namesReceipt(Payment payment, String issuer, String invoiceNumber) {
		String number = BookingTexts.normalize(invoiceNumber);
		if (number.length() >= MIN_WORD && BookingTexts.normalize(payment.purpose()).contains(number)) {
			return true;
		}
		return namesIssuer(issuer, payment.counterparty(), payment.purpose());
	}

	/**
	 * Whether the texts of a statement line name the issuer of a receipt: the names agree
	 * ({@link BookingTexts#agree(String, String)}), or at least half of the words of the name of the
	 * issuer that say who it is (at least four letters or digits, no legal form) occur in
	 * counterparty and purpose of the line. A bank cuts and rewrites names, and a card payment
	 * prints the name of the shop with its town.
	 */
	public static boolean namesIssuer(String issuer, String counterparty, String purpose) {
		if (issuer == null || issuer.isBlank()) {
			return false;
		}
		if (BookingTexts.agree(issuer, counterparty)) {
			return true;
		}
		String line = BookingTexts.normalize(counterparty) + " " + BookingTexts.normalize(purpose);
		int words = 0;
		int found = 0;
		for (String raw : issuer.split("[^\\p{L}\\p{N}]+")) {
			String word = BookingTexts.normalize(raw);
			if (word.length() < MIN_WORD || LEGAL_FORMS.contains(word)) {
				continue;
			}
			words++;
			if (line.contains(word)) {
				found++;
			}
		}
		return found > 0 && 2 * found >= words;
	}

	/**
	 * The accounts a receipt names by identifier.
	 *
	 * @param named
	 *        The identifiers the receipt names.
	 * @param identifiers
	 *        The user-defined identifiers of each account.
	 * @return The indexes of the accounts one of whose identifiers is named, in their order.
	 */
	public static List<Integer> accounts(Collection<String> named, List<? extends Collection<String>> identifiers) {
		List<String> wanted = new ArrayList<>();
		for (String identifier : named) {
			String normal = BookingTexts.normalize(identifier);
			if (!normal.isEmpty()) {
				wanted.add(normal);
			}
		}
		List<Integer> result = new ArrayList<>();
		for (int n = 0; n < identifiers.size(); n++) {
			for (String identifier : identifiers.get(n)) {
				if (wanted.contains(BookingTexts.normalize(identifier))) {
					result.add(Integer.valueOf(n));
					break;
				}
			}
		}
		return result;
	}
}
