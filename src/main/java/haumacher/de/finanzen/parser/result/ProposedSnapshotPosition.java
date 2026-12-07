/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.math.BigDecimal;

/**
 * The holding of one security in a {@link ProposedSnapshot}.
 *
 * @param isin
 *        The ISIN of the security.
 * @param wkn
 *        The WKN, <code>null</code> if the document gives none.
 * @param name
 *        The name of the security, <code>null</code> if the document gives none.
 * @param quantity
 *        The number of shares.
 * @param price
 *        The price of a share in EUR, <code>null</code> if the document gives none.
 * @param value
 *        The value of the holding in EUR, <code>null</code> if the document gives none.
 */
public record ProposedSnapshotPosition(String isin, String wkn, String name, BigDecimal quantity, BigDecimal price,
		BigDecimal value) {
	// Pure data.
}
