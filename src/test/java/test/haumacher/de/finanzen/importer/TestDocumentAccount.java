/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialBuySettlement;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialPayPalCsv;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingOrder;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * Acceptance test of the account of a document: the upload in the view of an account, documents
 * that do not name their account (the PayPal export), the identifier an account gets from its first
 * document, the identifiers without account and the accounts created from them; and of the rules
 * for transactions that are incomplete by design and for the type of category accounts. All values
 * are invented.
 *
 * <p>
 * The test starts the knowledge base and the model service and imports generated PDFs and CSV
 * exports through the parser scripts, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestDocumentAccount extends AbstractFinanzenTest {

	private static final String NOT_NAMED = "The document does not name its account. Upload it in the view of the "
		+ "account it belongs to, or assign an account to the document, and run the import again.";

	/** One file: a generated PDF carries its creation time, so every generation has other bytes. */
	private static final byte[] SINGLE_ORDER = ArtificialBuySettlement.SINGLE_ORDER.toPdf();

	private static final String SETTLEMENT_IBAN = "DE00123456789012345678";

	private DocumentImporter _importer;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_importer = new DocumentImporter();
	}

	private static TLObject document(String name, TLObject account) {
		try (Transaction tx = begin()) {
			TLObject document = Fin.create("Document");
			document.tUpdateByName("fileName", name);
			document.tUpdateByName("uploadedAt", new Date());
			document.tUpdateByName("contentHash", name);
			document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Pending"));
			document.tUpdateByName("account", account);
			tx.commit();
			return document;
		}
	}

	private static ParseResult result(ProposedTransaction... transactions) {
		return new ParseResult("TEST:Manual", "sha256:test", Map.of(), List.of(transactions), List.of(), List.of());
	}

	private static ProposedPosting posting(AccountRef account, String value) {
		return new ProposedPosting(account, new BigDecimal(value), new BigDecimal(value), null);
	}

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	private static String note(TLObject document) {
		return (String) document.tValueByName("importNote");
	}

	private static void assertParsed(TLObject document) {
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertNull(error(document));
	}

	private static void assertFailed(String reason, TLObject document) {
		assertEquals(error(document), "Failed", status(document, "parseStatus"));
		assertEquals(reason, error(document));
	}

	private static TLObject single(List<TLObject> objects) {
		assertEquals(objects.toString(), 1, objects.size());
		return objects.get(0);
	}

	/** The identifiers of an account as <code>kind:value</code>. */
	private static List<String> identifiers(TLObject account) {
		return Fin.list(account, "identifiers").stream()
			.map(i -> status(i, "kind") + ":" + i.tValueByName("value")).toList();
	}

	private static List<TLObject> missing(TLObject document) {
		return new ArrayList<>(Fin.list(document, "missingIdentifiers"));
	}

	private static TLObject categoryAccount(String category) {
		return single(Fin.all("Account").stream()
			.filter(a -> identifiers(a).contains("Category:" + category)).toList());
	}

	private static double valueSum(TLObject transaction) {
		BigDecimal sum = BigDecimal.ZERO;
		for (TLObject posting : postings(transaction)) {
			sum = sum.add(BigDecimal.valueOf(number(posting, "value")));
		}
		return sum.doubleValue();
	}

	// Incomplete by design, category accounts.

	public void testIncompleteProposalIsBookedUnbalanced() {
		TLObject wallet = account("Wallet", "Asset", null, null);
		TLObject document = document("lines", wallet);
		AccountRef own = new AccountRef.DocumentAccount();
		ProposedTransaction withFee = new ProposedTransaction(LocalDate.of(2033, 1, 15), null, "Payment received",
			List.of(posting(own, "97.51"), posting(new AccountRef.Category("fee", "Entgelt"), "2.49")), true);

		_importer.book(document, result(withFee));

		assertParsed(document);
		TLObject transaction = single(Fin.all("Transaction"));
		assertEquals(2, postings(transaction).size());
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		assertEquals(100.0, valueSum(transaction), 0.0);
		assertSame(wallet, postings(transaction).get(0).tValueByName("account"));
		assertEquals("Entgelt", postings(transaction).get(1).tValueByName("memo"));
	}

	public void testUnbalancedProposalThatIsNotIncompleteIsInconsistent() {
		TLObject wallet = account("Wallet", "Asset", null, null);
		TLObject document = document("lines", wallet);
		AccountRef own = new AccountRef.DocumentAccount();
		ProposedTransaction unmarked = new ProposedTransaction(LocalDate.of(2033, 1, 15), null, "Payment received",
			List.of(posting(own, "97.51"), posting(new AccountRef.Category("fee", "Entgelt"), "2.49")));
		// A single posting counts as incomplete without the mark: the scripts written before it.
		ProposedTransaction single = new ProposedTransaction(LocalDate.of(2033, 1, 16), null, "Line",
			List.of(posting(own, "-5")));

		_importer.book(document, result(single, unmarked));

		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertEquals("Transaction 2 (Payment received) is not balanced: the values of its 2 postings sum up to "
			+ "100.00 instead of 0.", error(document));
		assertEquals(0, Fin.all("Transaction").size());

		_importer.book(document, result(single));
		assertParsed(document);
		assertEquals("Unbalanced", status(single(Fin.all("Transaction")), "balanceStatus"));
	}

	public void testTypeOfCategoryAccounts() {
		TLObject wallet = account("Wallet", "Asset", null, null);
		TLObject document = document("lines", wallet);
		AccountRef own = new AccountRef.DocumentAccount();
		LocalDate day = LocalDate.of(2033, 1, 15);

		_importer.book(document, result(
			// The script states the type.
			new ProposedTransaction(day, null, "stated", List.of(posting(own, "-1"),
				posting(new AccountRef.Category("cashback", null, "Income"), "1"))),
			new ProposedTransaction(day, null, "stated", List.of(posting(own, "-1"),
				posting(new AccountRef.Category("loan", null, "Liability"), "1"))),
			// By the sign of the first posting: paid is an expense, received an income.
			new ProposedTransaction(day, null, "paid", List.of(posting(own, "-7"),
				posting(new AccountRef.Category("groceries", null), "7"))),
			new ProposedTransaction(day, null, "received", List.of(posting(own, "7"),
				posting(new AccountRef.Category("refunds", null), "-7"))),
			// The second posting on the account does not change it.
			new ProposedTransaction(day, null, "returned", List.of(posting(own, "2"),
				posting(new AccountRef.Category("groceries", null), "-2"))),
			// A name that says it wins over the sign: a discount on a fee, a correction of interest.
			new ProposedTransaction(day, null, "discount", List.of(posting(own, "3"),
				posting(new AccountRef.Category("fee", "Rabatt"), "-3"))),
			new ProposedTransaction(day, null, "correction", List.of(posting(own, "-3"),
				posting(new AccountRef.Category("interest", null), "3")))));

		assertParsed(document);
		assertEquals("Income", status(categoryAccount("cashback"), "accountType"));
		assertEquals("Liability", status(categoryAccount("loan"), "accountType"));
		assertEquals("Expense", status(categoryAccount("groceries"), "accountType"));
		assertEquals("Income", status(categoryAccount("refunds"), "accountType"));
		assertEquals("Expense", status(categoryAccount("fee"), "accountType"));
		assertEquals("Income", status(categoryAccount("interest"), "accountType"));
		assertEquals(2, Fin.referers(categoryAccount("groceries"), "Posting", "account").size());
	}

	// A document that does not name its account.

	public void testDocumentWithoutAccountNeedsOne() {
		TLObject wallet = account("Wallet", "Asset", null, null);
		ProposedTransaction line = new ProposedTransaction(LocalDate.of(2033, 1, 16), null, "Line",
			List.of(posting(new AccountRef.DocumentAccount(), "-5")));
		TLObject document = document("lines", null);

		_importer.book(document, result(line));

		assertFailed(NOT_NAMED, document);
		assertEquals(0, Fin.all("Transaction").size());
		assertEquals("No identifier is missing: the document names none.", 0, missing(document).size());

		// The user assigns the account.
		try (Transaction tx = begin()) {
			document.tUpdateByName("account", wallet);
			tx.commit();
		}
		_importer.book(document, result(line));

		assertParsed(document);
		assertSame(wallet, single(postings(single(Fin.all("Transaction")))).tValueByName("account"));
		assertNull(note(document));
		assertEquals("The account gets no identifier.", List.of(), identifiers(wallet));
	}

	// The PayPal export.

	private TLObject posting(TLObject account, String reference) {
		return single(Fin.referers(account, "Posting", "account").stream()
			.filter(p -> reference.equals(p.tValueByName("reference"))).map(p -> (TLObject) p).toList());
	}

	public void testPayPalExportUploadedIntoItsAccount() {
		TLObject paypal = account("PayPal", "Asset", null, null);

		TLObject document = _importer.upload("Download.CSV", "text/csv", ArtificialPayPalCsv.EXPORT.toBytes(), paypal);

		assertParsed(document);
		assertEquals(ArtificialPayPalCsv.TYPE, document.tValueByName("documentType"));
		assertSame(paypal, document.tValueByName("account"));
		assertNull(note(document));
		assertEquals(4, Fin.all("Transaction").size());
		assertEquals(4, Fin.referers(paypal, "Posting", "account").size());
		assertEquals(List.of(), identifiers(paypal));

		// Every column of a line is an attribute of the posting.
		TLObject purchase = posting(paypal, "1AA00000TEST00001");
		assertEquals(-59.9, number(purchase, "amount"), 0.0);
		assertEquals(-59.9, number(purchase, "value"), 0.0);
		assertEquals(-59.9, number(purchase, "statedBalance"), 0.0);
		assertEquals(LocalDate.of(2032, 5, 3), Fin.day((Date) purchase.tValueByName("bookingDate")));
		assertEquals(Fin.dateTime(LocalDateTime.of(2032, 5, 3, 10, 15, 0)), purchase.tValueByName("executionTime"));
		assertEquals("Erfundener Versand GmbH", purchase.tValueByName("counterparty"));
		assertEquals("shop@beispiel.test", purchase.tValueByName("counterpartyEmail"));
		assertEquals("PayPal Express-Zahlung", purchase.tValueByName("bookingText"));
		assertEquals("R-1001", purchase.tValueByName("invoiceNumber"));
		assertEquals("Versand- und Bearbeitungsgebühr: 4,90", purchase.tValueByName("purpose"));
		assertNull(purchase.tValueByName("relatedReference"));
		// The key is the transaction code.
		assertEquals("PayPal:1AA00000TEST00001", sourceKey(purchase));
		assertEquals(1, sourceLine(purchase));
		assertSame(document, sourceDocument(purchase));
		assertEquals("Unbalanced", status(purchase.tContainer(), "balanceStatus"));
		assertEquals("Erfundener Versand GmbH", purchase.tContainer().tValueByName("description"));

		// The funding of the same second follows the purchase in the ledger.
		TLObject funding = posting(paypal, "1AA00000TEST00002");
		assertEquals("7890", funding.tValueByName("counterpartyAccount"));
		assertEquals("Artificial Test Bank", funding.tValueByName("purpose"));
		assertEquals("1AA00000TEST00001", funding.tValueByName("relatedReference"));
		assertEquals(0.0, number(funding, "statedBalance"), 0.0);
		assertEquals("Transfer", status(funding.tContainer(), "kind"));
		List<TLObject> ledger = PostingOrder.sorted(Fin.referers(paypal, "Posting", "account"));
		assertEquals(List.of(purchase, funding), ledger.subList(0, 2));

		// The fee is a posting of its own on the category account; the gross amount stays open.
		TLObject received = posting(paypal, "1AA00000TEST00003");
		assertEquals(97.51, number(received, "value"), 0.0);
		List<TLObject> parts = postings(received.tContainer());
		assertEquals(2, parts.size());
		TLObject fee = parts.get(1);
		assertSame(categoryAccount("fee"), fee.tValueByName("account"));
		assertEquals("Expense", status(categoryAccount("fee"), "accountType"));
		assertEquals(2.49, number(fee, "value"), 0.0);
		assertEquals("Entgelt", fee.tValueByName("memo"));
		assertEquals("Unbalanced", status(received.tContainer(), "balanceStatus"));
		assertEquals(100.0, valueSum(received.tContainer()), 0.0);

		// The account follows the stated balance.
		assertEquals(117.51, Fin.referers(paypal, "Posting", "account").stream().mapToDouble(p -> number(p, "value")).sum(),
			0.001);

		// An overlapping second export adds its new line only.
		TLObject later = _importer.upload("Later.CSV", "text/csv",
			ArtificialPayPalCsv.LATER_EXPORT.descending().toBytes(), paypal);
		assertParsed(later);
		assertEquals(5, Fin.all("Transaction").size());
		assertEquals(5, Fin.referers(paypal, "Posting", "account").size());
		assertEquals(3, PostingSources.transactionsOf(later).size());
		assertEquals(List.of(document, later), sourceDocuments(received));
		assertEquals(2, postings(received.tContainer()).size());
		assertSame(later, sourceDocument(posting(paypal, "1AA00000TEST00005")));
		assertEquals(100.0, Fin.referers(paypal, "Posting", "account").stream().mapToDouble(p -> number(p, "value")).sum(),
			0.001);

		// Importing again changes nothing.
		_importer.importDocument(document);
		_importer.importDocument(later);
		assertParsed(document);
		assertParsed(later);
		assertEquals(5, Fin.all("Transaction").size());
		assertEquals(6, Fin.all("Posting").size());
	}

	public void testPayPalExportWithoutAccountIsAssigned() {
		TLObject document = _importer.upload("Download.CSV", "text/csv", ArtificialPayPalCsv.EXPORT.toBytes());

		assertFailed(NOT_NAMED, document);
		assertEquals(ArtificialPayPalCsv.TYPE, document.tValueByName("documentType"));
		assertEquals(0, Fin.all("Transaction").size());
		assertEquals(0, Fin.all("Account").size());

		TLObject paypal = account("PayPal", "Asset", null, null);
		_importer.assignAccount(document, paypal);

		assertParsed(document);
		assertEquals(4, Fin.referers(paypal, "Posting", "account").size());
	}

	/** Uploading a file again in the view of an account is the assignment of a document without one. */
	public void testUploadAgainIntoAnAccountAssignsIt() {
		byte[] content = ArtificialPayPalCsv.EXPORT.toBytes();
		TLObject document = _importer.upload("Download.CSV", "text/csv", content);
		assertFailed(NOT_NAMED, document);
		TLObject paypal = account("PayPal", "Asset", null, null);

		assertSame(document, _importer.upload("Download.CSV", "text/csv", content, paypal));

		assertParsed(document);
		assertSame(paypal, document.tValueByName("account"));
		assertEquals(1, Fin.all("Document").size());

		// Uploading it into another account does not move it.
		TLObject other = account("Other", "Asset", null, null);
		assertSame(document, _importer.upload("Download.CSV", "text/csv", content, other));
		assertSame(paypal, document.tValueByName("account"));
		assertEquals(0, Fin.referers(other, "Posting", "account").size());
	}

	public void testPayPalExportWithABrokenBalanceIsNotBooked() {
		TLObject paypal = account("PayPal", "Asset", null, null);

		TLObject document = _importer.upload("Download.CSV", "text/csv", ArtificialPayPalCsv.EXPORT
			.with(2, ArtificialPayPalCsv.RECEIVED.withBalance("99,51")).toBytes(), paypal);

		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertTrue(error(document), error(document).startsWith("Check failed: running balance: 07.05.2032 18:02:11: "));
		assertEquals(0, Fin.all("Transaction").size());
	}

	/** The detection finds the script of each export among all scripts. */
	public void testDetectionKeepsTheExportsApart() {
		account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);
		TLObject paypal = account("PayPal", "Asset", null, null);

		assertEquals("ING:Umsatzanzeige", _importer
			.upload("old.csv", "text/csv", ArtificialAccountCsv.EXPORT.toBytes()).tValueByName("documentType"));
		assertEquals("ING:Umsatzanzeige", _importer
			.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.LATER_EXPORT.toBytes()).tValueByName("documentType"));
		assertEquals(ArtificialPayPalCsv.TYPE, _importer
			.upload("paypal.csv", "text/csv", ArtificialPayPalCsv.EXPORT.toBytes(), paypal).tValueByName("documentType"));
	}

	// A document that names its account, uploaded into an account.

	public void testStatementUploadedIntoAnAccountWithoutIdentifier() {
		TLObject giro = account("Giro", "Asset", null, null);

		TLObject document =
			_importer.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes(), giro);

		assertParsed(document);
		assertEquals(List.of("IBAN:" + ArtificialAccountCsv.IBAN), identifiers(giro));
		assertEquals("The IBAN " + ArtificialAccountCsv.IBAN + " of the document was added to the account \"Giro\".",
			note(document));
		assertEquals(5, Fin.referers(giro, "Posting", "account").size());
		assertSame(giro, document.tValueByName("account"));
		assertEquals(0, missing(document).size());

		// The next import finds the account by its identifier: nothing to say.
		_importer.importDocument(document);
		assertParsed(document);
		assertNull(note(document));
		assertEquals(1, identifiers(giro).size());

		// The same identifier again, uploaded there or anywhere.
		assertNull(note(_importer.upload("later.csv", "text/csv", ArtificialIbanAccountCsv.LATER_EXPORT.toBytes(), giro)));
		assertEquals(1, Fin.all("Account").size());
	}

	/** A statement uploaded on the documents page gets the account it names. */
	public void testStatementGetsTheAccountItNames() {
		TLObject giro = account("Giro", "Asset", "IBAN", ArtificialIbanAccountCsv.PRINTED_IBAN);

		TLObject document = _importer.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes());

		assertParsed(document);
		assertSame(giro, document.tValueByName("account"));
		assertNull(note(document));
	}

	public void testStatementOfAnotherAccount() {
		account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);
		TLObject savings = account("Savings", "Asset", null, null);

		TLObject document =
			_importer.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes(), savings);

		assertFailed("The document names the IBAN " + ArtificialAccountCsv.IBAN + " of the account \"Giro\", but it "
			+ "belongs to the account \"Savings\" (it was uploaded there, or that account was assigned to it). Nothing "
			+ "was booked. Assign the account \"Giro\" to the document, or correct the identifiers of the accounts, and "
			+ "run the import again.", document);
		assertEquals(0, Fin.all("Transaction").size());
		assertEquals(List.of(), identifiers(savings));
		assertNull(note(document));
		assertEquals(0, missing(document).size());
	}

	public void testAccountHasAnotherIdentifierOfThatKind() {
		TLObject savings = account("Savings", "Asset", "IBAN", "DE57 5001 0517 0000 0000 42");

		TLObject document =
			_importer.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes(), savings);

		assertFailed("The document names the IBAN " + ArtificialAccountCsv.IBAN + ", but the account \"Savings\" it "
			+ "belongs to has the IBAN DE57500105170000000042. Nothing was booked. Assign the right account to the "
			+ "document, or add the identifier to the account if it has both, and run the import again.", document);
		assertEquals(0, Fin.all("Transaction").size());
		assertEquals(1, identifiers(savings).size());
		assertEquals(0, missing(document).size());
	}

	/** A settlement uploaded into a depot: the depot gets its number, the settlement account is missing. */
	public void testSettlementUploadedIntoADepot() {
		TLObject depot = account("Depot", "Asset", null, null);

		TLObject document = _importer.upload("order.pdf", "application/pdf", SINGLE_ORDER, depot);

		assertFailed("Unknown bank account: no account has an identifier of kind IBAN with the value "
			+ SETTLEMENT_IBAN + ". Create the account (or add this identifier to the existing account) and run the "
			+ "import again.", document);
		assertEquals(List.of("DepotNumber:" + DEPOT), identifiers(depot));
		assertEquals("The DepotNumber " + DEPOT + " of the document was added to the account \"Depot\".",
			note(document));
		assertEquals(0, Fin.all("Transaction").size());
		TLObject missing = single(missing(document));
		assertEquals("IBAN", status(missing, "kind"));
		assertEquals(SETTLEMENT_IBAN, missing.tValueByName("value"));
		assertEquals("OtherAccount", status(missing, "role"));
		assertEquals("Asset", status(missing, "accountType"));

		// The settlement account is created by hand: the import books.
		account("Giro", "Asset", "IBAN", SETTLEMENT_IBAN);
		_importer.importDocument(document);
		assertParsed(document);
		assertEquals(0, missing(document).size());
		assertEquals(0, Fin.all("MissingIdentifier").size());
		assertEquals(3, postings(single(Fin.all("Transaction"))).size());
	}

	/** A settlement belongs to its depot: the bank account it is paid from does not get a depot number. */
	public void testSettlementUploadedIntoTheBankAccount() {
		TLObject giro = account("Giro", "Asset", "IBAN", SETTLEMENT_IBAN);

		TLObject document = _importer.upload("order.pdf", "application/pdf", SINGLE_ORDER, giro);

		assertFailed("The document names the DepotNumber " + DEPOT + ", but the account \"Giro\" it belongs to is a "
			+ "bank account (it has an IBAN). Nothing was booked. Upload the document in the view of the depot it "
			+ "belongs to, or assign that account to it.", document);
		assertEquals(1, identifiers(giro).size());
		assertEquals(0, Fin.all("Transaction").size());
	}

	/** The position of a depot stands for its depot. */
	public void testSettlementUploadedIntoAPositionOfItsDepot() {
		TLObject depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		account("Giro", "Asset", "IBAN", SETTLEMENT_IBAN);
		assertParsed(_importer.upload("order.pdf", "application/pdf", SINGLE_ORDER));
		TLObject position = single(new ArrayList<>(Fin.referers(depot, "Account", "parent")));

		TLObject plan = _importer.upload("plan.pdf", "application/pdf", ArtificialBuySettlement.SAVINGS_PLAN.toPdf(),
			position);

		assertParsed(plan);
		assertSame(position, plan.tValueByName("account"));
	}

	// Accounts from a document.

	public void testCreateAccountsFromDocument() {
		TLObject document = _importer.upload("order.pdf", "application/pdf", SINGLE_ORDER);

		assertEquals("Failed", status(document, "parseStatus"));
		assertEquals(0, Fin.all("Account").size());
		List<TLObject> missing = missing(document);
		assertEquals(2, missing.size());
		assertEquals("DepotNumber", status(missing.get(0), "kind"));
		assertEquals(DEPOT, missing.get(0).tValueByName("value"));
		assertEquals("DocumentAccount", status(missing.get(0), "role"));
		assertEquals("Depot …7890", missing.get(0).tValueByName("name"));
		assertEquals("IBAN", status(missing.get(1), "kind"));
		assertEquals(SETTLEMENT_IBAN, missing.get(1).tValueByName("value"));
		assertEquals("OtherAccount", status(missing.get(1), "role"));
		assertEquals("Account …5678", missing.get(1).tValueByName("name"));
		assertNull(missing.get(1).tValueByName("institution"));

		// Importing again without doing anything (the dialog was cancelled) creates nothing.
		_importer.importDocument(document);
		assertEquals(0, Fin.all("Account").size());
		assertEquals(2, missing(document).size());
		assertEquals(2, Fin.all("MissingIdentifier").size());

		// The user corrects a name and confirms.
		try (Transaction tx = begin()) {
			missing(document).get(1).tUpdateByName("name", "Verrechnungskonto");
			tx.commit();
		}
		List<TLObject> created = _importer.createAccounts(document);

		assertParsed(document);
		assertEquals(2, created.size());
		TLObject depot = created.get(0);
		TLObject giro = created.get(1);
		assertEquals("Depot …7890", depot.tValueByName("name"));
		assertEquals("Asset", status(depot, "accountType"));
		assertEquals(List.of("DepotNumber:" + DEPOT), identifiers(depot));
		assertEquals("Verrechnungskonto", giro.tValueByName("name"));
		assertEquals(List.of("IBAN:" + SETTLEMENT_IBAN), identifiers(giro));
		assertEquals(0, Fin.all("MissingIdentifier").size());
		assertSame(depot, document.tValueByName("account"));
		// The two accounts and the position of the security.
		assertEquals(3, Fin.all("Account").stream().filter(a -> !identifiers(a).contains("Category:fee")).count());
		TLObject transaction = single(Fin.all("Transaction"));
		assertEquals(3, postings(transaction).size());
		assertEquals(0.0, valueSum(transaction), 0.0);
		assertEquals("Balanced", status(transaction, "balanceStatus"));
	}

	public void testIdentifierThatExistsMeanwhileIsNotCreatedTwice() {
		TLObject document = _importer.upload("order.pdf", "application/pdf", SINGLE_ORDER);
		assertEquals(2, missing(document).size());
		// Someone creates the bank account while the dialog is open, with the IBAN as printed.
		TLObject giro = account("Giro", "Asset", "IBAN", "DE00 1234 5678 9012 3456 78");

		List<TLObject> created = _importer.createAccounts(document);

		assertParsed(document);
		assertEquals(1, created.size());
		assertEquals(List.of("DepotNumber:" + DEPOT), identifiers(created.get(0)));
		assertEquals(1, identifiers(giro).size());
		assertEquals(3, Fin.all("Account").stream().filter(a -> !identifiers(a).contains("Category:fee")).count());
	}

	/** The identifier is given to an account that exists instead of creating one. */
	public void testAssignMissingIdentifierToAnExistingAccount() {
		TLObject giro = account("Giro", "Asset", "AccountNumber", "5678");
		TLObject depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		TLObject document = _importer.upload("order.pdf", "application/pdf", SINGLE_ORDER);
		TLObject missing = single(missing(document));
		// The settlement account at the institution of the depot is proposed, but there is none.
		assertNull(missing.tValueByName("institution"));
		try (Transaction tx = begin()) {
			missing.tUpdateByName("existingAccount", giro);
			tx.commit();
		}

		List<TLObject> created = _importer.createAccounts(document);

		assertParsed(document);
		assertEquals(0, created.size());
		assertEquals(List.of("AccountNumber:5678", "IBAN:" + SETTLEMENT_IBAN), identifiers(giro));
		assertSame(depot, document.tValueByName("account"));
	}

	/** A statement states the name of its account and its bank: both are proposed. */
	public void testProposalFromAStatement() {
		TLObject bank;
		try (Transaction tx = begin()) {
			bank = Fin.create("Institution");
			bank.tUpdateByName("name", "ARTIFICIAL test bank");
			tx.commit();
		}

		TLObject document = _importer.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes());

		assertEquals("Failed", status(document, "parseStatus"));
		TLObject missing = single(missing(document));
		assertEquals("IBAN", status(missing, "kind"));
		assertEquals(ArtificialAccountCsv.IBAN, missing.tValueByName("value"));
		assertEquals("DocumentAccount", status(missing, "role"));
		assertEquals("Testkonto", missing.tValueByName("name"));
		assertSame("The institution is found by its name, whatever the case.", bank, missing.tValueByName("institution"));
		assertNull(missing.tValueByName("institutionName"));

		TLObject giro = single(_importer.createAccounts(document));
		assertParsed(document);
		assertEquals("Testkonto", giro.tValueByName("name"));
		assertSame(bank, giro.tValueByName("institution"));
		assertEquals(5, Fin.referers(giro, "Posting", "account").size());
		assertEquals(1, Fin.all("Institution").size());
	}

	/** Without an institution of that name, the name is proposed and the institution created with the account. */
	public void testInstitutionFromAStatement() {
		TLObject document = _importer.upload("new.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes());

		TLObject missing = single(missing(document));
		assertNull(missing.tValueByName("institution"));
		assertEquals("Artificial Test Bank", missing.tValueByName("institutionName"));

		TLObject giro = single(_importer.createAccounts(document));
		TLObject bank = single(Fin.all("Institution"));
		assertEquals("Artificial Test Bank", bank.tValueByName("name"));
		assertSame(bank, giro.tValueByName("institution"));
		assertParsed(document);
	}

	public static Test suite() {
		return suite(TestDocumentAccount.class);
	}
}
