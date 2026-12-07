/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.math.BigDecimal;

/**
 * A posting a parser script proposes.
 *
 * <p>
 * Sign convention: a positive amount or value increases what the account holds (a debit: securities
 * or money received, an expense paid), a negative one decreases it (a credit: money paid, securities
 * delivered, a discount received).
 * </p>
 *
 * @param account
 *        The account by its bank-side identifiers.
 * @param amount
 *        The amount in the commodity of the account: EUR for a cash or category account, the number
 *        of shares for a depot position.
 * @param value
 *        The value in EUR. The values of the postings of a transaction sum up to zero.
 * @param memo
 *        A remark, <code>null</code> for none.
 */
public record ProposedPosting(AccountRef account, BigDecimal amount, BigDecimal value, String memo) {
	// Pure data.
}
