/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialBuySettlement;
import test.haumacher.de.finanzen.parser.ArtificialPdf;

import com.top_logic.basic.FileManager;
import com.top_logic.basic.config.ConfigurationException;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLModel;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.ExprFormat;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.model.search.expr.query.QueryExecutor;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.parser.DocumentParseException;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.ParserScripts;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.CheckResult;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedSnapshotPosition;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * Acceptance test of the import pipeline ({@link DocumentImporter} with its booking step): upload,
 * detection of the document type, booking, the inbox reasons, idempotence and the reconciliation
 * of snapshots, with the artificial buy settlements and hand-built parser results.
 *
 * <p>
 * The test starts the knowledge base and the model service and parses generated PDFs with the
 * parser script, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestDocumentImporter extends AbstractFinanzenTest {

	private static final String BUY = "ING:Wertpapierabrechnung";

	/** The rows of the transaction table of the inbox, see <code>views/finanzen/inbox.view.xml</code>. */
	private static final String INBOX_TRANSACTIONS =
		"all(`finanzen:Transaction`).filter(t -> $t.get(`finanzen:Transaction#balanceStatus`) != `finanzen:BalanceStatus#Balanced`)";

	/** The rows of the document table of the inbox. */
	private static final String INBOX_DOCUMENTS =
		"all(`finanzen:Document`).filter(d -> [`finanzen:ParseStatus#Pending`, `finanzen:ParseStatus#Failed`, `finanzen:ParseStatus#Inconsistent`].containsElement($d.get(`finanzen:Document#parseStatus`)))";

	/**
	 * The rows of the transaction table of a document, see
	 * <code>views/finanzen/documents.view.xml</code>: the transactions with a posting from it.
	 */
	private static final String DOCUMENT_TRANSACTIONS =
		"finLedgerTransactionsOf($selectedDocument)";

	/** One file: a generated PDF carries its creation time, so every generation has other bytes. */
	private static final byte[] SINGLE_ORDER = ArtificialBuySettlement.SINGLE_ORDER.toPdf();

	private DocumentImporter _importer;

	private TLObject _depot;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_importer = new DocumentImporter();
		_depot = account("Depot", "Asset", "DepotNumber", DEPOT);
	}

	private static TLObject bankAccount() {
		// Stored as printed, with spaces: identifiers are compared normalized.
		return account("Giro", "Asset", "IBAN", IBAN);
	}

	private TLObject upload(String name, byte[] pdf) {
		return _importer.upload(name, "application/pdf", pdf);
	}

	/** A document that was uploaded, but not imported. */
	private static TLObject document(String name) {
		try (Transaction tx = begin()) {
			TLObject document = Fin.create("Document");
			document.tUpdateByName("fileName", name);
			document.tUpdateByName("uploadedAt", new Date());
			document.tUpdateByName("contentHash", name);
			document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Pending"));
			tx.commit();
			return document;
		}
	}

	private static List<TLObject> all(String type) {
		return Fin.all(type);
	}

	private static List<TLObject> transactionsOf(TLObject document) {
		return query(DOCUMENT_TRANSACTIONS.replace("$selectedDocument", "$document"), document);
	}

	private static TLObject single(Collection<? extends TLObject> objects) {
		assertEquals(objects.toString(), 1, objects.size());
		return objects.iterator().next();
	}

	private static String parseStatus(TLObject document) {
		return status(document, "parseStatus");
	}

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	private static void assertParsed(TLObject document) {
		assertEquals(error(document), "Parsed", parseStatus(document));
		assertNull(error(document));
	}

	private static void assertAmount(String expected, TLObject object, String attribute) {
		assertEquals(attribute, Double.parseDouble(expected), number(object, attribute), 0.0);
	}

	private static double valueSum(TLObject transaction) {
		BigDecimal sum = BigDecimal.ZERO;
		for (TLObject posting : postings(transaction)) {
			sum = sum.add(BigDecimal.valueOf(number(posting, "value")));
		}
		return sum.doubleValue();
	}

	private static TLObject categoryAccount(String category) {
		return single(all("Account").stream()
			.filter(a -> Fin.list(a, "identifiers").stream()
				.anyMatch(i -> "Category".equals(status(i, "kind")) && category.equals(i.tValueByName("value"))))
			.toList());
	}

	private static List<TLObject> query(String script) {
		return execute(script);
	}

	/** The rows a view computes for a document: the script with the document as <code>$document</code>. */
	private static List<TLObject> query(String script, TLObject document) {
		return execute("document -> " + script, document);
	}

	private static List<TLObject> execute(String script, Object... arguments) {
		TLModel model = ModelService.getApplicationModel();
		QueryExecutor executor;
		try {
			executor = QueryExecutor.compile(PersistencyLayer.getKnowledgeBase(), model,
				SearchBuilder.toSearchExpression(model, ExprFormat.INSTANCE.getValue("inbox", script)));
		} catch (ConfigurationException ex) {
			throw new AssertionError(ex);
		}
		@SuppressWarnings("unchecked")
		Collection<TLObject> result = (Collection<TLObject>) executor.execute(arguments);
		return List.copyOf(result);
	}

	// Hand-built parser results.

	private static BigDecimal num(String value) {
		return new BigDecimal(value);
	}

	private static ProposedPosting posting(AccountRef account, String amount, String value) {
		return new ProposedPosting(account, num(amount), num(value), null);
	}

	private static ParseResult result(List<ProposedTransaction> transactions, List<ProposedSnapshot> snapshots,
			CheckResult... checks) {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("date", LocalDate.of(2033, 1, 31));
		fields.put("text", "A \"quoted\" text");
		fields.put("amounts", List.of(num("1.50"), num("-2")));
		return new ParseResult("TEST:Manual", "sha256:test", fields, transactions, snapshots, List.of(checks));
	}

	private static ProposedSnapshot depotSnapshot(LocalDate day, String isin, String quantity) {
		return new ProposedSnapshot(new AccountRef.Depot(DEPOT), day, num("1300.00"), List.of(
			new ProposedSnapshotPosition(isin, "TEST02", "Artificial Industries", num(quantity), num("104"), null)));
	}

	// The buy settlements.

	public void testSingleOrder() throws DocumentParseException {
		TLObject bank = bankAccount();

		TLObject document = upload("order.pdf", SINGLE_ORDER);

		assertParsed(document);
		assertEquals("order.pdf", document.tValueByName("fileName"));
		assertEquals("application/pdf", document.tValueByName("mimeType"));
		assertEquals(DocumentImporter.contentHash(SINGLE_ORDER),
			document.tValueByName("contentHash"));
		assertEquals(64, ((String) document.tValueByName("contentHash")).length());
		assertNotNull(document.tValueByName("uploadedAt"));
		assertNotNull(document.tValueByName("originalFile"));
		assertEquals("Source", status(document, "category"));
		assertEquals(BUY, document.tValueByName("documentType"));
		assertEquals(DocumentParser.getInstance().parserVersion(BUY), document.tValueByName("parserVersion"));
		String json = (String) document.tValueByName("extractedJson");
		assertTrue(json, json.contains("\"isin\": \"YY0000TEST25\""));
		assertTrue(json, json.contains("\"grossValue\": 1242"));
		assertTrue(json, json.contains("\"executionDate\": \"2032-11-11\""));
		assertTrue(json, json.contains("\"executionTime\": \"2032-11-11T09:15:42\""));

		TLObject transaction = single(all("Transaction"));
		assertEquals(List.of(transaction), transactionsOf(document));
		assertEquals("Buy", status(transaction, "kind"));
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		assertEquals("The day must not shift.", LocalDate.of(2032, 11, 11),
			Fin.day((Date) transaction.tValueByName("executedAt")));

		List<TLObject> postings = postings(transaction);
		assertEquals(3, postings.size());
		assertEquals(0.0, valueSum(transaction), 0.0);

		// The security: an auto-created position account below the depot.
		TLObject security = postings.get(0);
		assertAmount("12", security, "amount");
		assertAmount("1242.00", security, "value");
		// What the document says about the trade.
		assertEquals("444555666.001", security.tValueByName("reference"));
		assertAmount("103.5", security, "price");
		assertEquals("Testhandel", security.tValueByName("tradingVenue"));
		assertEquals(Fin.dateTime(LocalDateTime.of(2032, 11, 11, 9, 15, 42)), security.tValueByName("executionTime"));
		assertNull(security.tValueByName("valueDate"));
		assertNull(security.tValueByName("memo"));
		for (TLObject posting : postings) {
			assertSame(document, sourceDocument(posting));
			assertNull(sourceKey(posting));
			assertNull(posting.tValueByName("bookingDate"));
		}
		TLObject position = (TLObject) security.tValueByName("account");
		assertSame(_depot, position.tValueByName("parent"));
		assertEquals("Asset", status(position, "accountType"));
		TLObject instrument = single(all("Instrument"));
		assertSame(instrument, position.tValueByName("instrument"));
		assertEquals("YY0000TEST25", instrument.tValueByName("isin"));
		assertEquals("TEST02", instrument.tValueByName("wkn"));
		assertEquals("Artificial Industries Corp. Reg.Shares (Test)/1 YY-,000001", instrument.tValueByName("name"));
		assertEquals(instrument.tValueByName("name"), position.tValueByName("name"));

		// The commission: an auto-created category account.
		TLObject fee = postings.get(1);
		assertAmount("6.90", fee, "value");
		assertAmount("6.90", fee, "amount");
		assertEquals("Provision", fee.tValueByName("memo"));
		TLObject fees = (TLObject) fee.tValueByName("account");
		assertSame(categoryAccount("fee"), fees);
		assertEquals("Expense", status(fees, "accountType"));
		assertNull(fees.tValueByName("parent"));
		assertNotNull(fees.tValueByName("name"));

		// The money leaves the bank account.
		TLObject cash = postings.get(2);
		assertAmount("-1248.90", cash, "value");
		assertEquals(LocalDate.of(2032, 11, 13), Fin.day((Date) cash.tValueByName("valueDate")));
		assertNull(fee.tValueByName("valueDate"));
		assertSame(bank, cash.tValueByName("account"));

		// Depot, bank account, position and category.
		assertEquals(4, all("Account").size());
		assertEquals(List.of(), query(INBOX_DOCUMENTS));
		assertEquals(List.of(), query(INBOX_TRANSACTIONS));
	}

	public void testSavingsPlanIntoTheSameAccounts() {
		bankAccount();
		upload("order.pdf", SINGLE_ORDER);

		TLObject document = upload("plan.pdf", ArtificialBuySettlement.SAVINGS_PLAN.toPdf());

		assertParsed(document);
		assertEquals(2, all("Transaction").size());
		TLObject transaction = single(transactionsOf(document));
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		List<TLObject> postings = postings(transaction);
		assertEquals(3, postings.size());
		assertAmount("2.5", postings.get(0), "amount");
		assertAmount("100.31", postings.get(0), "value");

		// The discount reduces the fees, on the category account of the commission.
		TLObject discount = postings.get(1);
		assertAmount("-5.31", discount, "value");
		assertEquals("Rabatt", discount.tValueByName("memo"));
		assertSame(categoryAccount("fee"), discount.tValueByName("account"));
		assertAmount("-95", postings.get(2), "value");

		// Another security: a second instrument and position account, nothing else is new.
		assertEquals(2, all("Instrument").size());
		TLObject position = (TLObject) postings.get(0).tValueByName("account");
		assertSame(_depot, position.tValueByName("parent"));
		assertEquals("XX0000TEST17", ((TLObject) position.tValueByName("instrument")).tValueByName("isin"));
		assertEquals("Depot, bank account, two positions, one category.", 5, all("Account").size());
	}

	// Idempotence.

	public void testSameContentIsImportedOnce() {
		bankAccount();
		TLObject first = upload("order.pdf", SINGLE_ORDER);
		assertSame(first, _importer.findByContent(SINGLE_ORDER));

		TLObject second = upload("copy of order.pdf", SINGLE_ORDER);

		assertSame(first, second);
		assertEquals("order.pdf", first.tValueByName("fileName"));
		assertEquals(1, all("Document").size());
		assertEquals(1, all("Transaction").size());
	}

	public void testReRunBooksOnce() {
		bankAccount();
		TLObject document = upload("order.pdf", SINGLE_ORDER);
		TLObject before = single(all("Transaction"));

		_importer.importDocument(document);
		_importer.importDocument(document);

		assertParsed(document);
		TLObject after = single(all("Transaction"));
		assertNotSame("The result of the import is replaced.", before, after);
		assertFalse(before.tValid());
		assertEquals(3, postings(after).size());
		assertEquals(3, all("Posting").size());
		assertEquals(1, all("Instrument").size());
		assertEquals(4, all("Account").size());
	}

	// Stop the line.

	public void testFailedCheckIsNotBooked() {
		bankAccount();

		TLObject document = upload("inconsistent.pdf", ArtificialBuySettlement.INCONSISTENT.toPdf());

		assertEquals("Inconsistent", parseStatus(document));
		assertEquals("Check failed: quantity * price = gross value: "
			+ "quantity * price = 1242.0 differs from gross value = 1300.0 (tolerance 0.01)", error(document));
		assertEquals(BUY, document.tValueByName("documentType"));
		assertNotNull(document.tValueByName("extractedJson"));
		// All or nothing.
		assertEquals(0, all("Transaction").size());
		assertEquals(0, all("Posting").size());
		assertEquals(0, all("Instrument").size());
		assertEquals("Depot and bank account only.", 2, all("Account").size());
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));
	}

	public void testUnbalancedProposalIsNotBooked() {
		bankAccount();
		TLObject document = document("unbalanced");
		ProposedTransaction transaction = new ProposedTransaction(LocalDate.of(2033, 1, 2), "Buy", "Odd", List.of(
			posting(new AccountRef.DepotPosition(DEPOT, "ZZ0000TEST33", null, null), "1", "100.00"),
			posting(new AccountRef.Iban("DE00123456789012345678"), "-99.99", "-99.99")));

		_importer.book(document, result(List.of(transaction), List.of()));

		assertEquals("Inconsistent", parseStatus(document));
		assertEquals("Transaction 1 (Odd) is not balanced: the values of its 2 postings sum up to 0.01 instead of 0.",
			error(document));
		assertEquals(0, all("Transaction").size());
		assertEquals(0, all("Instrument").size());
	}

	public void testUnknownBankAccountStopsTheLine() {
		TLObject document = upload("order.pdf", SINGLE_ORDER);

		assertEquals("Failed", parseStatus(document));
		assertEquals("Unknown bank account: no account has an identifier of kind IBAN with the value "
			+ "DE00123456789012345678. Create the account (or add this identifier to the existing account) "
			+ "and run the import again.", error(document));
		assertEquals(0, all("Transaction").size());
		assertEquals(0, all("Instrument").size());
		assertEquals("The depot only.", 1, all("Account").size());
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));

		bankAccount();
		_importer.importDocument(document);

		assertParsed(document);
		assertEquals(3, postings(single(all("Transaction"))).size());
		assertEquals(List.of(), query(INBOX_DOCUMENTS));
	}

	public void testUnknownDepotAndBankAccountAreBothNamed() {
		try (Transaction tx = begin()) {
			_depot.tDelete();
			tx.commit();
		}

		TLObject document = upload("order.pdf", SINGLE_ORDER);

		assertEquals("Failed", parseStatus(document));
		String[] reasons = error(document).split("\n");
		assertEquals(error(document), 2, reasons.length);
		assertTrue(reasons[0], reasons[0].startsWith(
			"Unknown depot: no account has an identifier of kind DepotNumber with the value 1234567890."));
		assertTrue(reasons[1], reasons[1].startsWith("Unknown bank account:"));
		assertEquals(0, all("Account").size());
	}

	public void testAmbiguousIdentifierStopsTheLine() {
		bankAccount();
		account("Giro again", "Asset", "IBAN", "de00123456789012345678");

		TLObject document = upload("order.pdf", SINGLE_ORDER);

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document).startsWith("Ambiguous identifier: 2 accounts ("));
		assertEquals(0, all("Transaction").size());
	}

	public void testNoParserFits() {
		bankAccount();
		byte[] letter = new ArtificialPdf().text(70, 100, "Sehr geehrte Damen und Herren,")
			.text(70, 120, "dies ist ein erfundenes Anschreiben ohne Buchung.").toPdf();

		TLObject document = upload("letter.pdf", letter);

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document).startsWith("No parser fits the document."));
		assertTrue(error(document), error(document).contains(BUY + ": EVALUATION_FAILED: "));
		assertNull(document.tValueByName("documentType"));
		assertNull(document.tValueByName("extractedJson"));
		assertEquals(0, all("Transaction").size());
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));
	}

	public void testNoPdfAtAll() {
		TLObject document = _importer.upload("notes.txt", "text/plain", "no document".getBytes(StandardCharsets.UTF_8));

		assertEquals("Failed", parseStatus(document));
		// A file that is no PDF reaches the scripts as text: no script for a PDF accepts it, and
		// the script for the account statement misses its table.
		assertTrue(error(document), error(document).startsWith("No parser fits the document."));
		assertTrue(error(document), error(document).contains(BUY + ": EVALUATION_FAILED: "));
		assertTrue(error(document), error(document).contains("ING:Umsatzanzeige: EVALUATION_FAILED: "));
		assertEquals(0, all("Transaction").size());
	}

	public void testDocumentTypeSetByHand() {
		bankAccount();
		TLObject document = upload("order.pdf", SINGLE_ORDER);
		try (Transaction tx = begin()) {
			document.tUpdateByName("documentType", "ING:NoSuchType");
			tx.commit();
		}

		_importer.importDocument(document);

		assertEquals("Failed", parseStatus(document));
		assertEquals("UNKNOWN_DOCUMENT_TYPE: There is no parser for the document type 'ING:NoSuchType'."
			+ "", error(document).split("\n")[0]);
		assertEquals("What was booked before stays.", 1, all("Transaction").size());

		// An emptied type is detected again.
		try (Transaction tx = begin()) {
			document.tUpdateByName("documentType", null);
			tx.commit();
		}
		_importer.importDocument(document);
		assertParsed(document);
		assertEquals(BUY, document.tValueByName("documentType"));
		assertEquals(1, all("Transaction").size());
	}

	public void testAmbiguousDocumentType() {
		bankAccount();
		String script = script(ParserScripts.resourceName(BUY));
		DocumentImporter importer = new DocumentImporter(new DocumentParser(type -> script),
			() -> List.of("A:Buy", "B:Buy"));

		TLObject document = importer.upload("order.pdf", "application/pdf", SINGLE_ORDER);

		assertEquals("Failed", parseStatus(document));
		assertEquals("Ambiguous document type: the parsers A:Buy, B:Buy all fit the document. "
			+ "Set the document type by hand and run the import again.", error(document));
		assertEquals(0, all("Transaction").size());
	}

	private static String script(String resource) {
		try (InputStream in = FileManager.getInstance().getStream(resource)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new AssertionError(ex);
		}
	}

	public void testDocumentTypesOfTheApplication() {
		assertTrue(ParserScripts.documentTypes().toString(), ParserScripts.documentTypes().contains(BUY));
	}

	// One-sided proposals and row keys.

	public void testOneSidedProposalIsBookedUnbalanced() {
		TLObject bank = bankAccount();
		TLObject document = document("statement");
		ProposedTransaction row = new ProposedTransaction(LocalDate.of(2033, 1, 15), "DirectDebit", "Invented Supermarket", List.of(posting(new AccountRef.Iban(IBAN), "-42.50", "-42.50")));

		_importer.book(document, result(List.of(row), List.of()));

		assertParsed(document);
		assertEquals("TEST:Manual", document.tValueByName("documentType"));
		assertEquals("sha256:test", document.tValueByName("parserVersion"));
		assertEquals("{\n\t\"date\": \"2033-01-31\",\n\t\"text\": \"A \\\"quoted\\\" text\",\n"
			+ "\t\"amounts\": [\n\t\t1.50,\n\t\t-2\n\t]\n}", document.tValueByName("extractedJson"));
		TLObject transaction = single(all("Transaction"));
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		assertEquals("DirectDebit", status(transaction, "kind"));
		assertSame(bank, single(postings(transaction)).tValueByName("account"));
		assertEquals(List.of(transaction), query(INBOX_TRANSACTIONS));

		// The user adds the counter posting: the transaction leaves the inbox.
		TLObject food = account("Food", "Expense", null, null);
		try (Transaction tx = begin()) {
			TLObject counter = Fin.create("Posting");
			counter.tUpdateByName("account", food);
			counter.tUpdateByName("amount", Double.valueOf(42.5));
			counter.tUpdateByName("value", Double.valueOf(42.5));
			List<TLObject> postings = postings(transaction);
			postings.add(counter);
			transaction.tUpdateByName("postings", postings);
			tx.commit();
		}
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		assertEquals(List.of(), query(INBOX_TRANSACTIONS));
	}

	public void testUnknownKindIsLeftEmpty() {
		bankAccount();
		TLObject document = document("statement");
		ProposedTransaction row = new ProposedTransaction(LocalDate.of(2033, 1, 15), "NoSuchKind", null,
			List.of(posting(new AccountRef.Iban(IBAN), "1", "1")));

		_importer.book(document, result(List.of(row), List.of()));

		assertParsed(document);
		assertNull(single(all("Transaction")).tValueByName("kind"));
	}

	/**
	 * A posting with a row key is booked once per account, also from an overlapping document, and
	 * its transaction survives the re-import of its document with what the user added.
	 */
	public void testRowKeyIsBookedOnce() {
		bankAccount();
		DocumentImporter importer = _importer;
		ProposedTransaction first = new ProposedTransaction(LocalDate.of(2033, 1, 15), null, "row 1",
			List.of(posting(new AccountRef.Iban(IBAN), "-1", "-1").withSourceLineHash("key:row 1")));
		ProposedTransaction second = new ProposedTransaction(LocalDate.of(2033, 1, 16), null, "row 2",
			List.of(posting(new AccountRef.Iban(IBAN), "-2", "-2").withSourceLineHash("key:row 2")));
		ProposedTransaction third = new ProposedTransaction(LocalDate.of(2033, 1, 17), null, "row 3",
			List.of(posting(new AccountRef.Iban(IBAN), "-3", "-3").withSourceLineHash("key:row 3")));

		TLObject january = document("january");
		importer.book(january, result(List.of(first, second), List.of()));
		assertEquals(2, all("Transaction").size());
		TLObject booked = transactionsOf(january).stream()
			.filter(t -> "key:row 1".equals(sourceKey(single(postings(t))))).findFirst().get();
		try (Transaction tx = begin()) {
			booked.tUpdateByName("notes", "categorized by the user");
			tx.commit();
		}

		// The overlapping export repeats row 2.
		TLObject overlap = document("overlap");
		importer.book(overlap, result(List.of(second, third), List.of()));
		assertParsed(overlap);
		assertEquals(3, all("Transaction").size());
		// The overlapping document states both of its rows; row 2 has two sources now.
		assertEquals(Set.of("row 2", "row 3"),
			transactionsOf(overlap).stream().map(t -> t.tValueByName("description")).collect(Collectors.toSet()));

		// Re-import keeps the rows and what the user did with them.
		importer.book(january, result(List.of(first, second), List.of()));
		assertEquals(3, all("Transaction").size());
		assertTrue(booked.tValid());
		assertEquals("categorized by the user", booked.tValueByName("notes"));
	}

	// Snapshots.

	private TLObject bookedOrder() {
		bankAccount();
		TLObject order = upload("order.pdf", SINGLE_ORDER);
		assertParsed(order);
		return order;
	}

	public void testSnapshotMatchingTheBooks() {
		bookedOrder();
		TLObject document = document("holdings");

		_importer.book(document,
			result(List.of(), List.of(depotSnapshot(LocalDate.of(2032, 11, 11), "YY0000TEST25", "12"))));

		assertParsed(document);
		TLObject snapshot = single(all("Snapshot"));
		assertSame(_depot, snapshot.tValueByName("account"));
		assertSame(document, snapshot.tValueByName("sourceDocument"));
		assertEquals(LocalDate.of(2032, 11, 11), Fin.day((Date) snapshot.tValueByName("snapshotDate")));
		assertAmount("1300", snapshot, "totalValue");
		TLObject position = single(Fin.list(snapshot, "positions"));
		assertSame(single(all("Instrument")), position.tValueByName("instrument"));
		assertAmount("12", position, "quantity");
		assertAmount("104", position, "price");
		assertNull(position.tValueByName("value"));

		// Re-import replaces the snapshot.
		_importer.book(document,
			result(List.of(), List.of(depotSnapshot(LocalDate.of(2032, 11, 11), "YY0000TEST25", "12"))));
		assertEquals(1, all("Snapshot").size());
		assertEquals(1, all("SnapshotPosition").size());
	}

	public void testSnapshotDifferingFromTheBooks() {
		bookedOrder();
		TLObject document = document("holdings");

		_importer.book(document,
			result(List.of(), List.of(depotSnapshot(LocalDate.of(2032, 12, 31), "YY0000TEST25", "13"))));

		assertEquals("Inconsistent", parseStatus(document));
		assertEquals("Snapshot of 2032-12-31 for \"Depot\": "
			+ "Artificial Industries Corp. Reg.Shares (Test)/1 YY-,000001 (YY0000TEST25): "
			+ "booked quantity 12, snapshot quantity 13.", error(document));
		assertEquals("The snapshot is reference data and stays.", 1, all("Snapshot").size());
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));
	}

	/** Only the postings up to and including the day of the snapshot count. */
	public void testSnapshotBeforeTheBuy() {
		bookedOrder();
		TLObject document = document("holdings");

		_importer.book(document,
			result(List.of(), List.of(depotSnapshot(LocalDate.of(2032, 11, 10), "YY0000TEST25", "12"))));

		assertEquals("Inconsistent", parseStatus(document));
		assertTrue(error(document), error(document).endsWith("booked quantity 0, snapshot quantity 12."));
	}

	/** A snapshot listing positions is the whole depot. */
	public void testSnapshotMissingABookedPosition() {
		bookedOrder();
		TLObject document = document("holdings");

		_importer.book(document,
			result(List.of(), List.of(depotSnapshot(LocalDate.of(2032, 12, 31), "ZZ0000TEST33", "5"))));

		assertEquals("Inconsistent", parseStatus(document));
		String[] reasons = error(document).split("\n");
		assertEquals(error(document), 2, reasons.length);
		assertTrue(reasons[0], reasons[0].endsWith("(ZZ0000TEST33): booked quantity 0, snapshot quantity 5."));
		assertTrue(reasons[1], reasons[1].endsWith("(YY0000TEST25): booked quantity 12, the snapshot has no such position."));
		assertEquals("The instrument of the snapshot position is created.", 2, all("Instrument").size());
		assertEquals("No position account is created for a snapshot.", 4, all("Account").size());
	}

	/** A document with a transaction and the holdings after it: the snapshot sees the new postings. */
	public void testTransactionAndSnapshotInOneDocument() {
		bankAccount();
		TLObject document = document("statement");
		ProposedTransaction buy = new ProposedTransaction(LocalDate.of(2033, 2, 1), "Buy", "Buy", List.of(
			posting(new AccountRef.DepotPosition(DEPOT, "ZZ0000TEST33", "TEST03", "Artificial Bond"), "7", "700"),
			posting(new AccountRef.Iban(IBAN), "-700", "-700")));
		ParseResult result =
			result(List.of(buy), List.of(depotSnapshot(LocalDate.of(2033, 2, 1), "ZZ0000TEST33", "7")));

		_importer.book(document, result);
		assertParsed(document);

		// Booked again, the old postings are gone and do not count twice.
		_importer.book(document, result);
		assertParsed(document);
		assertEquals(1, all("Transaction").size());
		assertEquals(1, all("Snapshot").size());
	}

	/** The stated balance of a bank account is compared with the values booked on it. */
	public void testCashSnapshot() {
		TLObject bank = bankAccount();
		TLObject statement = document("statement");
		ProposedTransaction opening = new ProposedTransaction(LocalDate.of(2033, 1, 1), "Opening", "Opening",
			List.of(posting(new AccountRef.Iban(IBAN), "1300.00", "1300.00")));
		ProposedTransaction debit = new ProposedTransaction(LocalDate.of(2033, 1, 20), "DirectDebit", "Rent",
			List.of(posting(new AccountRef.Iban(IBAN), "-65.44", "-65.44")));
		ProposedTransaction later = new ProposedTransaction(LocalDate.of(2033, 2, 1), "DirectDebit", "Later",
			List.of(posting(new AccountRef.Iban(IBAN), "-10", "-10")));
		ProposedSnapshot balance =
			new ProposedSnapshot(new AccountRef.Iban(IBAN), LocalDate.of(2033, 1, 31), num("1234.56"), List.of());

		// The rows and the balance of one export: the snapshot sees the rows booked with it.
		_importer.book(statement, result(List.of(opening, debit, later), List.of(balance)));

		assertParsed(statement);
		TLObject snapshot = single(all("Snapshot"));
		assertSame(bank, snapshot.tValueByName("account"));
		assertAmount("1234.56", snapshot, "totalValue");
		assertEquals(0, Fin.list(snapshot, "positions").size());

		TLObject other = document("other balance");
		_importer.book(other, result(List.of(), List.of(
			new ProposedSnapshot(new AccountRef.Iban(IBAN), LocalDate.of(2033, 2, 1), num("1234.56"), List.of()))));

		assertEquals("Inconsistent", parseStatus(other));
		assertEquals("Balance of \"Giro\" on 2033-02-01: postings sum to 1224.56 (0.00 of it from this document), "
			+ "the bank states 1234.56; difference 10.00.", error(other));

		// The same balance stated by the document of the rows: its share of the sum is named.
		_importer.book(statement, result(List.of(opening, debit, later), List.of(
			new ProposedSnapshot(new AccountRef.Iban(IBAN), LocalDate.of(2033, 1, 31), num("1300"), List.of()))));
		assertEquals("Inconsistent", parseStatus(statement));
		assertEquals("Balance of \"Giro\" on 2033-01-31: postings sum to 1234.56 (1234.56 of it from this document), "
			+ "the bank states 1300.00; difference 65.44.", error(statement));
		_importer.book(statement, result(List.of(opening, debit, later), List.of(balance)));
		assertParsed(statement);
		assertEquals(2, all("Snapshot").size());

		// A snapshot without balance says nothing.
		TLObject empty = document("no balance");
		_importer.book(empty, result(List.of(), List.of(
			new ProposedSnapshot(new AccountRef.Iban(IBAN), LocalDate.of(2033, 2, 1), null, List.of()))));
		assertParsed(empty);
	}

	private static ProposedSnapshot positionSnapshot(String isin, String quantity) {
		return new ProposedSnapshot(new AccountRef.DepotPosition(DEPOT, isin, "TEST02", "Artificial Industries"),
			LocalDate.of(2032, 12, 31), num("1260.00"),
			List.of(new ProposedSnapshotPosition(isin, "TEST02", "Artificial Industries", num(quantity), null, null)));
	}

	/**
	 * The snapshot of one depot position (the detail view of one security) is compared with that
	 * position only and says nothing about the rest of the depot.
	 */
	public void testPositionSnapshot() {
		bookedOrder();
		TLObject position = (TLObject) postings(single(all("Transaction"))).get(0).tValueByName("account");

		TLObject matching = document("detail");
		_importer.book(matching, result(List.of(), List.of(positionSnapshot("YY0000TEST25", "12"))));

		assertParsed(matching);
		TLObject snapshot = single(all("Snapshot"));
		assertSame("The snapshot belongs to the position account.", position, snapshot.tValueByName("account"));
		assertAmount("1260", snapshot, "totalValue");
		TLObject snapshotPosition = single(Fin.list(snapshot, "positions"));
		assertAmount("12", snapshotPosition, "quantity");
		assertNull(snapshotPosition.tValueByName("price"));
		assertNull(snapshotPosition.tValueByName("value"));

		TLObject differing = document("detail 2");
		_importer.book(differing, result(List.of(), List.of(positionSnapshot("YY0000TEST25", "13.5"))));
		assertEquals("Inconsistent", parseStatus(differing));
		assertTrue(error(differing),
			error(differing).endsWith("(YY0000TEST25): booked quantity 12, snapshot quantity 13.5."));

		// Another security: instrument and position account are created, the booked 12 shares of
		// the first security are no difference.
		TLObject unknown = document("detail 3");
		_importer.book(unknown, result(List.of(), List.of(positionSnapshot("ZZ0000TEST33", "4"))));
		assertEquals("Inconsistent", parseStatus(unknown));
		assertEquals(error(unknown), 1, error(unknown).split("\n").length);
		assertTrue(error(unknown), error(unknown).endsWith("(ZZ0000TEST33): booked quantity 0, snapshot quantity 4."));
		assertEquals(2, all("Instrument").size());
		assertEquals("Depot, bank account, category and two positions.", 5, all("Account").size());
	}

	public void testPositionSnapshotOfUnknownDepotStopsTheLine() {
		try (Transaction tx = begin()) {
			_depot.tDelete();
			tx.commit();
		}
		TLObject document = document("detail");

		_importer.book(document, result(List.of(), List.of(positionSnapshot("YY0000TEST25", "12"))));

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document).startsWith("Unknown depot:"));
		assertEquals(0, all("Snapshot").size());
		assertEquals(0, all("Instrument").size());
		assertEquals(0, all("Account").size());
	}

	/** A depot snapshot with several positions is the whole depot; price and value may be missing. */
	public void testWholeDepotSnapshot() {
		bookedOrder();
		upload("plan.pdf", ArtificialBuySettlement.SAVINGS_PLAN.toPdf());
		TLObject document = document("annual statement");
		ProposedSnapshot depot = new ProposedSnapshot(new AccountRef.Depot(DEPOT), LocalDate.of(2032, 12, 31), null,
			List.of(
				new ProposedSnapshotPosition("YY0000TEST25", null, null, num("12"), num("105"), num("1260")),
				new ProposedSnapshotPosition("XX0000TEST17", null, null, num("2.5"), null, null)));

		_importer.book(document, result(List.of(), List.of(depot)));

		assertParsed(document);
		TLObject snapshot = single(all("Snapshot"));
		assertSame(_depot, snapshot.tValueByName("account"));
		assertNull(snapshot.tValueByName("totalValue"));
		assertEquals(2, Fin.list(snapshot, "positions").size());
	}

	/** A failed check of a script stops also a result that only has a snapshot. */
	public void testFailedCheckStoresNoSnapshot() {
		TLObject document = document("holdings");

		_importer.book(document,
			result(List.of(), List.of(depotSnapshot(LocalDate.of(2032, 12, 31), "YY0000TEST25", "13")),
				new CheckResult("sum of positions = total", false, "1352 differs from 1300")));

		assertEquals("Inconsistent", parseStatus(document));
		assertEquals("Check failed: sum of positions = total: 1352 differs from 1300", error(document));
		assertEquals(0, all("Snapshot").size());
		assertEquals(0, all("Instrument").size());
	}

	/** The reason of a re-import that fails says that the earlier result is still booked. */
	public void testFailedReImportKeepsThePreviousResult() {
		TLObject order = bookedOrder();

		_importer.book(order, result(List.of(), List.of(), new CheckResult("invented", false, "1 differs from 2")));

		assertEquals("Inconsistent", parseStatus(order));
		assertEquals("Check failed: invented: 1 differs from 2\n"
			+ "The result of the previous import was kept: 1 transaction(s), 0 snapshot(s).", error(order));
		assertEquals(1, all("Transaction").size());
	}

	/** The rows of the inbox tables in the test are those of the view. */
	public void testInboxQueriesAreThoseOfTheView() {
		String view = script("/WEB-INF/views/finanzen/inbox.view.xml");
		assertTrue(view.contains("<rows>" + INBOX_TRANSACTIONS + "</rows>"));
		assertTrue(view.contains("<rows>" + INBOX_DOCUMENTS + "</rows>"));
		assertTrue(script("/WEB-INF/views/finanzen/documents.view.xml")
			.contains("<rows>" + DOCUMENT_TRANSACTIONS + "</rows>"));
	}

	public static Test suite() {
		return suite(TestDocumentImporter.class);
	}
}
