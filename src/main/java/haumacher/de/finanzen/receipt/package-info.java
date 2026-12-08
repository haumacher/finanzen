/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
/**
 * Receipts no parser script fits: the assistant reads, the user confirms.
 *
 * <p>
 * {@link haumacher.de.finanzen.receipt.ReceiptReader} reads a file and answers with the
 * {@link haumacher.de.finanzen.receipt.ReceiptFacts}; the application reads with the language model
 * ({@link haumacher.de.finanzen.receipt.AiReceiptReader}), a test with a fake.
 * {@link haumacher.de.finanzen.receipt.ReceiptMatching} holds the pure rules deciding which open
 * payment and which account the facts mean. {@link haumacher.de.finanzen.receipt.Receipts} stores
 * the proposal at the document and, after the user accepted it, books it with the generic booking
 * step. Nothing here books without that confirmation, and a bank document a parser script fits
 * never gets here.
 * </p>
 */
package haumacher.de.finanzen.receipt;
