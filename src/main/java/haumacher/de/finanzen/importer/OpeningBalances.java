/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import haumacher.de.finanzen.ledger.BalanceStatusRule;

/**
 * What it takes to make the books agree with a snapshot: the arithmetic of the command "Take over
 * as opening balance". Pure; the writing is a phase of the {@link BookingStep}
 * ({@link BookingStep#takeOpeningBalances()}).
 *
 * <p>
 * An opening balance is the difference between what a statement states at a day and what is booked
 * up to and including that day. It is booked as a transaction of the kind <code>Opening</code> dated
 * on the day of the snapshot, against the equity account with the category key {@value #CATEGORY}.
 * </p>
 *
 * <ul>
 * <li><b>Position of a depot</b>: the opening posting has the missing shares as amount and their
 * part of the value the snapshot states for the position as value (missing shares x value /
 * quantity): the market value of that day is the cost basis the gains are counted from. If the
 * snapshot states what the position cost (<code>costValue</code>, e.g. of a depot valuation), that
 * cost is taken instead of the market value, in the same proportion. The value
 * booked on the position does not enter: it is the cost of earlier buys, changes with every sale
 * and may have been corrected by the user. A snapshot position stating no value is valued with its
 * price; with neither, nothing can be opened.</li>
 * <li><b>Quantities that agree are left alone</b>, whatever the values are: the value in the books
 * is a cost, the one of the snapshot a market value. That is what makes the command repeatable and
 * what lets the user correct the cost of an opening balance.</li>
 * <li><b>More booked than the snapshot states</b>: nothing is booked. A negative opening would be a
 * sale in the gains (FIFO over the lots, with a gain nobody realized) and would hide what really
 * lacks, a sale or a transfer out. The position is reported and stays a difference of the
 * reconciliation.</li>
 * <li><b>Balance of a bank account</b>: the stated balance minus the sum of the values booked, of
 * either sign. A statement stating the balance after each line implies one before its first line;
 * that is taken over first, dated on the day before that line.</li>
 * </ul>
 */
public final class OpeningBalances {

	/** The category key of the equity account the opening balances are booked against. */
	public static final String CATEGORY = "opening";

	/** The number of decimals of a quantity of shares that is booked. */
	private static final int QUANTITY_SCALE = 6;

	private OpeningBalances() {
		// Static functions only.
	}

	/**
	 * What the command did.
	 *
	 * @param accounts
	 *        The number of accounts created: positions of the depot and the equity account.
	 * @param transactions
	 *        The number of transactions booked.
	 * @param reasons
	 *        Why something was not taken over, in English; empty if nothing was refused.
	 */
	public record Outcome(int accounts, int transactions, List<String> reasons) {

		/** The outcome of a run that booked nothing for the given reason. */
		public static Outcome refused(String reason) {
			return new Outcome(0, 0, List.of(reason));
		}

		/** The outcome as a line of text. */
		public String describe() {
			StringBuilder result = new StringBuilder("Opening balances: ");
			if (transactions == 0 && accounts == 0) {
				result.append(reasons.isEmpty() ? "nothing to take over, the books agree with the snapshots of the document."
					: "nothing was taken over.");
			} else {
				result.append(transactions).append(" transaction(s) booked, ").append(accounts)
					.append(" account(s) created.");
			}
			for (String reason : reasons) {
				result.append("\nNot taken over: ").append(reason);
			}
			return result.toString();
		}
	}

	/**
	 * The opening posting of a position.
	 *
	 * @param amount
	 *        The shares to book, <code>null</code> if nothing is booked.
	 * @param value
	 *        Their value in EUR: their part of the cost or the value the snapshot states for the position.
	 * @param refusal
	 *        Why nothing is booked although the quantities differ, <code>null</code> otherwise.
	 */
	public record Opening(BigDecimal amount, BigDecimal value, String refusal) {

		/** Whether there is something to book. */
		public boolean books() {
			return amount != null;
		}
	}

	private static final Opening NOTHING = new Opening(null, null, null);

	/**
	 * The opening posting that makes a position agree with a snapshot.
	 *
	 * @param snapshotQuantity
	 *        The shares the snapshot states.
	 * @param snapshotValue
	 *        The cost of the position in EUR if the snapshot states it, else its value, <code>null</code>
	 *        if it states neither.
	 * @param snapshotPrice
	 *        The price per share the snapshot states, <code>null</code> if it states none.
	 * @param bookedQuantity
	 *        The shares booked up to and including the day of the snapshot.
	 * @param bookedValue
	 *        The value booked up to and including that day.
	 */
	public static Opening position(BigDecimal snapshotQuantity, BigDecimal snapshotValue, BigDecimal snapshotPrice,
			double bookedQuantity, double bookedValue) {
		double difference = snapshotQuantity.doubleValue() - bookedQuantity;
		if (Math.abs(difference) <= BookingStep.QUANTITY_TOLERANCE) {
			return NOTHING;
		}
		if (difference < 0) {
			return new Opening(null, null,
				"more is booked than the snapshot states; a sale or a transfer out is missing in the books");
		}
		BigDecimal total = snapshotValue != null ? snapshotValue
			: snapshotPrice != null ? snapshotQuantity.multiply(snapshotPrice) : null;
		if (total == null) {
			return new Opening(null, null, "the snapshot states neither a value nor a price for the position");
		}
		BigDecimal amount =
			snapshotQuantity.subtract(BigDecimal.valueOf(bookedQuantity)).setScale(QUANTITY_SCALE, RoundingMode.HALF_UP)
				.stripTrailingZeros();
		// The missing shares at the unit value of the snapshot. The booked value is no measure: it is
		// the cost of earlier buys, changes with every sale and may have been corrected by the user.
		BigDecimal value = snapshotQuantity.signum() == 0 ? cents(BigDecimal.ZERO)
			: cents(total.multiply(amount).divide(snapshotQuantity, 10, RoundingMode.HALF_UP));
		return new Opening(amount, value, null);
	}

	/**
	 * The value of the opening posting that makes a bank account agree with a stated balance.
	 *
	 * @param stated
	 *        The balance the bank states.
	 * @param booked
	 *        The sum of the values booked up to and including the day of the balance.
	 * @return The value, <code>null</code> if the books agree.
	 */
	public static BigDecimal cash(BigDecimal stated, double booked) {
		if (Math.abs(stated.doubleValue() - booked) < BalanceStatusRule.TOLERANCE) {
			return null;
		}
		return cents(stated.subtract(BigDecimal.valueOf(booked)));
	}

	private static BigDecimal cents(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}
}
