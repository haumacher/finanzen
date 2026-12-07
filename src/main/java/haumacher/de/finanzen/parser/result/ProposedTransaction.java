/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A transaction a parser script proposes.
 *
 * <p>
 * What a document says about a movement on one account (value date, counterparty, row key, ...)
 * belongs to the {@link ProposedPosting} of that account, not to the transaction.
 * </p>
 *
 * @param executedAt
 *        The day of the transaction.
 * @param kind
 *        The kind of transaction as name of a classifier of <code>finanzen:TransactionKind</code>
 *        (e.g. <code>Buy</code>), <code>null</code> if unknown.
 * @param description
 *        A title, <code>null</code> for none. It is stored when the transaction is created and
 *        never written again.
 * @param postings
 *        The postings, at least one.
 */
public record ProposedTransaction(LocalDate executedAt, String kind, String description,
		List<ProposedPosting> postings) {

	/**
	 * The sum of the {@link ProposedPosting#value() values} of the postings. A transaction that can
	 * be booked has the sum zero.
	 */
	public BigDecimal valueSum() {
		BigDecimal sum = BigDecimal.ZERO;
		for (ProposedPosting posting : postings) {
			sum = sum.add(posting.value());
		}
		return sum;
	}

	/**
	 * Whether the {@link #valueSum()} is exactly zero.
	 */
	public boolean balanced() {
		return valueSum().signum() == 0;
	}
}
