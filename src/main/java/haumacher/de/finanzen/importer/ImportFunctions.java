/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

/**
 * The import pipeline as TL-Script functions for the commands of the views: every public static
 * method is the function <code>finImport</code> + its capitalized name.
 *
 * <p>
 * The functions change data in transactions of their own. They are called outside of a transaction
 * (an <code>&lt;execute-script&gt;</code> that is not nested in a
 * <code>&lt;with-transaction&gt;</code>).
 * </p>
 */
@ScriptPrefix(ImportFunctions.PREFIX)
public class ImportFunctions extends TLScriptFunctions {

	/**
	 * The common prefix of the names of the import functions.
	 */
	public static final String PREFIX = "finImport";

	/**
	 * The document that was created for the same content as the given file.
	 *
	 * @param file
	 *        An uploaded file.
	 * @return The document, nothing if the content was never uploaded.
	 */
	public static TLObject existing(@Mandatory BinaryData file) {
		return new DocumentImporter().findByContent(bytes(file));
	}

	/**
	 * Creates the document for an uploaded file and imports it at once. A file whose content was
	 * uploaded before creates nothing.
	 *
	 * @param file
	 *        An uploaded file.
	 * @return The document, new or existing.
	 */
	public static TLObject upload(@Mandatory BinaryData file) {
		return new DocumentImporter().upload(file.getName(), file.getContentType(), bytes(file));
	}

	/**
	 * Imports a document again: parses it and books the result in place of the result of the
	 * earlier import.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 * @return The document.
	 */
	public static TLObject run(@Mandatory TLObject document) {
		new DocumentImporter().importDocument(document);
		return document;
	}

	private static byte[] bytes(BinaryData file) {
		try (InputStream in = file.getStream()) {
			return in.readAllBytes();
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}
}
