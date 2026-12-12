/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

import com.top_logic.basic.Logger;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.io.binary.BinaryDataFactory;
import com.top_logic.basic.util.ResKey;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;
import com.top_logic.util.Resources;

import haumacher.de.finanzen.drafting.ApplicationScripts;
import haumacher.de.finanzen.parser.DocumentParseException;
import haumacher.de.finanzen.parser.DocumentParseException.Reason;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedTransaction;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * The import pipeline: upload &rarr; <code>finanzen:Document</code> &rarr; parse with the script of
 * the document type &rarr; {@link BookingStep} &rarr; transactions and snapshots, or the inbox with a
 * reason in <code>Document#parseError</code>.
 *
 * <p>
 * Bank documents are imported deterministically and locally: a document a parser script fits never
 * reaches a language model or an online service. Nothing is booked silently and nothing is declined
 * silently: every import ends with a <code>parseStatus</code> and, unless it is <code>Parsed</code>,
 * with the reason.
 * </p>
 *
 * <p>
 * <b>Receipts</b>: a document no parser script fits, and a document the user marked as a receipt
 * (category <code>Receipt</code>, on which no script is tried), is read by the assistant
 * ({@link Receipts}). The result is a proposal stored at the document (<code>Proposed</code>), never
 * a booking: the user accepts or rejects it. If the assistant does not read the document, it is
 * <code>Failed</code> with the reasons of the scripts and of the assistant. A document whose type
 * was set by hand, and one several scripts fit, never goes to the assistant. An accepted receipt is
 * not imported again.
 * </p>
 *
 * <p>
 * <b>Document type detection</b>: a document without <code>documentType</code> is parsed with every
 * parser script of the application in alphabetical order of the document types. A script
 * <em>fits</em> if it produces a result, whatever its checks say (a document failing a check still
 * has the layout of its type). Exactly one script must fit: with none, the document goes to the
 * assistant as a receipt (see below; the reason each script gave is kept for the case the assistant
 * does not read it either); with several, it is <code>Failed</code> as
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

	private final Receipts _receipts;

	/**
	 * Creates the importer of the application: the parser scripts shipped with it and those the user
	 * approved, and the
	 * language model of the application for receipts no script fits.
	 */
	public DocumentImporter() {
		this(new DocumentParser(ApplicationScripts.INSTANCE), ApplicationScripts::documentTypes);
	}

	/**
	 * Creates the importer of the application with another reader of receipts.
	 *
	 * @param receipts
	 *        Reads the documents no parser script fits.
	 */
	public DocumentImporter(Receipts receipts) {
		this(new DocumentParser(ApplicationScripts.INSTANCE), ApplicationScripts::documentTypes, receipts);
	}

	/**
	 * Creates a {@link DocumentImporter}.
	 *
	 * @param parser
	 *        The parser to use.
	 * @param documentTypes
	 *        The document types the parser has scripts for, for the detection of the type.
	 */
	public DocumentImporter(DocumentParser parser, Supplier<List<String>> documentTypes) {
		this(parser, documentTypes, new Receipts());
	}

	/**
	 * Creates a {@link DocumentImporter}.
	 *
	 * @param parser
	 *        The parser to use.
	 * @param documentTypes
	 *        The document types the parser has scripts for, for the detection of the type.
	 * @param receipts
	 *        Reads the documents no parser script fits.
	 */
	public DocumentImporter(DocumentParser parser, Supplier<List<String>> documentTypes, Receipts receipts) {
		_parser = parser;
		_documentTypes = documentTypes;
		_receipts = receipts;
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
		return upload(fileName, mimeType, content, null);
	}

	/**
	 * Takes a file uploaded in the view of an account: like
	 * {@link #upload(String, String, byte[])}, the new document belonging to the given account
	 * (<code>Document.account</code>) before it is imported. A document without identity of its own
	 * is booked on that account; one that names its account is compared with it, see
	 * {@link BookingStep}.
	 *
	 * <p>
	 * If a document with this content exists, it is not created again. If that document has no
	 * account yet and is not booked, it gets the given account and is imported again: the upload
	 * into the account is the assignment.
	 * </p>
	 *
	 * @param account
	 *        The <code>finanzen:Account</code> the document belongs to, <code>null</code> for none.
	 * @return The document, new or existing.
	 */
	public TLObject upload(String fileName, String mimeType, byte[] content, TLObject account) {
		return upload(fileName, mimeType, content, account, false);
	}

	/**
	 * Takes an uploaded file like {@link #upload(String, String, byte[], TLObject)}.
	 *
	 * @param receipt
	 *        Whether the file is a receipt (an invoice, a voucher): the new document gets the
	 *        category <code>Receipt</code>, no parser script is tried on it and the assistant reads
	 *        it at once, see {@link Receipts}.
	 */
	public TLObject upload(String fileName, String mimeType, byte[] content, TLObject account, boolean receipt) {
		TLObject existing = findByContent(content);
		if (existing != null) {
			boolean booked = Fin.classifier("ParseStatus", "Parsed") == existing.tValueByName("parseStatus");
			if (account != null && existing.tValueByName("account") == null && !booked) {
				assignAccount(existing, account);
			}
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
			document.tUpdateByName("category", Fin.classifier("DocumentCategory", receipt ? "Receipt" : "Source"));
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Pending"));
			document.tUpdateByName("account", account);
			tx.commit();
		}
		importDocument(document);
		return document;
	}

	/**
	 * Says which account a document belongs to and imports it again.
	 *
	 * <p>
	 * A receipt the assistant read is not read again: the account is the account of its proposal,
	 * which the user corrects this way before accepting.
	 * </p>
	 *
	 * @param account
	 *        The <code>finanzen:Account</code>, <code>null</code> to let the import find it by the
	 *        identifier the document names.
	 */
	public void assignAccount(TLObject document, TLObject account) {
		boolean receipt = Receipts.read(document);
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document.tUpdateByName("account", account);
			tx.commit();
		}
		if (!receipt) {
			importDocument(document);
		}
	}

	/**
	 * Marks the document as a receipt (category <code>Receipt</code>) and lets the assistant read
	 * it: no parser script is tried on it any more. A receipt whose proposal was accepted is left
	 * as it is.
	 */
	public void markReceipt(TLObject document) {
		if (Receipts.booked(document)) {
			return;
		}
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Receipt"));
			tx.commit();
		}
		importDocument(document);
	}

	/**
	 * Gives every identifier the last import of the document found no account for
	 * (<code>Document.missingIdentifiers</code>) an account, as the user confirmed it there, and
	 * imports the document again.
	 *
	 * <ul>
	 * <li>An identifier that an account has by now is skipped: nothing is created twice.</li>
	 * <li>With an existing account chosen, that account gets the identifier.</li>
	 * <li>Otherwise an account is created with the name, type, institution and holders of the proposal; if no
	 * institution is chosen but the name of one is given, the institution of that name is taken or
	 * created.</li>
	 * </ul>
	 *
	 * @return The accounts that were created.
	 */
	public List<TLObject> createAccounts(TLObject document) {
		List<TLObject> created = new ArrayList<>();
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			for (TLObject missing : new ArrayList<>(Fin.list(document, "missingIdentifiers"))) {
				String kind = ((TLClassifier) missing.tValueByName("kind")).getName();
				String value = BookingStep.normalize(kind, (String) missing.tValueByName("value"));
				if (hasAccount(kind, value)) {
					continue;
				}
				TLObject account = (TLObject) missing.tValueByName("existingAccount");
				if (account == null) {
					account = Fin.create("Account");
					String name = Fin.text(missing, "name");
					account.tUpdateByName("name", name != null ? name : BookingStep.defaultName(kind, value));
					Object type = missing.tValueByName("accountType");
					account.tUpdateByName("accountType", type != null ? type : Fin.classifier("AccountType", "Asset"));
					account.tUpdateByName("institution", institution(missing));
					account.tUpdateByName("holders", new ArrayList<>(Fin.list(missing, "holders")));
					created.add(account);
				}
				BookingStep.addIdentifier(account, kind, value);
			}
			tx.commit();
		}
		importDocument(document);
		return created;
	}

	private static TLObject institution(TLObject missing) {
		TLObject institution = (TLObject) missing.tValueByName("institution");
		String name = Fin.text(missing, "institutionName");
		if (institution != null || name == null) {
			return institution;
		}
		institution = BookingStep.institution(name);
		if (institution == null) {
			institution = Fin.create("Institution");
			institution.tUpdateByName("name", name);
		}
		return institution;
	}

	private static boolean hasAccount(String kind, String value) {
		for (TLObject identifier : Fin.all("AccountIdentifier")) {
			TLClassifier other = (TLClassifier) identifier.tValueByName("kind");
			String otherValue = Fin.text(identifier, "value");
			if (other != null && otherValue != null && kind.equals(other.getName())
				&& value.equals(BookingStep.normalize(kind, otherValue)) && identifier.tContainer() != null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Decides a line the import left open as possible duplicate, and imports its document again.
	 *
	 * @param duplicate
	 *        The <code>finanzen:PossibleDuplicate</code>.
	 * @param target
	 *        The candidate the line is the same booking as; <code>null</code> if the line is a
	 *        booking of its own.
	 */
	public void decide(TLObject duplicate, TLObject target) {
		TLObject document = duplicate.tContainer();
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			duplicate.tUpdateByName("decision",
				Fin.classifier("DuplicateDecision", target == null ? "SeparateBooking" : "SameBooking"));
			duplicate.tUpdateByName("target", target);
			tx.commit();
		}
		importDocument(document);
	}

	/**
	 * Imports the document: parses it and books the result, replacing the result of an earlier
	 * import of the document; a line with a row key that is booked already is not booked again, its
	 * bank attributes are refreshed (see {@link BookingStep}). Afterwards the <code>parseStatus</code> of the document tells the
	 * outcome and <code>parseError</code> the reason.
	 */
	public void importDocument(TLObject document) {
		if (Receipts.booked(document)) {
			// An accepted receipt is booked: reading it again must not book it a second time.
			return;
		}
		if (Receipts.marked(document)) {
			_receipts.propose(document, null);
			return;
		}
		ParseResult result;
		try {
			result = parse(document);
		} catch (NoParserFits none) {
			_receipts.propose(document, none.getMessage());
			return;
		} catch (ImportStop stop) {
			fail(document, stop.getMessage());
			return;
		}
		if (Receipts.read(document)) {
			// A parser script fits by now: the proposal of the assistant is void.
			try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
				Receipts.clear(document);
				tx.commit();
			}
		}
		book(document, result);
	}

	/**
	 * Imports several documents again, the oldest statement first, whatever order they are given in:
	 * a balance is compared with what is booked up to its day, so the documents stating those
	 * bookings must be imported before it.
	 *
	 * <p>
	 * The day of a document is the latest day its content names for a booking or a balance
	 * ({@link #day(ParseResult)}); of one day, the documents stating balances come last. Documents
	 * no parser script fits come at the end. Receipts are left out: reading one again asks the
	 * assistant again, which is a decision for the single document. So is a document without file.
	 * </p>
	 *
	 * @return The documents that were imported, in the order of their import.
	 */
	public List<TLObject> importDocuments(Collection<? extends TLObject> documents) {
		record Entry(TLObject document, LocalDate day, boolean balance) {
			// Pure data.
		}
		List<Entry> entries = new ArrayList<>();
		for (TLObject document : documents) {
			if (Receipts.marked(document) || Receipts.read(document) || document.tValueByName("originalFile") == null) {
				continue;
			}
			try {
				ParseResult result = parse(document);
				entries.add(new Entry(document, day(result), !result.snapshots().isEmpty()));
			} catch (ImportStop stop) {
				// The import below records the reason.
				entries.add(new Entry(document, null, false));
			}
		}
		entries.sort(Comparator.comparing(Entry::day, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(Entry::balance));
		List<TLObject> result = new ArrayList<>();
		for (Entry entry : entries) {
			importDocument(entry.document());
			result.add(entry.document());
		}
		return result;
	}

	/**
	 * The latest day a result names for a booking or a balance, <code>null</code> if it has neither.
	 */
	static LocalDate day(ParseResult result) {
		return Stream.concat(result.transactions().stream().map(ProposedTransaction::executedAt),
			result.snapshots().stream().map(ProposedSnapshot::snapshotDate))
			.max(Comparator.naturalOrder()).orElse(null);
	}

	/**
	 * Takes the snapshots of a document over as opening balances: imports the document again and
	 * books, in the same transaction, what the books lack to each of its snapshots as transactions of
	 * the kind <code>Opening</code> dated on the day of the snapshot - for a depot one per position,
	 * creating the position accounts that are missing, for a bank account one with the difference to
	 * the stated balance - against the equity account with the category key
	 * {@link OpeningBalances#CATEGORY}. The rules are those of {@link OpeningBalances}.
	 *
	 * <p>
	 * Only the difference to the books is booked, so a second call books nothing. The opening
	 * transactions are no transactions of the document (no posting of them has a source): an import
	 * of the document leaves them alone. The reconciliation of the import runs after them, so the
	 * status of the document tells whether the books now explain it. A document that cannot be
	 * booked (it does not parse, a check fails, an account is unknown) gets no opening balances.
	 * </p>
	 *
	 * @return What was done; also written to <code>Document.importNote</code>.
	 */
	public OpeningBalances.Outcome openingBalances(TLObject document) {
		ParseResult result = parsed(document);
		if (result == null) {
			return OpeningBalances.Outcome.refused("the document cannot be parsed, see the reason of the import.");
		}
		return openingBalances(document, result);
	}

	/**
	 * {@link #openingBalances(TLObject)} for a result that is already parsed.
	 */
	public OpeningBalances.Outcome openingBalances(TLObject document, ParseResult result) {
		BookingStep step = new BookingStep(document, result).takeOpeningBalances();
		OpeningBalances.Outcome outcome = book(document, step);
		importExplained(step);
		return outcome != null ? outcome
			: OpeningBalances.Outcome.refused("internal error while booking, see the reason of the import.");
	}

	/**
	 * Parses the document.
	 *
	 * @return The result, <code>null</code> after recording the reason in the document, if it cannot
	 *         be parsed.
	 */
	private ParseResult parsed(TLObject document) {
		try {
			return parse(document);
		} catch (ImportStop stop) {
			fail(document, stop.getMessage());
			return null;
		}
	}

	/**
	 * Parses the document with the script of its type, or with the one script that fits. The type
	 * of a document the assistant read ({@link Receipts#DOCUMENT_TYPE}) is no type of a script: the
	 * type is detected again.
	 *
	 * @throws NoParserFits
	 *         If the type is to be detected and no script fits.
	 */
	private ParseResult parse(TLObject document) throws ImportStop {
		byte[] content = content(document);
		String documentType = Fin.text(document, "documentType");
		return documentType == null || Receipts.DOCUMENT_TYPE.equals(documentType) ? detect(document, content)
			: parse(documentType, document, content);
	}

	/**
	 * The booking step for a result that is already parsed, in one transaction: see
	 * {@link BookingStep}.
	 */
	public void book(TLObject document, ParseResult result) {
		BookingStep step = new BookingStep(document, result);
		book(document, step);
		importExplained(step);
	}

	/** Imports the documents again whose result the given step completed: their status may have changed. */
	private void importExplained(BookingStep step) {
		for (TLObject other : step.explained()) {
			if (other.tValid()) {
				importDocument(other);
			}
		}
	}

	/**
	 * Runs the booking step in a transaction of its own.
	 *
	 * @return What the step says about opening balances, <code>null</code> if it did not take any
	 *         over or failed.
	 */
	private static OpeningBalances.Outcome book(TLObject document, BookingStep step) {
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			step.run();
			tx.commit();
			return step.openingOutcome();
		} catch (RuntimeException ex) {
			// The transaction is rolled back: nothing of the document is booked. The failure
			// must not get lost, so it is recorded like every other reason.
			Logger.error("Booking the document '" + document.tValueByName("fileName") + "' failed.", ex,
				DocumentImporter.class);
			fail(document, "Internal error while booking, nothing was booked: " + message(ex));
			return null;
		}
	}

	private ParseResult parse(String documentType, TLObject document, byte[] content) throws ImportStop {
		try {
			return callParser(documentType, document, content);
		} catch (DocumentParseException ex) {
			throw new ImportStop(ex.getMessage());
		}
	}

	/**
	 * Parses the content of a document with the script of the given document type.
	 *
	 * <p>
	 * The only call of the parse API. The file name decides, together with the content, whether the
	 * script gets a PDF or a text document (CSV).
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
		return ApplicationScripts.review(_parser.parse(documentType, content, Fin.text(document, "fileName")));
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
			// Why each script refused the document is for whoever writes scripts, not for the user.
			Logger.info("No parser fits the document '" + document.tValueByName("fileName") + "':\n"
				+ String.join("\n", refusals), DocumentImporter.class);
			throw new NoParserFits(noParserFits());
		}
		List<String> shipped = fitting.stream().filter(ApplicationScripts::isShipped).toList();
		if (fitting.size() > 1 && shipped.size() == 1) {
			// An update of the application brought a script for what a drafted one reads by now.
			return parse(shipped.get(0), document, content);
		}
		if (fitting.size() > 1) {
			throw new ImportStop("Ambiguous document type: the parsers " + String.join(", ", fitting)
				+ " all fit the document. Set the document type by hand and run the import again.");
		}
		if (malformed != null) {
			throw new ImportStop(malformed.getMessage());
		}
		return result;
	}

	/** What a document no parser script fits says to the user, in the language of the session. */
	public static String noParserFits() {
		return Resources.getInstance().getString(ResKey.fallback(ResKey.legacy("finanzen.import.noParser"),
			ResKey.text("The application does not know this kind of document yet. Nothing was booked.")));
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
			document.tUpdateByName("importNote", null);
			tx.commit();
		}
	}

	private static String message(Throwable ex) {
		return ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
	}

	/**
	 * The import of a document ends without a result to book; the message is the reason.
	 */
	private static class ImportStop extends Exception {

		ImportStop(String message) {
			super(message);
		}
	}

	/**
	 * No parser script fits a document whose type is to be detected: the case for the assistant.
	 */
	private static final class NoParserFits extends ImportStop {

		NoParserFits(String message) {
			super(message);
		}
	}
}
