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
 * @param executedAt
 *        The day of the transaction.
 * @param valueDate
 *        The value date, <code>null</code> if the document gives none.
 * @param kind
 *        The kind of transaction as name of a classifier of <code>finanzen:TransactionKind</code>
 *        (e.g. <code>Buy</code>), <code>null</code> if unknown.
 * @param description
 *        A description, <code>null</code> for none.
 * @param postings
 *        The postings, at least one.
 */
public record ProposedTransaction(LocalDate executedAt, LocalDate valueDate, String kind, String description,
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
