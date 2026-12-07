/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A reference balance of an account a parser script read from a document.
 *
 * @param account
 *        The account by its bank-side identifiers.
 * @param snapshotDate
 *        The day the balance is valid for.
 * @param totalValue
 *        The balance in EUR, <code>null</code> if the document gives none.
 * @param positions
 *        The holdings of a depot, empty for a cash account.
 */
public record ProposedSnapshot(AccountRef account, LocalDate snapshotDate, BigDecimal totalValue,
		List<ProposedSnapshotPosition> positions) {
	// Pure data.
}
