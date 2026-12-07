/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import com.top_logic.basic.Logger;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.io.binary.BinaryDataFactory;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.parser.DocumentParseException;
import haumacher.de.finanzen.parser.DocumentParseException.Reason;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.ParserScripts;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * The import pipeline: upload &rarr; <code>finanzen:Document</code> &rarr; parse with the script of
 * the document type &rarr; {@link BookingStep} &rarr; transactions and snapshots, or the inbox with a
 * reason in <code>Document#parseError</code>.
 *
 * <p>
 * The pipeline is deterministic and local: no language model and no online service take part.
 * Nothing is booked silently and nothing is declined silently: every import ends with a
 * <code>parseStatus</code> and, unless it is <code>Parsed</code>, with the reason.
 * </p>
 *
 * <p>
 * <b>Document type detection</b>: a document without <code>documentType</code> is parsed with every
 * parser script of the application in alphabetical order of the document types. A script
 * <em>fits</em> if it produces a result, whatever its checks say (a document failing a check still
 * has the layout of its type). Exactly one script must fit: with none, the document is
 * <code>Failed</code> with the reason each script gave; with several, it is <code>Failed</code> as
 * ambiguous and the user sets the type in the form of the document. A document with a
 * <code>documentType</code> (detected earlier or set by hand) is parsed with that script only; to
 * detect again, empty the field.
 * </p>
 *
 * <p>
 * Each method opens its own transactions and must not be called inside another one: the booking of
 * a document is one transaction.
 * </p>
 */
public class DocumentImporter {

	private final DocumentParser _parser;

	private final Supplier<List<String>> _documentTypes;

	private final Function<ProposedTransaction, String> _rowKey;

	/**
	 * Creates the importer of the application: the parser scripts shipped with it.
	 */
	public DocumentImporter() {
		this(DocumentParser.getInstance(), ParserScripts::documentTypes, DocumentImporter::rowKey);
	}

	/**
	 * Creates a {@link DocumentImporter}.
	 *
	 * @param parser
	 *        The parser to use.
	 * @param documentTypes
	 *        The document types the parser has scripts for, for the detection of the type.
	 * @param rowKey
	 *        The row key of a proposed transaction, see
	 *        {@link BookingStep#BookingStep(TLObject, ParseResult, Function)}.
	 */
	public DocumentImporter(DocumentParser parser, Supplier<List<String>> documentTypes,
			Function<ProposedTransaction, String> rowKey) {
		_parser = parser;
		_documentTypes = documentTypes;
		_rowKey = rowKey;
	}

	/**
	 * The row key of a proposed transaction.
	 *
	 * <p>
	 * Extension point: the result structure has no row key yet. As soon as
	 * {@link ProposedTransaction} has the component <code>sourceLineHash</code> (the hash of a row of
	 * an account statement), return <code>transaction.sourceLineHash()</code> here; the booking step
	 * then stores it in <code>Transaction#sourceLineHash</code> and skips a row that is already
	 * booked on the same account, also from another document.
	 * </p>
	 */
	private static String rowKey(ProposedTransaction transaction) {
		return null;
	}

	/**
	 * The content hash of a document: the SHA-256 of its bytes in lower-case hexadecimal digits.
	 */
	public static String contentHash(byte[] content) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/**
	 * The document with the given content.
	 *
	 * @return The document, <code>null</code> if no document has this content.
	 */
	public TLObject findByContent(byte[] content) {
		String hash = contentHash(content);
		for (TLObject document : Fin.all("Document")) {
			if (hash.equals(document.tValueByName("contentHash"))) {
				return document;
			}
		}
		return null;
	}

