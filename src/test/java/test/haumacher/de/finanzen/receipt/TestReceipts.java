/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.receipt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialBuySettlement;
import test.haumacher.de.finanzen.parser.ArtificialPdf;

import com.top_logic.basic.config.ConfigurationException;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.io.binary.BinaryDataFactory;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLModel;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.ExprFormat;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.model.search.expr.query.QueryExecutor;
import com.top_logic.util.error.TopLogicException;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;
import haumacher.de.finanzen.receipt.ReceiptReadException;
import haumacher.de.finanzen.receipt.ReceiptReader;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * Test of receipts no parser script fits ({@link Receipts}): what the assistant read becomes a
 * proposal, the user accepts or rejects it, and only then the booking step books. The assistant is a
 * fake handing in the facts; the receipt is an invented workshop invoice.
 */
@SuppressWarnings("javadoc")
public class TestReceipts extends AbstractFinanzenTest {

	private static final String GIRO_IBAN = "DE00123456789012345678";

	/** An invented licence plate, written with other spacing in the invoice. */
	private static final String PLATE = "X-QZ 4711";

	private static final String WORKSHOP = "Werkstatt Beispiel GmbH";

	private static final LocalDate INVOICE_DAY = LocalDate.of(2031, 9, 2);

	private static final String INBOX_DOCUMENTS = "finLedgerDocumentsToCheck()";

	private static final String INBOX_TRANSACTIONS = "finLedgerUnbalanced()";

	/** The assistant of a test: answers with the facts the test wrote, and counts its calls. */
	private static final class FakeReader implements ReceiptReader {

		String _answer;

		String _failure;

		int _calls;

		List<KnownAccount> _accounts;

		@Override
		public Reading read(BinaryData file, List<KnownAccount> accounts) throws ReceiptReadException {
			_calls++;
			_accounts = accounts;
			if (_failure != null) {
				throw new ReceiptReadException(_failure);
			}
			if (_answer == null) {
				throw new AssertionError("The assistant must not be asked.");
			}
			return new Reading("assistant:test/fake-model", _answer);
		}
	}

	private FakeReader _reader;

	private DocumentImporter _importer;

	private TLObject _giro;

	private TLObject _car;

	/** One file per test: a generated PDF has other bytes on every generation. */
	private byte[] _invoice;

