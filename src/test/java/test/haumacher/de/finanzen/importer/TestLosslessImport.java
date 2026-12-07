/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv.Row;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv.Line;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingOrder;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * Acceptance test of the lossless import: a line of a statement belongs to the posting on its
 * account, with every column in an attribute of that posting; the same line is booked once and its
 * bank attributes are refreshed; the balance a statement states per line is compared with the
 * books. All values are invented.
 *
 * <p>
 * The test starts the knowledge base and the model service and imports generated statements through
 * the parser script, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestLosslessImport extends AbstractFinanzenTest {

	/** A purpose of several lines with inner spacing. */
	private static final Row LINES = new Row("15.09.2031", "16.09.2031", "Erfundener  Verein e.V.", "Lastschrift",
		"Beitrag 2031\nMitglied   Nr. 4711\n  Danke", "-12,34");

	/** The lines of {@link ArtificialAccountCsv#EXPORT} and {@link #LINES} as the newest one. */
	private static final List<Row> ROWS = rows();

	private static final ArtificialAccountCsv OLD_LAYOUT = ArtificialAccountCsv.EXPORT.withRows(ROWS);

	private static final ArtificialIbanAccountCsv NEW_LAYOUT =
		ArtificialIbanAccountCsv.descending("18.12.2031 00:20", "23.03.2031 - 18.12.2031", "-861,96", ROWS);

	/** A second account at the bank of the fixtures: account 42. */
	private static final String OTHER_IBAN = "DE57 5001 0517 0000 0000 42";

	private DocumentImporter _importer;

	private TLObject _giro;

	private static List<Row> rows() {
		List<Row> rows = new ArrayList<>(ArtificialAccountCsv.EXPORT.rows());
		rows.add(0, LINES);
		return rows;
	}

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_importer = new DocumentImporter();
		_giro = account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);
	}

	private TLObject upload(String name, byte[] content) {
		return _importer.upload(name, "text/csv", content);
	}

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	private static void assertParsed(TLObject document) {
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertNull(error(document));
	}

	private static LocalDate day(String german) {
		return LocalDate.of(Integer.parseInt(german.substring(6)), Integer.parseInt(german.substring(3, 5)),
			Integer.parseInt(german.substring(0, 2)));
	}

	private static double german(String number) {
		return Double.parseDouble(number.replace(".", "").replace(',', '.'));
	}

	private static String cell(String text) {
		return text.isEmpty() ? null : text;
	}

	private static LocalDate date(TLObject object, String attribute) {
		return Fin.day((Date) object.tValueByName(attribute));
	}

	/** The posting of the given line on the given account: the line is identified by its columns. */
	private static TLObject posting(TLObject account, Row row) {
		List<TLObject> found = new ArrayList<>();
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			if (day(row.booking()).equals(date(posting, "bookingDate"))
				&& german(row.amount()) == number(posting, "amount")) {
				found.add(posting);
			}
		}
		assertEquals(row.toString(), 1, found.size());
		return found.get(0);
	}

	private static List<TLObject> transactionsOf(TLObject document) {
		Set<TLObject> result = new LinkedHashSet<>();
		for (TLObject posting : Fin.referers(document, "Posting", "sourceDocument")) {
			result.add(posting.tContainer());
		}
		return List.copyOf(result);
	}

	/**
	 * Every column the layouts share is found verbatim in the named attribute of the posting, and
	 * the description is the title made of them.
	 */
	private static void assertLine(TLObject account, Row row, TLObject document) {
		TLObject posting = posting(account, row);
		assertEquals(day(row.booking()), date(posting, "bookingDate"));
		assertEquals(day(row.valueDate()), date(posting, "valueDate"));
		assertEquals(cell(row.counterparty()), posting.tValueByName("counterparty"));
		assertEquals(cell(row.bookingText()), posting.tValueByName("bookingText"));
		assertEquals(cell(row.purpose()), posting.tValueByName("purpose"));
		assertEquals(german(row.amount()), number(posting, "amount"), 0.0);
		assertEquals(german(row.amount()), number(posting, "value"), 0.0);
		assertNull("The memo is a text of the user.", posting.tValueByName("memo"));
		assertSame(document, posting.tValueByName("sourceDocument"));
		assertTrue(((String) posting.tValueByName("sourceLineHash")).matches("[0-9a-f]{64}"));
		// The position in the document: 1 is its oldest line, the file lists the newest first.
		assertEquals(ROWS.size() - ROWS.indexOf(row), ((Number) posting.tValueByName("sourceLine")).intValue());

		TLObject transaction = posting.tContainer();
		assertEquals(1, postings(transaction).size());
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		assertEquals(day(row.booking()), date(transaction, "executedAt"));
		// Nothing of the line is in the description only: it is made of two columns.
		String title = String.join(": ", List.of(row.counterparty(), row.purpose().replaceAll("\\s+", " ")).stream()
			.filter(text -> !text.isEmpty()).toList());
		assertEquals(title, transaction.tValueByName("description"));
	}

	// Lossless.

	public void testEveryColumnOfTheOldLayoutIsAPostingAttribute() {
		TLObject document = upload("old.csv", OLD_LAYOUT.toBytes());

		assertEquals(error(document), "Inconsistent", status(document, "parseStatus"));
		// The head of the fixture states the balance without the added line.
		assertEquals("Balance of \"Giro\" on 2031-12-18: postings sum to -861.96 (-861.96 of it from this document), "
			+ "the bank states -849.62; difference 12.34.", error(document));
		assertEquals(ROWS.size(), Fin.all("Posting").size());
		for (Row row : ROWS) {
			assertLine(_giro, row, document);
			TLObject posting = posting(_giro, row);
			assertNull(posting.tValueByName("reference"));
			assertNull(posting.tValueByName("statedBalance"));
		}
		TLObject lines = posting(_giro, LINES);
		assertEquals("Beitrag 2031\nMitglied   Nr. 4711\n  Danke", lines.tValueByName("purpose"));
		assertEquals("Erfundener  Verein e.V.", lines.tValueByName("counterparty"));
		assertEquals("Erfundener  Verein e.V.: Beitrag 2031 Mitglied Nr. 4711 Danke",
			lines.tContainer().tValueByName("description"));
		assertEquals("DirectDebit", status(lines.tContainer(), "kind"));
		assertEquals(ArtificialAccountCsv.CARD.purpose(), posting(_giro, ArtificialAccountCsv.CARD).tValueByName("purpose"));
	}

	public void testEveryColumnOfTheNewLayoutIsAPostingAttribute() {
		TLObject document = upload("new.csv", NEW_LAYOUT.toBytes());

		// The balance of every line follows from the postings: nothing to report.
		assertParsed(document);
		assertEquals(ROWS.size(), Fin.all("Posting").size());
		assertEquals(ROWS.size(), transactionsOf(document).size());
		int references = 0;
		for (Line line : NEW_LAYOUT.lines()) {
			assertLine(_giro, line.row(), document);
			TLObject posting = posting(_giro, line.row());
			assertEquals(cell(line.reference()), posting.tValueByName("reference"));
			assertEquals(german(line.runningBalance()), number(posting, "statedBalance"), 0.0);
			references += posting.tValueByName("reference") == null ? 0 : 1;
		}
		assertEquals(2, references);
		assertEquals("Beitrag 2031\nMitglied   Nr. 4711\n  Danke", posting(_giro, LINES).tValueByName("purpose"));
	}

	// The same line again.

	private void assertMerged(TLObject first) {
		assertEquals("One posting per line.", ROWS.size(), Fin.all("Posting").size());
		assertEquals(ROWS.size(), Fin.all("Transaction").size());
		for (Line line : NEW_LAYOUT.lines()) {
			TLObject posting = posting(_giro, line.row());
			assertEquals(cell(line.reference()), posting.tValueByName("reference"));
			assertEquals(german(line.runningBalance()), number(posting, "statedBalance"), 0.0);
			assertSame("A posting names the document it was booked from first.", first,
				posting.tValueByName("sourceDocument"));
			assertEquals("The position belongs to that document.", ROWS.size() - ROWS.indexOf(line.row()),
				((Number) posting.tValueByName("sourceLine")).intValue());
		}
	}

	public void testOldThenNewLayout() {
		TLObject old = upload("old.csv", OLD_LAYOUT.toBytes());
		assertNull(posting(_giro, LINES).tValueByName("statedBalance"));

		TLObject other = upload("new.csv", NEW_LAYOUT.toBytes());

		assertParsed(other);
		assertMerged(old);
		assertEquals("The lines are those of the first document.", List.of(), transactionsOf(other));
		assertEquals(ROWS.size(), transactionsOf(old).size());
	}

	public void testNewThenOldLayout() {
		TLObject first = upload("new.csv", NEW_LAYOUT.toBytes());

		TLObject old = upload("old.csv", OLD_LAYOUT.toBytes());

		// The layout that states less takes nothing away.
		assertMerged(first);
		assertEquals(List.of(), transactionsOf(old));
		_importer.importDocument(old);
		_importer.importDocument(first);
		assertMerged(first);
		assertParsed(first);
	}

	/**
	 * A transfer between two own accounts, imported from the statements of both: two one-sided
	 * transactions for now, each posting with what its own statement says.
	 */
	public void testTransferBetweenOwnAccounts() {
		TLObject savings = account("Savings", "Asset", "IBAN", OTHER_IBAN);
		Row debit = new Row("03.03.2032", "03.03.2032", "Erika Mustermann", "Überweisung", "Umbuchung  Sparen", "-100");
		Row credit = new Row("03.03.2032", "04.03.2032", "Mustermann, Erika", "Gutschrift", "Umbuchung Sparen", "100");

		TLObject from = upload("giro.csv", ArtificialIbanAccountCsv
			.descending("05.03.2032 08:00", "01.03.2032 - 05.03.2032", "-100", List.of(debit)).toBytes());
		TLObject to = upload("savings.csv", ArtificialIbanAccountCsv
			.descending("05.03.2032 09:00", "01.03.2032 - 05.03.2032", "100", List.of(credit)).withIban(OTHER_IBAN)
			.toBytes());

		assertParsed(from);
		assertParsed(to);
		assertEquals(2, Fin.all("Transaction").size());
		TLObject out = posting(_giro, debit);
		TLObject in = posting(savings, credit);
		assertNotSame(out.tContainer(), in.tContainer());
		assertEquals(1, postings(out.tContainer()).size());
		assertEquals(1, postings(in.tContainer()).size());

		assertEquals("Erika Mustermann", out.tValueByName("counterparty"));
		assertEquals("Umbuchung  Sparen", out.tValueByName("purpose"));
		assertEquals("Überweisung", out.tValueByName("bookingText"));
		assertEquals(LocalDate.of(2032, 3, 3), date(out, "valueDate"));
		assertEquals(-100.0, number(out, "statedBalance"), 0.0);
		assertNull(out.tValueByName("reference"));
		assertSame(from, out.tValueByName("sourceDocument"));

		assertEquals("Mustermann, Erika", in.tValueByName("counterparty"));
		assertEquals("Umbuchung Sparen", in.tValueByName("purpose"));
		assertEquals("Gutschrift", in.tValueByName("bookingText"));
		assertEquals(LocalDate.of(2032, 3, 4), date(in, "valueDate"));
		assertEquals(100.0, number(in, "statedBalance"), 0.0);
		assertSame(to, in.tValueByName("sourceDocument"));
		assertFalse(out.tValueByName("sourceLineHash").equals(in.tValueByName("sourceLineHash")));
	}

	// Re-import.

	/**
	 * What the user did with a transaction survives the line arriving again, from its own document
	 * and from another one: the counter posting, the description and the kind. What the bank says is
	 * written again.
	 */
	public void testReImportKeepsWhatTheUserDid() {
		TLObject old = upload("old.csv", OLD_LAYOUT.toBytes());
		TLObject posting = posting(_giro, ArtificialAccountCsv.CARD);
		TLObject transaction = posting.tContainer();
		TLObject food = account("Food", "Expense", null, null);
		TLObject counter;
		try (Transaction tx = begin()) {
			counter = Fin.create("Posting");
			counter.tUpdateByName("account", food);
			counter.tUpdateByName("amount", Double.valueOf(84.68));
			counter.tUpdateByName("value", Double.valueOf(84.68));
			counter.tUpdateByName("memo", "weekly shopping");
			List<TLObject> postings = postings(transaction);
			postings.add(counter);
			transaction.tUpdateByName("postings", postings);
			transaction.tUpdateByName("description", "Groceries");
			transaction.tUpdateByName("kind", Fin.classifier("TransactionKind", "Cash"));
			// The bank attributes are not the user's: whatever happened to them is repaired.
			posting.tUpdateByName("counterparty", "changed");
			posting.tUpdateByName("bookingText", null);
			posting.tUpdateByName("memo", "paid by card");
			tx.commit();
		}
		assertEquals("Balanced", status(transaction, "balanceStatus"));

		_importer.importDocument(old);

		assertTrue(transaction.tValid());
		assertSame(transaction, posting.tContainer());
		assertEquals(List.of(posting, counter), postings(transaction));
		assertEquals("Groceries", transaction.tValueByName("description"));
		assertEquals("Cash", status(transaction, "kind"));
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		assertEquals("weekly shopping", counter.tValueByName("memo"));
		assertEquals("paid by card", posting.tValueByName("memo"));
		assertEquals(ArtificialAccountCsv.CARD.counterparty(), posting.tValueByName("counterparty"));
		assertEquals(ArtificialAccountCsv.CARD.bookingText(), posting.tValueByName("bookingText"));
		assertNull(posting.tValueByName("statedBalance"));
		assertEquals(ROWS.size() + 1, Fin.all("Posting").size());
		assertEquals(ROWS.size(), Fin.all("Transaction").size());

		// The same line from an export in the other layout: reference and balance arrive.
		TLObject other = upload("new.csv", NEW_LAYOUT.toBytes());

		assertParsed(other);
		assertEquals(-850.12, number(posting, "statedBalance"), 0.0);
		assertEquals("REF-TEST-1", posting(_giro, ArtificialAccountCsv.BONUS).tValueByName("reference"));
		assertEquals("Groceries", transaction.tValueByName("description"));
		assertEquals("Cash", status(transaction, "kind"));
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		assertEquals(List.of(posting, counter), postings(transaction));
		assertSame(old, posting.tValueByName("sourceDocument"));
		assertNull(counter.tValueByName("sourceDocument"));
		assertEquals(ROWS.size() + 1, Fin.all("Posting").size());
		assertEquals(ROWS.size(), Fin.all("Transaction").size());
		assertEquals(ROWS.size(), transactionsOf(old).size());
	}

	// The balance a statement states per line.

	/** The history of the account before the export is missing: one reason, not one per line. */
	public void testStatedBalanceWithoutHistory() {
		TLObject document = upload("later.csv", ArtificialIbanAccountCsv.LATER_EXPORT.toBytes());

		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertEquals("Balance of \"Giro\" on 2032-01-05: postings sum to -1399.12 (-1399.12 of it from this document), "
			+ "the bank states -899.12; difference 500.00.\n"
			+ "Stated balance of \"Giro\": opening difference 500.00 before 2031-08-01: the postings before that day "
			+ "sum to 0.00, the first line of the document implies 500.00. "
			+ "The lines of the document were not compared.", error(document));
		assertEquals("The lines are booked.", 6, Fin.all("Transaction").size());

		// The user books the opening balance: the statement explains itself.
		try (Transaction tx = begin()) {
			TLObject opening = Fin.create("Transaction");
			opening.tUpdateByName("executedAt", Fin.date(LocalDate.of(2031, 7, 1)));
			opening.tUpdateByName("description", "Opening balance");
			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", _giro);
			posting.tUpdateByName("amount", Double.valueOf(500));
			posting.tUpdateByName("value", Double.valueOf(500));
			opening.tUpdateByName("postings", List.of(posting));
			tx.commit();
		}
		_importer.importDocument(document);
		assertParsed(document);
		assertEquals(7, Fin.all("Transaction").size());
	}

	/** A posting of another source between the lines is reported once, at the first line after it. */
	public void testStatedBalanceWithAPostingTheBankDoesNotKnow() {
		TLObject document = upload("new.csv", ArtificialIbanAccountCsv.EXPORT.toBytes());
		assertParsed(document);
		try (Transaction tx = begin()) {
			TLObject manual = Fin.create("Transaction");
			manual.tUpdateByName("executedAt", Fin.date(LocalDate.of(2031, 8, 15)));
			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", _giro);
			posting.tUpdateByName("amount", Double.valueOf(10));
			posting.tUpdateByName("value", Double.valueOf(10));
			manual.tUpdateByName("postings", List.of(posting));
			tx.commit();
		}

		_importer.importDocument(document);

		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertEquals("Balance of \"Giro\" on 2031-12-18: postings sum to -839.62 (-849.62 of it from this document), "
			+ "the bank states -849.62; difference -10.00.\n"
			+ "Stated balance of \"Giro\" on 2031-08-29: the postings up to and including this line sum to -755.44, "
			+ "the bank states -765.44; difference -10.00.", error(document));
		assertEquals(6, Fin.all("Transaction").size());
	}

	/** A wrong balance within a file is found by the check of the script: nothing is booked. */
	public void testWrongStatedBalanceInTheFile() {
		List<Line> lines = new ArrayList<>(ArtificialIbanAccountCsv.EXPORT.lines());
		lines.set(2, lines.get(2).withRunningBalance("-760,44"));

		TLObject document = upload("wrong.csv", ArtificialIbanAccountCsv.EXPORT.withLines(lines).toBytes());

		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertTrue(error(document), error(document).startsWith("Check failed: running balance: 29.08.2031: balance "));
		assertEquals(0, Fin.all("Transaction").size());
	}

	private static ProposedTransaction line(LocalDate day, String amount, String stated, String key) {
		ProposedPosting posting = new ProposedPosting(new AccountRef.Iban(ArtificialAccountCsv.IBAN),
			new BigDecimal(amount), new BigDecimal(amount), null, key, null, Map.of("bookingDate", day, "statedBalance",
				new BigDecimal(stated)));
		return new ProposedTransaction(day, null, key, List.of(posting));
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

	private static ParseResult result(ProposedTransaction... lines) {
		return new ParseResult("TEST:Manual", "sha256:test", Map.of(), List.of(lines), List.of(), List.of());
	}

	/**
	 * A wrong balance in the middle that no script checked is reported by the booking step with its
	 * date, once: the lines after it follow again. The lines are compared from the oldest to the
	 * newest, in whichever order the document lists them.
	 */
	public void testWrongStatedBalanceInTheMiddle() {
		ProposedTransaction first = line(LocalDate.of(2033, 1, 10), "100", "100", "a");
		ProposedTransaction wrong = line(LocalDate.of(2033, 1, 11), "-30", "75", "b");
		ProposedTransaction last = line(LocalDate.of(2033, 1, 12), "-20", "50", "c");
		String reason = "Stated balance of \"Giro\" on 2033-01-11: the postings up to and including this line sum to "
			+ "70.00, the bank states 75.00; difference 5.00.";

		TLObject ascending = document("ascending");
		_importer.book(ascending, result(first, wrong, last));
		assertEquals("Inconsistent", status(ascending, "parseStatus"));
		assertEquals(reason, error(ascending));
		assertEquals(75.0, number(single("b"), "statedBalance"), 0.0);

		// The same lines, the newest first, from another document: known lines are compared as well.
		TLObject descending = document("descending");
		_importer.book(descending, result(last, wrong, first));
		assertEquals(reason, error(descending));
		assertEquals(3, Fin.all("Posting").size());

		// The corrected balance replaces the stated one, and nothing is left to report.
		_importer.book(descending, result(last, line(LocalDate.of(2033, 1, 11), "-30", "70", "b"), first));
		assertParsed(descending);
		assertEquals(70.0, number(single("b"), "statedBalance"), 0.0);
		assertSame(ascending, single("b").tValueByName("sourceDocument"));
	}

	/**
	 * The position of a line in its document stays with the document the posting names: a later
	 * export that lists the line at another position does not change it. The ledger lists the lines
	 * of a day in the order of their document, and a posting entered by hand after them.
	 */
	public void testSourceLineAndTheOrderOfTheLedger() {
		TLObject first = upload("new.csv", ArtificialIbanAccountCsv.EXPORT.toBytes());
		assertParsed(first);
		TLObject bonus = posting(_giro, ArtificialAccountCsv.BONUS);
		TLObject card = posting(_giro, ArtificialAccountCsv.CARD);
		assertEquals(5, ((Number) bonus.tValueByName("sourceLine")).intValue());
		assertEquals(4, ((Number) card.tValueByName("sourceLine")).intValue());
		assertEquals(1, ((Number) posting(_giro, ArtificialAccountCsv.OPENING).tValueByName("sourceLine")).intValue());

		// The same lines with the oldest first: the same positions.
		TLObject other = account("Other", "Asset", "IBAN", OTHER_IBAN);
		assertParsed(upload("ascending.csv", ArtificialIbanAccountCsv.EXPORT.ascending().withIban(OTHER_IBAN).toBytes()));
		assertEquals(5, ((Number) posting(other, ArtificialAccountCsv.BONUS).tValueByName("sourceLine")).intValue());
		assertEquals(1, ((Number) posting(other, ArtificialAccountCsv.OPENING).tValueByName("sourceLine")).intValue());

		// The later export lists the same lines at other positions.
		TLObject later = upload("later.csv", ArtificialIbanAccountCsv.LATER_EXPORT.toBytes());
		assertParsed(later);
		assertSame(first, bonus.tValueByName("sourceDocument"));
		assertEquals(5, ((Number) bonus.tValueByName("sourceLine")).intValue());
		assertEquals(4, ((Number) card.tValueByName("sourceLine")).intValue());
		TLObject newest = posting(_giro, ArtificialAccountCsv.LATER_EXPORT.rows().get(0));
		assertSame(later, newest.tValueByName("sourceDocument"));
		assertEquals(6, ((Number) newest.tValueByName("sourceLine")).intValue());

		TLObject manual;
		try (Transaction tx = begin()) {
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", Fin.date(LocalDate.of(2031, 9, 12)));
			manual = Fin.create("Posting");
			manual.tUpdateByName("account", _giro);
			manual.tUpdateByName("amount", Double.valueOf(0));
			manual.tUpdateByName("value", Double.valueOf(0));
			transaction.tUpdateByName("postings", List.of(manual));
			tx.commit();
		}
		List<TLObject> ledger = PostingOrder.sorted(Fin.referers(_giro, "Posting", "account"));
		assertEquals(8, ledger.size());
		assertSame(posting(_giro, ArtificialAccountCsv.OPENING), ledger.get(0));
		// The card payment was booked before the bonus of the same day; the manual posting follows.
		assertEquals(List.of(card, bonus, manual), ledger.subList(3, 6));
		assertSame(newest, ledger.get(7));
	}

	private static TLObject single(String key) {
		List<TLObject> found =
			Fin.all("Posting").stream().filter(p -> key.equals(p.tValueByName("sourceLineHash"))).toList();
		assertEquals(1, found.size());
		return found.get(0);
	}

	public static Test suite() {
		return suite(TestLosslessImport.class);
	}
}
