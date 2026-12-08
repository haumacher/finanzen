/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.receipt;

import java.util.List;

import com.top_logic.basic.io.binary.BinaryData;

/**
 * Reads a receipt no parser script fits. The reader extracts and never books: its answer is the JSON
 * text of {@link ReceiptFacts}, from which {@link Receipts} builds the proposal the user confirms.
 *
 * <p>
 * The application reads with {@link AiReceiptReader}; a test hands in a fake.
 * </p>
 */
public interface ReceiptReader {

	/**
	 * An account the receipt may belong to, as the reader is told.
	 *
	 * @param name
	 *        The name of the account.
	 * @param type
	 *        Its type, a classifier name of <code>finanzen:AccountType</code>.
	 * @param identifiers
	 *        Its identifiers of a kind the user defined, each with the name of its kind and its
	 *        value.
	 */
	record KnownAccount(String name, String type, List<Identifier> identifiers) {
		// Pure data.
	}

	/**
	 * An identifier of an account of a kind the user defined.
	 *
	 * @param kind
	 *        The name of the kind (e.g. <code>Kennzeichen</code>), <code>null</code> if it has none.
	 * @param value
	 *        The value.
	 */
	record Identifier(String kind, String value) {
		// Pure data.
	}

	/**
	 * What a reader answered.
	 *
	 * @param reader
	 *        Who read: the provenance stored in <code>Document.parserVersion</code>.
	 * @param answer
	 *        The JSON text of the facts, see {@link ReceiptFacts#parse(String)}.
	 */
	record Reading(String reader, String answer) {
		// Pure data.
	}

	/**
	 * Reads the receipt.
	 *
	 * @param file
	 *        The file of the document.
	 * @param accounts
	 *        The accounts the receipt may belong to.
	 * @return The answer.
	 * @throws ReceiptReadException
	 *         If the receipt was not read; the message is the reason.
	 */
	Reading read(BinaryData file, List<KnownAccount> accounts) throws ReceiptReadException;
}