	private int _statements;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_reader = new FakeReader();
		_importer = new DocumentImporter(new Receipts(_reader));
		_giro = account("Giro", "Asset", "IBAN", GIRO_IBAN);
		_car = account("Auto", "Expense", null, null);
		identifier(_car, "Kennzeichen", PLATE);
		_invoice = new ArtificialPdf().text(70, 100, WORKSHOP).text(70, 130, "Rechnung RE-2031-0815 vom 02.09.2031")
			.text(70, 160, "Fahrzeug: X-QZ4711").text(70, 190, "Inspektion und Oelwechsel")
			.text(70, 220, "Rechnungsbetrag 432,10 EUR").toPdf();
	}

	// Building.

	private static void identifier(TLObject account, String kindName, String value) {
		try (Transaction tx = begin()) {
			TLObject identifier = Fin.create("AccountIdentifier");
			identifier.tUpdateByName("kind", Fin.classifier("IdentifierKind", "Custom"));
			identifier.tUpdateByName("kindName", kindName);
			identifier.tUpdateByName("value", value);
			List<TLObject> identifiers = new ArrayList<>(Fin.list(account, "identifiers"));
			identifiers.add(identifier);
			account.tUpdateByName("identifiers", identifiers);
			tx.commit();
		}
	}

	/** The facts of the invoice as the assistant states them. */
	private static String facts(String identifiers, String suggestedAccount) {
		return "{\"date\": \"2031-09-02\", \"total\": 432.10, \"currency\": \"EUR\", \"counterparty\": \"" + WORKSHOP
			+ "\", \"purpose\": \"Inspektion\", \"invoiceNumber\": \"RE-2031-0815\", \"identifiers\": " + identifiers
			+ ", \"suggestedAccount\": " + suggestedAccount + ", \"problem\": null}";
	}

	private static String factsWithPlate() {
		return facts("[\"X-QZ4711\"]", "null");
	}

	/** Books a one-sided statement line on the giro account, as a statement import does. */
	private TLObject payment(int dayOfSeptember, String amount, String counterparty, String purpose) {
		// Day 0 is the last day of August.
		LocalDate day = LocalDate.of(2031, 9, 1).plusDays(dayOfSeptember - 1);
		TLObject statement = document("statement-" + (++_statements));
		Map<String, Object> attributes = new LinkedHashMap<>();
		attributes.put("bookingDate", day);
		attributes.put("valueDate", day);
		attributes.put("counterparty", counterparty);
		if (purpose != null) {
			attributes.put("purpose", purpose);
		}
		ProposedPosting posting = new ProposedPosting(new AccountRef.Iban(GIRO_IBAN), new BigDecimal(amount),
			new BigDecimal(amount), null, "TEST:Statement:" + _statements, Integer.valueOf(1), attributes);
		_importer.book(statement, new ParseResult("TEST:Statement", "sha256:test", Map.of(),
			List.of(new ProposedTransaction(day, null, counterparty, List.of(posting))), List.of(), List.of()));
		assertEquals((String) statement.tValueByName("parseError"), "Parsed", status(statement, "parseStatus"));
		return single(PostingSources.transactionsOf(statement));
	}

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

	private TLObject uploadInvoice() {
		return _importer.upload("rechnung-werkstatt.pdf", "application/pdf", _invoice);
	}

	// Reading.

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

	private static String note(TLObject document) {
		return (String) document.tValueByName("importNote");
	}

	private static double valueSum(TLObject transaction) {
		BigDecimal sum = BigDecimal.ZERO;
		for (TLObject posting : postings(transaction)) {
			sum = sum.add(BigDecimal.valueOf(number(posting, "value")));
		}
		return sum.doubleValue();
	}

	private static List<TLObject> query(String script, Object... arguments) {
		TLModel model = ModelService.getApplicationModel();
		QueryExecutor executor;
		try {
			executor = QueryExecutor.compile(PersistencyLayer.getKnowledgeBase(), model,
				SearchBuilder.toSearchExpression(model, ExprFormat.INSTANCE.getValue("test", script)));
		} catch (ConfigurationException ex) {
			throw new AssertionError(ex);
		}
		Object result = executor.execute(arguments);
		List<TLObject> list = new ArrayList<>();
		if (result instanceof Collection<?> collection) {
			for (Object entry : collection) {
				list.add((TLObject) entry);
			}
		} else if (result != null) {
			list.add((TLObject) result);
		}
		return list;
	}

	private static String refusal(Runnable action) {
		try {
			action.run();
		} catch (TopLogicException ex) {
			return ex.getMessage();
		}
		fail("Not refused.");
		return null;
	}

	/** Nothing but the given transactions is in the books, each as it was. */
	private void assertOnlyOneSided(TLObject... payments) {
		assertEquals(payments.length, Fin.all("Transaction").size());
		for (TLObject payment : payments) {
			assertTrue(payment.tValid());
			assertEquals(1, postings(payment).size());
			assertEquals("Unbalanced", status(payment, "balanceStatus"));
			assertTrue(Fin.list(payment, "attachedDocuments").isEmpty());
		}
	}

	// 1. The proposal completes the payment.

	public void testProposalCompletesThePayment() {
		// Paid three days after the date of the invoice.
		TLObject payment = payment(5, "-432.10", "WERKSTATT BEISPIEL GMBH", "Kartenzahlung");
		_reader._answer = factsWithPlate();

		TLObject document = uploadInvoice();

		assertEquals(error(document), "Proposed", parseStatus(document));
		assertEquals(1, _reader._calls);
		assertEquals(Receipts.DOCUMENT_TYPE, document.tValueByName("documentType"));
		assertEquals("assistant:test/fake-model", document.tValueByName("parserVersion"));
		assertTrue(((String) document.tValueByName("extractedJson")).contains("\"invoiceNumber\": \"RE-2031-0815\""));
		assertEquals(_car, document.tValueByName("account"));
		assertEquals(payment, document.tValueByName("proposedPayment"));
		assertTrue(Fin.list(document, "paymentCandidates").isEmpty());
		assertEquals(432.10, number(document, "receiptTotal"), 0.0);
		assertEquals(Fin.date(INVOICE_DAY), document.tValueByName("receiptDate"));
		assertEquals(WORKSHOP, document.tValueByName("receiptCounterparty"));
		assertTrue(error(document), error(document).startsWith("Proposal of the assistant, nothing is booked yet: 432.10 EUR"));
		assertTrue(error(document), error(document).contains("on the account \"Auto\"; completes the open payment of 2031-09-05"));
		assertTrue(note(document), note(document).contains("Kennzeichen " + PLATE));
		// The proposal is shown in the inbox and nothing is booked.
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));
		assertOnlyOneSided(payment);
		assertNull(Receipts.refusal(document, null, false));

		// The user accepts with the command of the view.
		query("document -> finImportAccept($document, null)", document);

		assertEquals(error(document), "Parsed", parseStatus(document));
		assertNull(error(document));
		assertTrue(payment.tValid());
		assertEquals(payment, single(Fin.all("Transaction")));
		assertEquals("Balanced", status(payment, "balanceStatus"));
		assertEquals(0.0, valueSum(payment), 0.0);
		assertEquals(2, postings(payment).size());
		TLObject counter = postings(payment).get(1);
		assertEquals(_giro, postings(payment).get(0).tValueByName("account"));
		assertEquals(_car, counter.tValueByName("account"));
		assertEquals(432.10, number(counter, "value"), 0.0);
		assertEquals(432.10, number(counter, "amount"), 0.0);
		assertEquals("Receipt", status(counter, "assignedBy"));
		assertEquals(document, sourceDocument(counter));
		assertEquals("RE-2031-0815", counter.tValueByName("invoiceNumber"));
		assertEquals(List.of(document), new ArrayList<>(Fin.list(payment, "attachedDocuments")));
		// The day and the title of the payment stay.
		assertEquals(Fin.date(LocalDate.of(2031, 9, 5)), payment.tValueByName("executedAt"));
		assertEquals("WERKSTATT BEISPIEL GMBH", payment.tValueByName("description"));
		// Both leave the inbox.
		assertEquals(List.of(), query(INBOX_TRANSACTIONS));
		assertEquals(List.of(), query(INBOX_DOCUMENTS));
		assertEquals(List.of(payment), query("document -> finLedgerTransactionsOf($document)", document));
		assertTrue(note(document), note(document).startsWith("The accepted proposal completed the payment of 2031-09-05"));
		// The facts the assistant read stay the audit trail.
		assertTrue(((String) document.tValueByName("extractedJson")).contains("\"total\": 432.1"));
	}

	public void testTheAssistantIsToldTheAccountsWithOwnIdentifiersOnly() {
		account("Lebensmittel", "Expense", null, null);
		TLObject depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		_reader._answer = factsWithPlate();

		uploadInvoice();

		List<String> told = new ArrayList<>();
		for (ReceiptReader.KnownAccount account : _reader._accounts) {
			told.add(account.name() + "/" + account.type() + account.identifiers());
		}
		// No bank account, no depot and no identifier a bank assigned.
		assertEquals(List.of("Auto/Expense[Identifier[kind=Kennzeichen, value=" + PLATE + "]]", "Lebensmittel/Expense[]"),
			told);
		assertNotNull(depot);
	}

	// 2. Without a payment a new transaction is proposed.

	public void testWithoutPaymentANewTransactionIsProposed() {
		// An open payment of another amount is not the payment of the receipt.
		TLObject other = payment(5, "-99.00", WORKSHOP, null);
		_reader._answer = factsWithPlate();

		TLObject document = uploadInvoice();

		assertEquals(error(document), "Proposed", parseStatus(document));
		assertNull(document.tValueByName("proposedPayment"));
		assertEquals(_car, document.tValueByName("account"));
		assertTrue(error(document), error(document).contains("as a new one-sided transaction, no open payment fits"));
		assertTrue(note(document), note(document).contains("No open payment over -432.10 EUR"));
		assertOnlyOneSided(other);

		Receipts.accept(document, null, false);

		assertEquals(error(document), "Parsed", parseStatus(document));
		TLObject transaction = single(PostingSources.transactionsOf(document));
		assertNotSame(other, transaction);
		assertEquals(2, Fin.all("Transaction").size());
		// One-sided on the account of the receipt: an open case of the inbox, with the receipt attached.
		TLObject posting = single(postings(transaction));
		assertEquals(_car, posting.tValueByName("account"));
		assertEquals(432.10, number(posting, "value"), 0.0);
		assertNull(posting.tValueByName("assignedBy"));
		assertEquals(WORKSHOP, posting.tValueByName("counterparty"));
		assertEquals(document, sourceDocument(posting));
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		assertEquals(Fin.date(INVOICE_DAY), transaction.tValueByName("executedAt"));
		assertEquals(WORKSHOP + ": Inspektion", transaction.tValueByName("description"));
		assertEquals(List.of(document), new ArrayList<>(Fin.list(transaction, "attachedDocuments")));
		assertTrue(query(INBOX_TRANSACTIONS).contains(transaction));
		assertEquals(List.of(), query(INBOX_DOCUMENTS));
		assertTrue(note(document), note(document).startsWith("The accepted proposal was booked as a new one-sided transaction"));
	}

	public void testThePaymentArrivingLaterIsMergedWithTheReceipt() {
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();
		Receipts.accept(document, null, false);
		TLObject receipt = single(PostingSources.transactionsOf(document));

		// The statement brings the payment eighteen days later; the user assigns the account of the receipt.
		TLObject payment = payment(20, "-432.10", WORKSHOP, null);
		try (Transaction tx = begin()) {
			Assignments.assign(List.of(payment), _car, null, null, Assignments.MANUAL, null, true);
			tx.commit();
		}

		assertFalse("The transaction of the receipt was merged into the payment.", receipt.tValid());
		assertEquals(payment, single(Fin.all("Transaction")));
		assertEquals("Balanced", status(payment, "balanceStatus"));
		assertEquals(2, postings(payment).size());
		assertEquals(document, sourceDocument(postings(payment).get(1)));
		assertEquals(List.of(document), new ArrayList<>(Fin.list(payment, "attachedDocuments")));
		assertEquals(List.of(), query(INBOX_TRANSACTIONS));
	}

	public void testTheReceiptFollowsItsPostingAndWhatTheUserAttachedStays() {
		TLObject payment = payment(5, "-432.10", WORKSHOP, null);
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();
		Receipts.accept(document, null, false);
		// The user attaches a document of his own to the completed payment.
		TLObject warranty = document("garantie.pdf");
		try (Transaction tx = begin()) {
			payment.tUpdateByName("attachedDocuments", List.of(document, warranty));
			tx.commit();
		}

		try (Transaction tx = begin()) {
			Assignments.undo(List.of(payment));
			tx.commit();
		}

		// The posting of the receipt is a transaction of its own again, and the receipt went with it.
		TLObject own = single(PostingSources.transactionsOf(document));
		assertNotSame(payment, own);
		assertEquals(_car, single(postings(own)).tValueByName("account"));
		assertNull(single(postings(own)).tValueByName("assignedBy"));
		assertEquals(List.of(document), new ArrayList<>(Fin.list(own, "attachedDocuments")));
		assertEquals(List.of(warranty), new ArrayList<>(Fin.list(payment, "attachedDocuments")));
		assertEquals(1, postings(payment).size());

		// Assigning the account again merges the two; the receipt comes back with its posting.
		try (Transaction tx = begin()) {
			Assignments.assign(List.of(payment), _car, null, null, Assignments.MANUAL, null, true);
			tx.commit();
		}
		assertFalse(own.tValid());
		assertEquals(payment, single(Fin.all("Transaction")));
		assertEquals("Balanced", status(payment, "balanceStatus"));
		assertEquals(2, postings(payment).size());
		assertEquals(List.of(warranty, document), new ArrayList<>(Fin.list(payment, "attachedDocuments")));
	}

	public void testUndoOfATransferMovesNoAttachment() {
		// Two halves of a transfer between own accounts, merged; the user attaches a document.
		TLObject savings = account("Tagesgeld", "Asset", null, null);
		TLObject out = payment(5, "-100.00", "Umbuchung", null);
		TLObject in;
		try (Transaction tx = begin()) {
			in = Fin.create("Transaction");
			in.tUpdateByName("executedAt", Fin.date(LocalDate.of(2031, 9, 6)));
			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", savings);
			posting.tUpdateByName("amount", Double.valueOf(100));
			posting.tUpdateByName("value", Double.valueOf(100));
			TLObject source = Fin.create("PostingSource");
			source.tUpdateByName("document", document("tagesgeld.csv"));
			source.tUpdateByName("lineHash", "TEST:Savings:1");
			posting.tUpdateByName("sources", List.of(source));
			in.tUpdateByName("postings", List.of(posting));
			tx.commit();
		}
		TLObject note = document("notiz.pdf");
		try (Transaction tx = begin()) {
			Assignments.assign(List.of(out), savings, null, null, Assignments.MANUAL, null, true);
			out.tUpdateByName("attachedDocuments", List.of(note));
			tx.commit();
		}
		assertEquals(2, postings(out).size());

		try (Transaction tx = begin()) {
			Assignments.undo(List.of(out));
			tx.commit();
		}

		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(List.of(note), new ArrayList<>(Fin.list(out, "attachedDocuments")));
		for (TLObject transaction : Fin.all("Transaction")) {
			if (transaction != out) {
				assertTrue(Fin.list(transaction, "attachedDocuments").isEmpty());
			}
		}
	}

	public void testAutomaticRulesDoNotBalanceAReceipt() {
		TLObject other = account("Sonstiges", "Expense", null, null);
		try (Transaction tx = begin()) {
			TLObject rule = Fin.create("BookingRule");
			rule.tUpdateByName("name", "Werkstatt");
			rule.tUpdateByName("active", Boolean.TRUE);
			rule.tUpdateByName("automatic", Boolean.TRUE);
			rule.tUpdateByName("priority", Integer.valueOf(10));
			rule.tUpdateByName("counterpartyContains", "Werkstatt");
			rule.tUpdateByName("counterAccount", other);
			tx.commit();
		}
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();

		Receipts.accept(document, null, false);

		TLObject transaction = single(PostingSources.transactionsOf(document));
		assertEquals("A rule describes a statement line, not a receipt.", 1, postings(transaction).size());
	}

	// 3. Rejecting books nothing.

	public void testRejectBooksNothing() {
		TLObject payment = payment(5, "-432.10", WORKSHOP, null);
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();
		assertEquals(payment, document.tValueByName("proposedPayment"));

		query("document -> finImportReject($document)", document);

		assertEquals("Rejected", parseStatus(document));
		assertNull(error(document));
		assertTrue(note(document), note(document).startsWith("The proposal of the assistant was rejected: nothing was booked."));
		assertNull(document.tValueByName("proposedPayment"));
		assertOnlyOneSided(payment);
		assertEquals(List.of(), PostingSources.transactionsOf(document));
		assertEquals(List.of(), query(INBOX_DOCUMENTS));
		assertEquals(List.of(payment), query(INBOX_TRANSACTIONS));
		// A rejected proposal cannot be accepted any more.
		assertNotNull(refusal(() -> Receipts.accept(document, null, false)));
		assertOnlyOneSided(payment);
	}

	// 4. Two equally good payments.

	public void testTwoEquallyGoodPaymentsAreNotMatched() {
		// Two payments to the workshop, three days before and three days after the invoice.
		TLObject first = payment(-1, "-432.10", WORKSHOP, null);
		TLObject second = payment(5, "-432.10", WORKSHOP, null);
		_reader._answer = factsWithPlate();

		TLObject document = uploadInvoice();

		assertEquals(error(document), "Proposed", parseStatus(document));
		assertNull("Nothing is matched automatically.", document.tValueByName("proposedPayment"));
		assertEquals(setOf(first, second), setOf(Fin.list(document, "paymentCandidates")));
		assertTrue(error(document), error(document).contains("2 open payments fit equally well, none is proposed"));
		assertTrue(note(document), note(document).contains("2 open payments fit the receipt equally well"));

		// Accepting needs the choice of the user.
		String reason = refusal(() -> Receipts.accept(document, null, false));
		assertTrue(reason, reason.startsWith("Several open payments fit the receipt equally well."));
		assertEquals("Proposed", parseStatus(document));
		assertOnlyOneSided(first, second);

		query("document -> payment -> finImportAccept($document, $payment)", document, second);

		assertEquals(error(document), "Parsed", parseStatus(document));
		assertEquals("Balanced", status(second, "balanceStatus"));
		assertEquals(List.of(document), new ArrayList<>(Fin.list(second, "attachedDocuments")));
		assertEquals("Unbalanced", status(first, "balanceStatus"));
		assertEquals(1, postings(first).size());
		assertEquals(2, Fin.all("Transaction").size());
		assertTrue(Fin.list(document, "paymentCandidates").isEmpty());
	}

	private static Set<TLObject> setOf(Object... objects) {
		Set<TLObject> result = new HashSet<>();
		for (Object object : objects) {
			if (object instanceof Collection<?> collection) {
				for (Object entry : collection) {
					result.add((TLObject) entry);
				}
			} else {
				result.add((TLObject) object);
			}
		}
		return result;
	}

	public void testAcceptAsNewBookingIgnoresThePayments() {
		// Two payments to the workshop, three days before and three days after the invoice.
		TLObject first = payment(-1, "-432.10", WORKSHOP, null);
		TLObject second = payment(5, "-432.10", WORKSHOP, null);
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();

		query("document -> finImportAcceptNew($document)", document);

		assertEquals(error(document), "Parsed", parseStatus(document));
		assertEquals(3, Fin.all("Transaction").size());
		assertEquals(1, postings(first).size());
		assertEquals(1, postings(second).size());
		assertEquals(_car, single(postings(single(PostingSources.transactionsOf(document)))).tValueByName("account"));
	}

	// 5. A bank document a script fits never reaches the assistant.

	public void testBankDocumentNeverReachesTheAssistant() {
		// The settlement account of the artificial order is the giro account.
		assertEquals(GIRO_IBAN, IBAN.replace(" ", ""));
		account("Depot", "Asset", "DepotNumber", DEPOT);
		// The fake has no answer: asking it fails the test.

		TLObject document = _importer.upload("order.pdf", "application/pdf", ArtificialBuySettlement.SINGLE_ORDER.toPdf());

		assertEquals(error(document), "Parsed", parseStatus(document));
		assertEquals("ING:Wertpapierabrechnung", document.tValueByName("documentType"));
		assertEquals(0, _reader._calls);

		// Neither does a re-import, nor a document whose type the user set to a script that refuses it.
		_importer.importDocument(document);
		TLObject other = document("other");
		try (Transaction tx = begin()) {
			other.tUpdateByName("documentType", "ING:Wertpapierabrechnung");
			other.tUpdateByName("originalFile",
				BinaryDataFactory.createBinaryData(_invoice, "application/pdf", "other.pdf"));
			tx.commit();
		}
		_importer.importDocument(other);
		assertEquals("Failed", parseStatus(other));
		assertEquals(0, _reader._calls);
	}

	// 6. No provider, or a refusal.

	public void testWithoutProviderTheDocumentStaysInTheInboxWithTheReason() {
		TLObject payment = payment(5, "-432.10", WORKSHOP, null);
		_reader._failure = "The AI request failed (AUTHENTICATION): no API key is configured.";

		TLObject document = uploadInvoice();

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document).startsWith("No parser fits the document."));
		assertTrue(error(document), error(document).endsWith(
			"The assistant did not read the document, nothing is proposed: The AI request failed (AUTHENTICATION): no API key is configured."));
		assertNull(document.tValueByName("documentType"));
		assertNull(document.tValueByName("proposedPayment"));
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));
		assertOnlyOneSided(payment);
		assertNotNull(refusal(() -> Receipts.accept(document, null, false)));
		assertOnlyOneSided(payment);

		// Once a provider answers, the same document gets its proposal.
		_reader._failure = null;
		_reader._answer = factsWithPlate();
		_importer.importDocument(document);
		assertEquals(error(document), "Proposed", parseStatus(document));
		assertEquals(payment, document.tValueByName("proposedPayment"));
	}

	public void testTheModelRefusesTheDocument() {
		_reader._answer = "{\"date\": null, \"total\": null, \"currency\": null, \"counterparty\": null, \"purpose\": null,"
			+ " \"invoiceNumber\": null, \"identifiers\": [], \"suggestedAccount\": null,"
			+ " \"problem\": \"The file is a letter, not a receipt.\"}";

		TLObject document = uploadInvoice();

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document)
			.endsWith("The assistant did not read the document, nothing is proposed: The file is a letter, not a receipt."));
		assertEquals(0, Fin.all("Transaction").size());
		assertEquals(List.of(document), query(INBOX_DOCUMENTS));
	}

	public void testAnUnusableAnswerIsNoProposal() {
		_reader._answer = "Sorry, I cannot help with that.";

		TLObject document = uploadInvoice();

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document).endsWith("The answer of the assistant is no JSON object."));
		assertEquals(0, Fin.all("Transaction").size());
	}

	public void testWithoutAiServicesTheReasonSaysSo() {
		// The importer of the application: in a test no provider service is running.
		TLObject document = new DocumentImporter().upload("rechnung-werkstatt.pdf", "application/pdf", _invoice);

		assertEquals("Failed", parseStatus(document));
		assertTrue(error(document), error(document).endsWith(
			"The assistant did not read the document, nothing is proposed: The AI services of the application are not running."));
		assertEquals(0, Fin.all("Transaction").size());
	}

	// 7. Accepting twice, importing an accepted receipt again.

	public void testAcceptedReceiptIsNotBookedTwice() {
		TLObject payment = payment(5, "-432.10", WORKSHOP, null);
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();
		Receipts.accept(document, null, false);
		assertEquals("Balanced", status(payment, "balanceStatus"));
		int calls = _reader._calls;

		String reason = refusal(() -> Receipts.accept(document, null, false));
		assertTrue(reason, reason.startsWith("The document has no open proposal"));
		assertNotNull(refusal(() -> Receipts.accept(document, null, true)));
		assertNotNull(refusal(() -> Receipts.reject(document)));

		// Importing again reads nothing and books nothing, and so does a second upload of the file.
		_importer.importDocument(document);
		assertEquals(document, _importer.upload("rechnung-kopie.pdf", "application/pdf", _invoice));
		_importer.assignAccount(document, _car);

		assertEquals(calls, _reader._calls);
		assertEquals("Parsed", parseStatus(document));
		assertEquals(payment, single(Fin.all("Transaction")));
		assertEquals(2, postings(payment).size());
		assertEquals(0.0, valueSum(payment), 0.0);
	}

	public void testReadingAgainReplacesTheProposal() {
		_reader._answer = factsWithPlate();
		TLObject document = uploadInvoice();
		assertNull(document.tValueByName("proposedPayment"));

		// The statement with the payment arrives; the user lets the assistant read again.
		TLObject payment = payment(6, "-432.10", WORKSHOP, null);
		_importer.importDocument(document);

		assertEquals(2, _reader._calls);
		assertEquals("Proposed", parseStatus(document));
		assertEquals(payment, document.tValueByName("proposedPayment"));
		assertOnlyOneSided(payment);
	}

	// 8. No identifier and no suggestion: the user chooses the account.

	public void testWithoutAccountTheUserChooses() {
		TLObject payment = payment(5, "-432.10", WORKSHOP, null);
		_reader._answer = facts("[\"ZZ-QQ 1\"]", "null");

		TLObject document = uploadInvoice();

		// The proposal is shown without account.
		assertEquals(error(document), "Proposed", parseStatus(document));
		assertNull(document.tValueByName("account"));
		assertEquals(payment, document.tValueByName("proposedPayment"));
		assertTrue(error(document), error(document).contains("; no account yet;"));
		assertTrue(note(document), note(document).contains("choose the account of the document before accepting"));

		String reason = refusal(() -> Receipts.accept(document, null, false));
		assertTrue(reason, reason.startsWith("The proposal names no account."));
		assertEquals(reason, single(queryText("document -> finImportAcceptRefusal($document, null, false)", document)));
		assertEquals("Proposed", parseStatus(document));
		assertOnlyOneSided(payment);

		// The user assigns the account: the assistant is not asked again.
		_importer.assignAccount(document, _car);
		assertEquals(1, _reader._calls);
		assertEquals("Proposed", parseStatus(document));
		assertNull(Receipts.refusal(document, null, false));

		Receipts.accept(document, null, false);
		assertEquals("Parsed", parseStatus(document));
		assertEquals("Balanced", status(payment, "balanceStatus"));
		assertEquals(_car, postings(payment).get(1).tValueByName("account"));
	}

	private static List<String> queryText(String script, Object... arguments) {
		TLModel model = ModelService.getApplicationModel();
		try {
			Object result = QueryExecutor.compile(PersistencyLayer.getKnowledgeBase(), model,
				SearchBuilder.toSearchExpression(model, ExprFormat.INSTANCE.getValue("test", script))).execute(arguments);
			return result == null ? List.of() : List.of((String) result);
		} catch (ConfigurationException ex) {
			throw new AssertionError(ex);
		}
	}

	private static String single(List<String> texts) {
		assertEquals(texts.toString(), 1, texts.size());
		return texts.get(0);
	}

	public void testSuggestedAccountIsProposedButSaysSo() {
		TLObject groceries = account("Lebensmittel", "Expense", null, null);
		_reader._answer = facts("[]", "\"lebensmittel\"");

		TLObject document = uploadInvoice();

		assertEquals(groceries, document.tValueByName("account"));
		assertTrue(note(document), note(document).contains("is a suggestion of the assistant"));
	}

	public void testIdentifiersOfTwoAccountsProposeNoAccount() {
		TLObject house = account("Haus", "Expense", null, null);
		identifier(house, "Zählernummer", "ZN 0042");
		_reader._answer = facts("[\"X-QZ4711\", \"ZN-0042\"]", "\"Auto\"");

		TLObject document = uploadInvoice();

		assertEquals("Proposed", parseStatus(document));
		assertNull(document.tValueByName("account"));
		assertTrue(note(document), note(document).contains("identifiers of 2 accounts ("));
	}

	public void testTheAccountOfTheUploadStaysWithoutIdentifier() {
		TLObject house = account("Haus", "Expense", null, null);
		_reader._answer = facts("[]", "\"Auto\"");

		TLObject document = _importer.upload("rechnung.pdf", "application/pdf", _invoice, house, true);

		assertEquals("Proposed", parseStatus(document));
		assertEquals("Receipt", status(document, "category"));
		assertEquals(house, document.tValueByName("account"));
	}

	public void testMarkedReceiptSkipsTheParserScripts() {
		DocumentImporter importer = new DocumentImporter(DocumentParser.getInstance(), () -> {
			throw new AssertionError("No parser script is tried on a receipt.");
		}, new Receipts(_reader));
		_reader._answer = factsWithPlate();

		TLObject document = importer.upload("rechnung.pdf", "application/pdf", _invoice, null, true);

		assertEquals(error(document), "Proposed", parseStatus(document));
		assertEquals(_car, document.tValueByName("account"));
		assertEquals(1, _reader._calls);
	}

	public void testAForeignCurrencyNeedsTheAmountInEur() {
		_reader._answer = factsWithPlate().replace("\"EUR\"", "\"CHF\"");

		TLObject document = uploadInvoice();

		assertEquals("Proposed", parseStatus(document));
		assertNull(document.tValueByName("receiptTotal"));
		assertTrue(note(document), note(document).contains("states its total in CHF (432.1)"));
		String reason = refusal(() -> Receipts.accept(document, null, false));
		assertTrue(reason, reason.startsWith("The proposal states no total in EUR."));
		assertEquals(0, Fin.all("Transaction").size());

		// The user corrects the proposal, then it is booked as corrected.
		try (Transaction tx = begin()) {
			document.tUpdateByName("receiptTotal", Double.valueOf(451.20));
			tx.commit();
		}
		Receipts.accept(document, null, false);
		assertEquals(451.20, number(single(postings(single(PostingSources.transactionsOf(document)))), "value"), 0.0);
	}

	public static Test suite() {
		return suite(TestReceipts.class);
	}
}
