/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

/**
 * Reference to an account by the identifiers a bank document gives, never by an application object.
 *
 * <p>
 * Resolving a reference to an account of the application is the job of the booking step.
 * </p>
 */
public sealed interface AccountRef {

	/**
	 * A cash account identified by its IBAN.
	 *
	 * @param iban
	 *        The IBAN without white space.
	 */
	record Iban(String iban) implements AccountRef {
		// Pure data.
	}

	/**
	 * A securities depot as a whole, identified by its number.
	 *
	 * @param depot
	 *        The depot number.
	 */
	record Depot(String depot) implements AccountRef {
		// Pure data.
	}

	/**
	 * The position of one security in a depot.
	 *
	 * @param depot
	 *        The depot number.
	 * @param isin
	 *        The ISIN of the security.
	 * @param wkn
	 *        The WKN of the security, <code>null</code> if the document gives none.
	 * @param name
	 *        The name of the security, <code>null</code> if the document gives none.
	 */
	record DepotPosition(String depot, String isin, String wkn, String name) implements AccountRef {
		// Pure data.
	}

	/**
	 * A category of income or expense that is no account of the bank, e.g. <code>fee</code> or
	 * <code>tax</code>.
	 *
	 * @param category
	 *        The category.
	 * @param label
	 *        The label of the amount in the document (e.g. <code>Provision</code>),
	 *        <code>null</code> if there is none.
	 */
	record Category(String category, String label) implements AccountRef {
		// Pure data.
	}
}
