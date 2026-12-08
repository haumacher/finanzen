/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.receipt;

/**
 * The assistant did not read a receipt; the message is the reason shown at the document: no
 * provider is available, the provider or the model refused, or the answer is unusable.
 */
public class ReceiptReadException extends Exception {

	/**
	 * Creates a {@link ReceiptReadException}.
	 *
	 * @param reason
	 *        The reason, as the user reads it at the document. It must not quote the receipt.
	 */
	public ReceiptReadException(String reason) {
		super(reason);
	}
}
