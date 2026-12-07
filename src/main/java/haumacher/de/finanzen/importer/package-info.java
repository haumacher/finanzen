/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
/**
 * The import pipeline: upload of a document, detection of its document type, parsing with the
 * parser script and the generic booking step that turns the result of a script into transactions
 * and snapshots or sends the document to the inbox with a reason.
 *
 * @see haumacher.de.finanzen.importer.DocumentImporter
 * @see haumacher.de.finanzen.importer.BookingStep
 */
package haumacher.de.finanzen.importer;
