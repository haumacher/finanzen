/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialDepotStatement;
import test.haumacher.de.finanzen.parser.ArtificialDepotStatement.Position;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.OpeningBalances;
import haumacher.de.finanzen.importer.OpeningBalances.Opening;
import haumacher.de.finanzen.importer.OpeningBalances.Outcome;
import haumacher.de.finanzen.ledger.Accounts;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Gains.Summary;
import haumacher.de.finanzen.ledger.Lots;
import haumacher.de.finanzen.ledger.Positions;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;

/**
 * Taking a statement over as opening balances ({@link DocumentImporter#openingBalances(TLObject)}):
 * a depot statement with two positions, a balance of a bank account, what is booked already, the
 * repetition, and the cost basis the gains count from. All values are invented.
 *
 * <p>
 * The depot statements are artificial PDF files read by the parser scripts of the application; the
 * detection of the document type evaluates every script, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestOpeningBalances extends AbstractFinanzenTest {

	private static final double CENT = 0.000001;

	private static final String FIRST = "XX000TEST010";

	private static final String SECOND = "XX000TEST028";

	private static final LocalDate DAY = LocalDate.of(2031, 12, 31);

	private final DocumentImporter _importer = new DocumentImporter();

	private TLObject _depot;

	private TLObject _cash;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		_cash = account("Giro", "Asset", "IBAN", IBAN);
	}

	// Fixtures.

	private static Position first(String quantity, String price, String value) {
		return new Position(quantity, List.of("ARTIFICIAL TECH FUND", "Inhaber-Anteile"), FIRST, "TEST01", price, value);
	}

	private static Position second() {
		return new Position("2,5", List.of("Artificial Balanced Fund I", "Inhaber-Anteile LD"), SECOND, "TEST02",
			"100,00 EUR", "250,00 EUR");
	}

	private static byte[] statement(String documentDate, String statementDate, String total, Position... positions) {
		return new ArtificialDepotStatement(documentDate, statementDate, DEPOT, List.of("Erika Mustermann"),
			List.of(positions), positions.length, null, String.valueOf(positions.length), total).toPdf();
	}

	/** 10 shares worth 1.000,00 and 2,5 shares worth 250,00 on 2031-12-31. */
	private TLObject uploadStatement() {
		return _importer.upload("depotauszug-2031.pdf", "application/pdf", statement("09.01.2032", "31.12.2031",
			"1.250,00 EUR", first("10", "100,00 EUR", "1.000,00 EUR"), second()));
	}

	private TLObject position(String isin) {
		for (TLObject position : Positions.positions(_depot, true)) {
			if (isin.equals(((TLObject) position.tValueByName("instrument")).tValueByName("isin"))) {
				return position;
			}
		}
		throw new AssertionError("No position of " + isin);
	}

	private static List<TLObject> openings() {
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : Fin.all("Transaction")) {
			if ("Opening".equals(status(transaction, "kind"))) {
				result.add(transaction);
			}
		}
		return result;
	}

	private static TLObject equity() {
		TLObject result = null;
		for (TLObject account : Fin.all("Account")) {
			if (OpeningBalances.CATEGORY.equals(Accounts.identifier(account, "Category", LocalDate.now()))) {
				assertNull("Two accounts for opening balances.", result);
				result = account;
			}
		}
		return result;
	}

	private static TLObject postingOn(TLObject transaction, TLObject account) {
		TLObject result = null;
		for (TLObject posting : postings(transaction)) {
			if (posting.tValueByName("account") == account) {
				assertNull(result);
				result = posting;
			}
		}
		assertNotNull("No posting on " + account.tValueByName("name"), result);
		return result;
	}

	private static TLObject openingOf(TLObject account) {
		TLObject result = null;
		for (TLObject transaction : openings()) {
			for (TLObject posting : postings(transaction)) {
				if (posting.tValueByName("account") == account) {
					assertNull(result);
					result = transaction;
				}
			}
		}
		assertNotNull("No opening on " + account.tValueByName("name"), result);
		return result;
	}

	private static void assertOpening(TLObject account, double amount, double value, LocalDate day) {
		TLObject transaction = openingOf(account);
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		assertEquals(day, Fin.day((Date) transaction.tValueByName("executedAt")));
		assertEquals(2, postings(transaction).size());
		TLObject own = postingOn(transaction, account);
		assertEquals(amount, number(own, "amount"), CENT);
		assertEquals(value, number(own, "value"), CENT);
		TLObject counter = postingOn(transaction, equity());
		assertEquals(-value, number(counter, "amount"), CENT);
		assertEquals(-value, number(counter, "value"), CENT);
		for (TLObject posting : postings(transaction)) {
			assertTrue("An opening is no transaction of a document.", PostingSources.of(posting).isEmpty());
		}
	}

	private static TLObject book(LocalDate day, String kind, Object... accountAmountValue) {
		try (Transaction tx = begin()) {
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", Fin.date(day));
			transaction.tUpdateByName("kind", kind == null ? null : Fin.classifier("TransactionKind", kind));
			List<TLObject> postings = new ArrayList<>();
			for (int n = 0; n < accountAmountValue.length; n += 3) {
				TLObject posting = Fin.create("Posting");
				posting.tUpdateByName("account", accountAmountValue[n]);
				posting.tUpdateByName("amount", accountAmountValue[n + 1]);
				posting.tUpdateByName("value", accountAmountValue[n + 2]);
				postings.add(posting);
			}
			transaction.tUpdateByName("postings", postings);
			tx.commit();
			return transaction;
		}
	}

	private TLObject positionAccount(String name, String isin) {
		try (Transaction tx = begin()) {
			TLObject instrument = Fin.create("Instrument");
			instrument.tUpdateByName("name", name);
			instrument.tUpdateByName("isin", isin);
			TLObject account = Fin.create("Account");
			account.tUpdateByName("name", name);
			account.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
			account.tUpdateByName("parent", _depot);
			account.tUpdateByName("instrument", instrument);
			tx.commit();
			return account;
		}
	}

	private static void set(TLObject object, String attribute, Object value) {
		try (Transaction tx = begin()) {
			object.tUpdateByName(attribute, value);
			tx.commit();
		}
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

	private static ParseResult balance(LocalDate day, String value) {
		return new ParseResult("TEST:Manual", "sha256:test", Map.of(), List.of(),
			List.of(new ProposedSnapshot(new AccountRef.Iban(IBAN), day, new BigDecimal(value), List.of())), List.of());
	}

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	// The tests.

	/** Nothing is booked: two position accounts, two openings, and the statement reconciles. */
	public void testDepotStatement() {
		TLObject document = uploadStatement();
		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertTrue(Positions.positions(_depot, true).isEmpty());

		Outcome outcome = _importer.openingBalances(document);
		// Two positions and the equity account.
		assertEquals(3, outcome.accounts());
		assertEquals(2, outcome.transactions());
		assertTrue(outcome.reasons().toString(), outcome.reasons().isEmpty());

		assertEquals(2, Positions.positions(_depot, true).size());
		assertEquals(2, openings().size());
		assertOpening(position(FIRST), 10, 1000, DAY);
		assertOpening(position(SECOND), 2.5, 250, DAY);
		assertEquals("Equity", status(equity(), "accountType"));
		assertEquals(-1250, Positions.bookedValue(equity()), CENT);

		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertNull(error(document));
		assertTrue(PostingSources.transactionsOf(document).isEmpty());
		assertEquals(1, Fin.referers(document, "Snapshot", "sourceDocument").size());
		assertEquals(0, Positions.difference(position(FIRST)), CENT);
		String note = (String) document.tValueByName("importNote");
		assertTrue(note, note.contains("2 transaction(s) booked, 3 account(s) created"));
		String notes = (String) openingOf(position(FIRST)).tValueByName("notes");
		assertTrue(notes, notes.contains("depotauszug-2031.pdf") && notes.contains("2031-12-31"));
	}

	/** The command books the difference only: a second run and a re-import add and remove nothing. */
	public void testRepeatable() {
		TLObject document = uploadStatement();
		_importer.openingBalances(document);
		List<TLObject> before = openings();
		assertEquals(2, before.size());

		Outcome again = _importer.openingBalances(document);
		assertEquals(0, again.accounts());
		assertEquals(0, again.transactions());
		assertEquals(before, openings());
		assertEquals(2, Fin.all("Transaction").size());

		_importer.importDocument(document);
		assertEquals("Parsed", status(document, "parseStatus"));
		assertEquals(before, openings());

		again = _importer.openingBalances(document);
		assertEquals(0, again.transactions());
		assertEquals(before, openings());
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(4, Fin.all("Posting").size());
		assertEquals(2, Positions.positions(_depot, true).size());
		assertEquals("Parsed", status(document, "parseStatus"));
	}

	/** A buy of 4 shares for 380,00 is booked: the opening is the rest, 6 shares at the value of the statement, 600,00. */
	public void testPartlyBooked() {
		TLObject position = positionAccount("ARTIFICIAL TECH FUND", FIRST);
		book(LocalDate.of(2031, 6, 1), "Buy", position, 4.0, 380.0, _cash, -380.0, -380.0);
		// A buy after the day of the statement does not count.
		book(LocalDate.of(2032, 2, 1), "Buy", position, 1.0, 110.0, _cash, -110.0, -110.0);

		TLObject document = _importer.upload("depotauszug-2031.pdf", "application/pdf",
			statement("09.01.2032", "31.12.2031", "1.000,00 EUR", first("10", "100,00 EUR", "1.000,00 EUR")));
		assertEquals("Inconsistent", status(document, "parseStatus"));

		Outcome outcome = _importer.openingBalances(document);
		// The equity account only: the position has its account.
		assertEquals(1, outcome.accounts());
		assertEquals(1, outcome.transactions());
		assertEquals(List.of(position), Positions.positions(_depot, true));
		assertOpening(position, 6, 600, DAY);
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertEquals(11, Positions.quantity(position), CENT);
	}

	/** More is booked than the statement states: nothing is booked, the reason is named. */
	public void testOverBookedPositionIsRefused() {
		TLObject position = positionAccount("ARTIFICIAL TECH FUND", FIRST);
		book(LocalDate.of(2031, 6, 1), "Buy", position, 12.0, 1140.0, _cash, -1140.0, -1140.0);

		TLObject document = uploadStatement();
		Outcome outcome = _importer.openingBalances(document);
		assertEquals(1, outcome.transactions());
		assertEquals(1, outcome.reasons().size());
		assertTrue(outcome.reasons().get(0), outcome.reasons().get(0).contains("booked quantity 12, snapshot quantity 10"));
		assertEquals(12, Positions.quantity(position), CENT);
		assertOpening(position(SECOND), 2.5, 250, DAY);
		assertEquals("Inconsistent", status(document, "parseStatus"));
		String note = (String) document.tValueByName("importNote");
		assertTrue(note, note.contains("Not taken over") && note.contains(FIRST));
	}

	/** The balance of a bank account: the difference to what is booked up to that day. */
	public void testBalanceOfBankAccount() {
		TLObject income = account("Gehalt", "Income", null, null);
		book(LocalDate.of(2033, 1, 15), null, _cash, 120.0, 120.0, income, -120.0, -120.0);
		book(LocalDate.of(2033, 2, 10), null, _cash, 50.0, 50.0, income, -50.0, -50.0);

		TLObject document = document("saldo.txt");
		LocalDate day = LocalDate.of(2033, 1, 31);
		Outcome outcome = _importer.openingBalances(document, balance(day, "500.00"));
		assertEquals(1, outcome.accounts());
		assertEquals(1, outcome.transactions());
		assertOpening(_cash, 380, 380, day);
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertEquals(550, Positions.bookedValue(_cash), CENT);

		outcome = _importer.openingBalances(document, balance(day, "500.00"));
		assertEquals(0, outcome.transactions());
		assertEquals(1, openings().size());

		// The books hold more than the bank states: the difference has the other sign.
		TLObject later = document("saldo-2.txt");
		LocalDate end = LocalDate.of(2033, 2, 28);
		outcome = _importer.openingBalances(later, balance(end, "540.00"));
		assertEquals(1, outcome.transactions());
		assertEquals(2, openings().size());
		assertEquals(540, Positions.bookedValue(_cash), CENT);
		assertEquals("Parsed", status(later, "parseStatus"));
	}

	/**
	 * A statement stating the balance after each line, uploaded into empty books: the balance before
	 * its first line is the opening, dated on the day before, so that the lines agree as well.
	 */
	public void testStatementWithBalancePerLine() {
		TLObject giro = account("Tagesgeld", "Asset", "IBAN", ArtificialAccountCsv.IBAN);
		TLObject document = _importer.upload("later.csv", "text/csv", ArtificialIbanAccountCsv.LATER_EXPORT.toBytes());
		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertTrue(error(document), error(document).contains("opening difference 500.00 before 2031-08-01"));
		int transactions = Fin.all("Transaction").size();

		Outcome outcome = _importer.openingBalances(document);
		assertEquals(1, outcome.transactions());
		assertEquals(1, outcome.accounts());
		assertOpening(giro, 500, 500, LocalDate.of(2031, 7, 31));
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertEquals(transactions + 1, Fin.all("Transaction").size());

		assertEquals(0, _importer.openingBalances(document).transactions());
		assertEquals(transactions + 1, Fin.all("Transaction").size());
		assertEquals("Parsed", status(document, "parseStatus"));
	}

	/** A document that is not booked gets no opening balances: an unknown account stops the line. */
	public void testUnknownAccountStops() {
		TLObject document = document("saldo.txt");
		ParseResult result = new ParseResult("TEST:Manual", "sha256:test", Map.of(), List.of(), List.of(
			new ProposedSnapshot(new AccountRef.Depot("5550001111"), DAY, null, List.of())), List.of());
		Outcome outcome = _importer.openingBalances(document, result);
		assertEquals(0, outcome.transactions());
		assertEquals(0, outcome.accounts());
		assertEquals(1, outcome.reasons().size());
		assertEquals("Failed", status(document, "parseStatus"));
		assertTrue(Fin.all("Transaction").isEmpty());
		assertNull(equity());
		assertEquals(2, Fin.all("Account").size());
	}

	/** The value of the opening is the cost basis; editing it changes the gains. */
	public void testCostBasis() {
		TLObject document = uploadStatement();
		_importer.openingBalances(document);
		TLObject position = position(FIRST);
		Summary summary = Gains.summary(position, null);
		assertEquals(1000, summary.costBasis(), CENT);
		assertEquals(0, summary.unrealized().doubleValue(), CENT);
		assertEquals(0, summary.costs(), CENT);
		assertEquals(0, summary.taxes(), CENT);
		assertEquals(0, summary.income(), CENT);
		assertEquals(Gains.Role.NONE, Gains.role(equity()));

		TLObject later = _importer.upload("depotauszug-2032.pdf", "application/pdf", statement("08.01.2033",
			"31.12.2032", "1.350,00 EUR", first("10", "110,00 EUR", "1.100,00 EUR"), second()));
		assertEquals(error(later), "Parsed", status(later, "parseStatus"));
		summary = Gains.summary(position, null);
		assertEquals(1000, summary.costBasis(), CENT);
		assertEquals(1100, summary.marketValue().doubleValue(), CENT);
		assertEquals(100, summary.unrealized().doubleValue(), CENT);

		// The user corrects the cost: one posting first, which the balance status flags.
		TLObject opening = openingOf(position);
		set(postingOn(opening, position), "value", Double.valueOf(900));
		assertEquals("Unbalanced", status(opening, "balanceStatus"));
		TLObject counter = postingOn(opening, equity());
		try (Transaction tx = begin()) {
			counter.tUpdateByName("value", Double.valueOf(-900));
			counter.tUpdateByName("amount", Double.valueOf(-900));
			tx.commit();
		}
		assertEquals("Balanced", status(opening, "balanceStatus"));
		summary = Gains.summary(position, null);
		assertEquals(900, summary.costBasis(), CENT);
		assertEquals(200, summary.unrealized().doubleValue(), CENT);

		// The corrected cost is no difference: neither statement books anything.
		assertEquals(0, _importer.openingBalances(document).transactions());
		assertEquals(0, _importer.openingBalances(later).transactions());
		assertEquals(900, Gains.summary(position, null).costBasis(), CENT);
		assertEquals(2, openings().size());

		// A sale takes from the opening lot, first in, first out: 440 - 4 x 90.
		book(LocalDate.of(2033, 3, 1), "Sell", position, -4.0, -440.0, _cash, 440.0, 440.0);
		summary = Gains.summary(position, null);
		assertEquals(80, summary.realized(), CENT);
		assertEquals(540, summary.costBasis(), CENT);
		assertEquals(0, summary.uncovered(), CENT);
		List<Lots.Lot> lots = Gains.of(position).lots().lots();
		assertEquals(1, lots.size());
		assertEquals(DAY, lots.get(0).day());
		assertEquals(6, lots.get(0).remaining(), CENT);
	}

	/** The equity account is found by its category key, not by its name. */
	public void testEquityAccountIsFoundAfterRename() {
		TLObject document = uploadStatement();
		_importer.openingBalances(document);
		TLObject equity = equity();
		set(equity, "name", "Startwerte");

		Outcome outcome = _importer.openingBalances(document("saldo.txt"), balance(LocalDate.of(2033, 1, 31), "75.00"));
		assertEquals(0, outcome.accounts());
		assertEquals(1, outcome.transactions());
		assertSame(equity, equity());
		assertEquals("Startwerte", equity.tValueByName("name"));
		assertEquals(3, openings().size());
		assertEquals(-1325, Positions.bookedValue(equity), CENT);
	}

	/** The arithmetic of a position. */
	public void testPositionArithmetic() {
		Opening opening = OpeningBalances.position(new BigDecimal("10"), new BigDecimal("1000.00"), null, 4, 380);
		assertEquals(new BigDecimal("6"), opening.amount());
		assertEquals(new BigDecimal("600.00"), opening.value());

		// Quantities agree: nothing, whatever the values are.
		assertFalse(OpeningBalances.position(new BigDecimal("10"), new BigDecimal("1000.00"), null, 10, 900).books());

		// The booked value does not count: the share of the snapshot value.
		opening = OpeningBalances.position(new BigDecimal("10"), new BigDecimal("1000.00"), null, 4, 1200);
		assertEquals(new BigDecimal("600.00"), opening.value());

		// No value: the price.
		opening = OpeningBalances.position(new BigDecimal("2.5"), null, new BigDecimal("40"), 0, 0);
		assertEquals(new BigDecimal("2.5"), opening.amount());
		assertEquals(new BigDecimal("100.00"), opening.value());

		opening = OpeningBalances.position(new BigDecimal("2.5"), null, null, 0, 0);
		assertFalse(opening.books());
		assertNotNull(opening.refusal());
		opening = OpeningBalances.position(new BigDecimal("10"), new BigDecimal("1000.00"), null, 12, 1140);
		assertFalse(opening.books());
		assertNotNull(opening.refusal());

		assertNull(OpeningBalances.cash(new BigDecimal("500.00"), 500.001));
		assertEquals(new BigDecimal("-10.00"), OpeningBalances.cash(new BigDecimal("540.00"), 550));
	}

	public static Test suite() {
		return suite(TestOpeningBalances.class);
	}
}