	/**
	 * Takes an uploaded file: creates the document and imports it at once. The same content is never
	 * taken twice: if a document with this content exists, nothing happens and that document is
	 * returned.
	 *
	 * @param fileName
	 *        The name of the file.
	 * @param mimeType
	 *        The content type the upload reported, <code>null</code> if unknown.
	 * @param content
	 *        The bytes of the file.
	 * @return The document, new or existing.
	 */
	public TLObject upload(String fileName, String mimeType, byte[] content) {
		TLObject existing = findByContent(content);
		if (existing != null) {
			return existing;
		}
		TLObject document;
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document = Fin.create("Document");
			document.tUpdateByName("fileName", fileName);
			document.tUpdateByName("originalFile", BinaryDataFactory.createBinaryData(content,
				mimeType == null ? BinaryData.CONTENT_TYPE_OCTET_STREAM : mimeType, fileName));
			document.tUpdateByName("mimeType", mimeType);
			document.tUpdateByName("uploadedAt", new Date());
			document.tUpdateByName("contentHash", contentHash(content));
			document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Pending"));
			tx.commit();
		}
		importDocument(document);
		return document;
	}

	/**
	 * Imports the document: parses it and books the result, replacing the result of an earlier
	 * import of the document. Afterwards the <code>parseStatus</code> of the document tells the
	 * outcome and <code>parseError</code> the reason.
	 */
	public void importDocument(TLObject document) {
		ParseResult result;
		try {
			byte[] content = content(document);
			String documentType = Fin.text(document, "documentType");
			result = documentType == null ? detect(document, content) : parse(documentType, document, content);
		} catch (ImportStop stop) {
			fail(document, stop.getMessage());
			return;
		}
		book(document, result);
	}

	/**
	 * The booking step for a result that is already parsed, in one transaction: see
	 * {@link BookingStep}.
	 */
	public void book(TLObject document, ParseResult result) {
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			new BookingStep(document, result, _rowKey).run();
			tx.commit();
		} catch (RuntimeException ex) {
			// The transaction is rolled back: nothing of the document is booked. The failure
			// must not get lost, so it is recorded like every other reason.
			Logger.error("Booking the document '" + document.tValueByName("fileName") + "' failed.", ex,
				DocumentImporter.class);
			fail(document, "Internal error while booking, nothing was booked: " + message(ex));
		}
	}

	private ParseResult parse(String documentType, TLObject document, byte[] content) throws ImportStop {
		try {
			return callParser(documentType, document, content);
		} catch (DocumentParseException ex) {
			throw new ImportStop(ex.getReason() + ": " + ex.getMessage());
		}
	}

	/**
	 * Parses the content of a document with the script of the given document type.
	 *
	 * <p>
	 * Extension point: the only call of the parse API. As soon as it has
	 * <code>parse(documentType, content, fileName)</code> for documents that are no PDF (CSV), pass
	 * <code>Fin.text(document, "fileName")</code> as third argument here.
	 * </p>
	 *
	 * <p>
	 * Only the message of a {@link DocumentParseException} is ever stored or shown: its cause chain
	 * may carry content of the document.
	 * </p>
	 *
	 * @param document
	 *        The document the content belongs to.
	 */
	private ParseResult callParser(String documentType, TLObject document, byte[] content)
			throws DocumentParseException {
		return _parser.parse(documentType, content);
	}

	private ParseResult detect(TLObject document, byte[] content) throws ImportStop {
		List<String> types = _documentTypes.get();
		List<String> fitting = new ArrayList<>();
		List<String> refusals = new ArrayList<>();
		ParseResult result = null;
		DocumentParseException malformed = null;
		for (String type : types) {
			try {
				result = callParser(type, document, content);
				fitting.add(type);
			} catch (DocumentParseException ex) {
				if (ex.getReason() == Reason.MALFORMED_RESULT) {
					// The script accepted the layout, but is broken itself.
					fitting.add(type);
					malformed = ex;
				} else {
					refusals.add(type + ": " + ex.getReason() + ": " + ex.getMessage());
				}
			}
		}
		if (fitting.isEmpty()) {
			throw new ImportStop("No parser fits the document. Set the document type by hand if a parser exists for it."
				+ (refusals.isEmpty() ? "\nThe application has no parser scripts."
					: "\n" + String.join("\n", refusals)));
		}
		if (fitting.size() > 1) {
			throw new ImportStop("Ambiguous document type: the parsers " + String.join(", ", fitting)
				+ " all fit the document. Set the document type by hand and run the import again.");
		}
		if (malformed != null) {
			throw new ImportStop(malformed.getReason() + ": " + malformed.getMessage());
		}
		return result;
	}

	private static byte[] content(TLObject document) throws ImportStop {
		BinaryData file = (BinaryData) document.tValueByName("originalFile");
		if (file == null) {
			throw new ImportStop("The document has no file.");
		}
		try (InputStream in = file.getStream()) {
			return in.readAllBytes();
		} catch (IOException ex) {
			throw new ImportStop("The file of the document cannot be read: " + message(ex));
		}
	}

	/**
	 * Records that the document could not be parsed or booked. What an earlier import booked is not
	 * touched.
	 */
	private static void fail(TLObject document, String reason) {
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Failed"));
			document.tUpdateByName("parseError", reason);
			tx.commit();
		}
	}

	private static String message(Throwable ex) {
		return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
	}

	/**
	 * The import of a document ends without a result to book; the message is the reason.
	 */
	private static final class ImportStop extends Exception {

		ImportStop(String message) {
			super(message);
		}
	}
}
