/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;

/**
 * What a table shows of a transaction in one row, computed from its postings: since the lines of a
 * statement belong to the postings, a transaction itself has no amount, account or counterparty.
 *
 * <ul>
 * <li><b>Open amount</b>: the sum of the values of the postings in EUR. For a one-sided transaction
 * (a statement line whose other side is not categorized yet) that is the amount of the line with its
 * sign; for a balanced transaction it is 0 and nothing is shown.</li>
 * <li><b>Turnover</b>: how much the transaction moves: the sum of the positive values or the sum of
 * the negative ones without sign, whichever is larger. For a balanced transaction both are the
 * same; for a one-sided line it is the amount of the line without sign.</li>
 * <li><b>Accounts</b>: the accounts of the postings in their order, each once.</li>
 * <li><b>Counterparty</b> and <b>purpose</b>: those of the first posting that states one.</li>
 * </ul>
 */
public final class Transactions {

	private Transactions() {
		// Static functions only.
	}

	/**
	 * The transactions whose balance status is not <code>Balanced</code>: found through the
	 * reference to the status (the knowledge base has an index for the objects pointing to an
	 * object), without reading the other transactions.
	 *
	 * <p>
	 * The status is brought up to date in every commit ({@link BalanceStatusRule}); within a
	 * transaction that changed postings it can still be the old one.
	 * </p>
	 */
	public static List<TLObject> unbalanced() {
		List<TLObject> result = new ArrayList<>();
		for (String status : new String[] { "Unbalanced", "Inconsistent" }) {
			for (TLObject transaction : Fin.referers(Fin.classifier("BalanceStatus", status), "Transaction",
				"balanceStatus")) {
				if (transaction.tValid()) {
					result.add(transaction);
				}
			}
		}
		return result;
	}

	/**
	 * The documents that need attention: those whose parse status is <code>Pending</code>,
	 * <code>Failed</code>, <code>Inconsistent</code> or <code>Proposed</code> (a receipt the assistant
	 * read, waiting for the decision of the user), found through the reference to the status.
	 */
	public static List<TLObject> documentsToCheck() {
		List<TLObject> result = new ArrayList<>();
		for (String status : new String[] { "Pending", "Failed", "Inconsistent", "Proposed" }) {
			for (TLObject document : Fin.referers(Fin.classifier("ParseStatus", status), "Document", "parseStatus")) {
				if (document.tValid()) {
					result.add(document);
				}
			}
		}
		return result;
	}

	/**
	 * The sum of the values of the postings, rounded to cents.
	 *
	 * @return The sum, <code>null</code> if it is zero (also for a transaction without postings).
	 */
	public static Double openAmount(TLObject transaction) {
		BigDecimal sum = BigDecimal.ZERO;
		for (TLObject posting : Fin.list(transaction, "postings")) {
			sum = sum.add(value(posting));
		}
		BigDecimal rounded = sum.setScale(2, RoundingMode.HALF_UP);
		return rounded.signum() == 0 ? null : Double.valueOf(rounded.doubleValue());
	}

	/**
	 * The turnover of the transaction, rounded to cents, see {@link Transactions}.
	 *
	 * @return The turnover, <code>null</code> for a transaction without postings.
	 */
	public static Double turnover(TLObject transaction) {
		BigDecimal positive = BigDecimal.ZERO;
		BigDecimal negative = BigDecimal.ZERO;
		boolean any = false;
		for (TLObject posting : Fin.list(transaction, "postings")) {
			BigDecimal value = value(posting);
			any = true;
			if (value.signum() > 0) {
				positive = positive.add(value);
			} else {
				negative = negative.subtract(value);
			}
		}
		return any ? Double.valueOf(positive.max(negative).setScale(2, RoundingMode.HALF_UP).doubleValue()) : null;
	}

	private static BigDecimal value(TLObject posting) {
		Object value = posting.tValueByName("value");
		return value instanceof Number number ? BigDecimal.valueOf(number.doubleValue()) : BigDecimal.ZERO;
	}

	/**
	 * The accounts of the postings in their order, each once.
	 */
	public static List<TLObject> accounts(TLObject transaction) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject posting : Fin.list(transaction, "postings")) {
			TLObject account = (TLObject) posting.tValueByName("account");
			if (account != null && !result.contains(account)) {
				result.add(account);
			}
		}
		return result;
	}

	/**
	 * The counterparty of the first posting that states one.
	 *
	 * @return The name, <code>null</code> if no posting states one.
	 */
	public static String counterparty(TLObject transaction) {
		return first(transaction, "counterparty");
	}

	/**
	 * The purpose of the first posting that states one, as one line (each run of white space as one
	 * space).
	 *
	 * @return The purpose, <code>null</code> if no posting states one.
	 */
	public static String purpose(TLObject transaction) {
		String purpose = first(transaction, "purpose");
		return purpose == null ? null : purpose.replaceAll("\\s+", " ");
	}

	private static String first(TLObject transaction, String attribute) {
		for (TLObject posting : Fin.list(transaction, "postings")) {
			String text = Fin.text(posting, attribute);
			if (text != null) {
				return text;
			}
		}
		return null;
	}
}
