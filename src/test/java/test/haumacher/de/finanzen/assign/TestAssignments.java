/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.assign;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;
import com.top_logic.util.error.TopLogicException;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.assign.Suggestions;
import haumacher.de.finanzen.assign.Suggestions.Suggestion;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * Acceptance test of categorizing open lines: the bulk assignment of a counter account, proposals
 * from rules and from the history, automatic rules at import with their mark and undo, and the two
 * halves of a transfer between own accounts in both orders. All data is invented.
 *
 * <p>
 * The statements are hand-built parser results of three document types (the shapes of a CSV export,
 * a PDF statement and a PayPal export), booked through the booking step: assignments, rules and
 * proposals work on the attributes of the postings and never ask for the format. The test starts the
 * knowledge base and the model service and imports many small statements, which takes some
 * seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestAssignments extends AbstractFinanzenTest {

	private static final String GIRO_IBAN = "DE70500105171234567890";

	private static final String EXTRA_IBAN = "DE43500105170987654321";

	private static final String CSV = "TEST:Umsatzanzeige";

	private static final String PDF = "TEST:Kontoauszug";

	private static final String PAYPAL = "TEST:Aktivitaeten";

	/** A line of a statement. */
	private record Line(String key, LocalDate day, String counterparty, String purpose, String bookingText,
			String amount, String balance) {

		Line(String key, int day, String counterparty, String purpose, String amount) {
			this(key, LocalDate.of(2031, 9, day), counterparty, purpose, null, amount, null);
		}

		Line balance(String stated) {
			return new Line(key, day, counterparty, purpose, bookingText, amount, stated);
		}

		Line bookingText(String text) {
			return new Line(key, day, counterparty, purpose, text, amount, balance);
		}
	}

	private DocumentImporter _importer;

	private TLObject _giro;

	private TLObject _extra;

	private TLObject _cash;

	private TLObject _gifts;

	private TLObject _groceries;

	private int _documents;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_importer = new DocumentImporter();
		_giro = account("Giro", "Asset", "IBAN", GIRO_IBAN);
		_extra = account("Extra", "Asset", "IBAN", EXTRA_IBAN);
		_cash = account("Bargeld", "Asset", null, null);
		_gifts = account("Geschenke", "Income", null, null);
		_groceries = account("Lebensmittel", "Expense", null, null);
	}

	// Building statements.

	private TLObject statement(String documentType, String iban, Line... lines) {
		TLObject document = document("statement-" + (++_documents));
		book(document, documentType, iban, lines);
		assertEquals((String) document.tValueByName("parseError"), "Parsed", status(document, "parseStatus"));
		return document;
	}

	private void book(TLObject document, String documentType, String iban, Line... lines) {
		List<ProposedTransaction> transactions = new ArrayList<>();
		int number = 1;
		for (Line line : lines) {
			Map<String, Object> attributes = new LinkedHashMap<>();
			attributes.put("bookingDate", line.day());
			attributes.put("valueDate", line.day());
			attributes.put("counterparty", line.counterparty());
			attributes.put("purpose", line.purpose());
			attributes.put("bookingText", line.bookingText());
			attributes.put("statedBalance", line.balance() == null ? null : new BigDecimal(line.balance()));
			attributes.values().removeIf(value -> value == null);
			ProposedPosting posting = new ProposedPosting(new AccountRef.Iban(iban), new BigDecimal(line.amount()),
				new BigDecimal(line.amount()), null, documentType + ":" + line.key(), Integer.valueOf(number++),
				attributes);
			transactions.add(new ProposedTransaction(line.day(), null,
				line.counterparty() != null ? line.counterparty() : line.purpose(), List.of(posting)));
		}
		_importer.book(document,
			new ParseResult(documentType, "sha256:test", Map.of(), transactions, List.of(), List.of()));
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

	private static TLObject rule(String name, int priority, TLObject counterAccount, Map<String, Object> values) {
		try (Transaction tx = begin()) {
			TLObject rule = Fin.create("BookingRule");
			rule.tUpdateByName("name", name);
			rule.tUpdateByName("active", Boolean.TRUE);
			rule.tUpdateByName("automatic", Boolean.FALSE);
			rule.tUpdateByName("priority", Integer.valueOf(priority));
			rule.tUpdateByName("counterAccount", counterAccount);
			for (Map.Entry<String, Object> value : values.entrySet()) {
				rule.tUpdateByName(value.getKey(), value.getValue());
			}
			tx.commit();
			return rule;
		}
	}

	private static void set(TLObject object, String attribute, Object value) {
		try (Transaction tx = begin()) {
			object.tUpdateByName(attribute, value);
			tx.commit();
		}
	}

	// Reading the books.

	/** The transaction of the line of the account with the given counterparty or purpose. */
	private static TLObject transaction(TLObject account, String text) {
		List<TLObject> found = new ArrayList<>();
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			if (text.equals(posting.tValueByName("counterparty")) || text.equals(posting.tValueByName("purpose"))) {
				found.add(posting.tContainer());
			}
		}
		assertEquals(text, 1, found.size());
		return found.get(0);
	}

	private static List<TLObject> open() {
		return Suggestions.openLines();
	}

	private static double valueSum(TLObject transaction) {
		double sum = 0;
		for (TLObject posting : postings(transaction)) {
			sum += number(posting, "value");
		}
		return sum;
	}

	private static double balance(TLObject account) {
		double sum = 0;
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			sum += number(posting, "value");
		}
		return sum;
	}

	private static void assertBalancedBy(TLObject transaction, TLObject account, String origin) {
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		List<TLObject> postings = postings(transaction);
		assertEquals(2, postings.size());
		assertEquals(0.0, valueSum(transaction), 0.0001);
		TLObject counter = postings.get(1);
		assertSame(account, counter.tValueByName("account"));
		assertEquals(origin, status(counter, "assignedBy"));
		assertEquals("The amount of a counter posting on a money account is its value.", number(counter, "value"),
			number(counter, "amount"), 0.0);
		assertEquals(-number(postings.get(0), "value"), number(counter, "value"), 0.0001);
	}

	private static void assertOneSided(TLObject transaction) {
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		assertEquals(1, postings(transaction).size());
		assertNull(postings(transaction).get(0).tValueByName("assignedBy"));
		assertNull(transaction.tValueByName("appliedRule"));
	}

	private static List<TLObject> assign(Collection<TLObject> transactions, TLObject account) {
		try (Transaction tx = begin()) {
			List<TLObject> result = Assignments.assign(transactions, account, null, null, Assignments.MANUAL, null, true);
			tx.commit();
			return result;
		}
	}

	private static List<TLObject> applySuggestions(Collection<TLObject> transactions) {
		try (Transaction tx = begin()) {
			List<TLObject> result = Assignments.applySuggestions(transactions);
			tx.commit();
			return result;
		}
	}

	private static void undo(TLObject... transactions) {
		try (Transaction tx = begin()) {
			Assignments.undo(List.of(transactions));
			tx.commit();
		}
	}

	// The bulk assignment.

	public void testTenOfThirtyLinesInOneCommand() {
		Line[] lines = new Line[30];
		for (int n = 0; n < 30; n++) {
			lines[n] = new Line("k" + n, 1 + n % 28, "Laden " + n, "Einkauf " + n, "-" + (n + 1) + ".25");
		}
		statement(CSV, GIRO_IBAN, lines);
		assertEquals(30, open().size());

		List<TLObject> selected = new ArrayList<>();
		for (int n = 0; n < 10; n++) {
			selected.add(transaction(_giro, "Laden " + (n * 3)));
		}
		TLObject kind = Fin.classifier("TransactionKind", "Cash");
		try (Transaction tx = begin()) {
			List<TLObject> balanced =
				Assignments.assign(selected, _groceries, kind, "Wocheneinkauf", Assignments.MANUAL, null, true);
			assertEquals(10, balanced.size());
			tx.commit();
		}

		for (TLObject transaction : selected) {
			assertBalancedBy(transaction, _groceries, "Manual");
			assertEquals("Wocheneinkauf", postings(transaction).get(1).tValueByName("memo"));
			assertEquals("Cash", status(transaction, "kind"));
			assertNull("No rule took part.", transaction.tValueByName("appliedRule"));
		}
		assertEquals("The other lines are untouched.", 20, open().size());
		for (TLObject transaction : open()) {
			assertOneSided(transaction);
			assertNull(transaction.tValueByName("kind"));
		}
		assertEquals(40, Fin.all("Posting").size());
	}

	public void testAllOrNothing() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Laden A", "Einkauf", "-10.00"),
			new Line("b", 2, "Laden B", "Einkauf", "-20.00"));
		statement(CSV, EXTRA_IBAN, new Line("c", 20, "Zinsen", "Zinsen", "1.50"));
		List<TLObject> selected =
			List.of(transaction(_giro, "Laden A"), transaction(_extra, "Zinsen"), transaction(_giro, "Laden B"));

		// The line on the Extra account cannot be balanced by a counter posting on that very account.
		String refusal = Assignments.refusal(selected, _extra);
		assertNotNull(refusal);
		assertTrue(refusal, refusal.contains("Extra"));
		try (Transaction tx = begin()) {
			Assignments.assign(selected, _extra, null, null, Assignments.MANUAL, null, true);
			tx.commit();
			fail("One of the transactions cannot be balanced.");
		} catch (TopLogicException expected) {
			// The transaction is rolled back.
		}
		assertEquals(3, open().size());
		assertEquals(3, Fin.all("Posting").size());
		for (TLObject transaction : selected) {
			assertOneSided(transaction);
		}
	}

	public void testPositionAccountIsRefused() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Broker", "Kauf", "-500.00"));
		TLObject position;
		try (Transaction tx = begin()) {
			TLObject instrument = Fin.create("Instrument");
			instrument.tUpdateByName("isin", "XX0000000001");
			instrument.tUpdateByName("name", "Erfundener Fonds");
			position = Fin.create("Account");
			position.tUpdateByName("name", "Erfundener Fonds");
			position.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
			position.tUpdateByName("instrument", instrument);
			tx.commit();
		}
		List<TLObject> selected = List.of(transaction(_giro, "Broker"));
		String refusal = Assignments.refusal(selected, position);
		assertTrue(refusal, refusal.contains("shares"));
		try (Transaction tx = begin()) {
			Assignments.assign(selected, position, null, null, Assignments.MANUAL, null, true);
			fail("Shares cannot be derived.");
		} catch (TopLogicException expected) {
			// Refused.
		}
		assertOneSided(selected.get(0));
		assertNull(Assignments.refusal(selected, _cash));
	}

	public void testBalancedTransactionIsRefused() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Laden A", "Einkauf", "-10.00"));
		TLObject transaction = transaction(_giro, "Laden A");
		assign(List.of(transaction), _groceries);
		assertNotNull(Assignments.refusal(List.of(transaction), _cash));
		assertEquals(2, postings(transaction).size());
	}

	// Rules.

	public void testRuleProposesAndApplySuggestionsBalances() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "GELDAUTOMAT MUSTERSTADT", "Auszahlung 1", "-100.00"),
			new Line("b", 5, "Laden A", "Einkauf", "-10.00"));
		// Another format writes the counterparty in mixed case.
		statement(PDF, GIRO_IBAN, new Line("c", 9, "Geldautomat Beispielhausen", "Auszahlung 2", "-50.00"));
		TLObject rule = rule("Geldautomat", 10, _cash, Map.of("counterpartyContains", "GELDAUTOMAT"));

		TLObject first = transaction(_giro, "GELDAUTOMAT MUSTERSTADT");
		TLObject second = transaction(_giro, "Geldautomat Beispielhausen");
		TLObject shop = transaction(_giro, "Laden A");
		Suggestions suggestions = new Suggestions();
		assertSame(_cash, suggestions.of(first).account());
		assertSame(rule, suggestions.of(first).rule());
		assertSame(rule, suggestions.of(second).rule());
		assertNull(suggestions.of(shop));
		assertEquals(2, Suggestions.openMatches(rule).size());
		assertOneSided(first);

		List<TLObject> balanced = applySuggestions(open());
		assertEquals(2, balanced.size());
		assertBalancedBy(first, _cash, "Rule");
		assertBalancedBy(second, _cash, "Rule");
		assertSame(rule, first.tValueByName("appliedRule"));
		assertOneSided(shop);
		assertEquals(0, Suggestions.openMatches(rule).size());
	}

	public void testRuleSetsKindAndDescriptionOnlyIfItStatesThem() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "GELDAUTOMAT A", "Auszahlung", "-100.00"),
			new Line("b", 2, "Tante Erika", "Zum Geburtstag", "50.00"));
		rule("Geldautomat", 10, _cash, Map.of("counterpartyContains", "Geldautomat", "kind",
			Fin.classifier("TransactionKind", "Cash"), "description", "Bargeld abgehoben"));
		rule("Geschenk", 20, _gifts, Map.of("purposeContains", "Geburtstag"));
		applySuggestions(open());

		TLObject atm = transaction(_giro, "GELDAUTOMAT A");
		assertEquals("Bargeld abgehoben", atm.tValueByName("description"));
		assertEquals("Cash", status(atm, "kind"));
		TLObject gift = transaction(_giro, "Tante Erika");
		assertBalancedBy(gift, _gifts, "Rule");
		assertEquals("The description of the document stays.", "Tante Erika", gift.tValueByName("description"));
		assertNull(gift.tValueByName("kind"));
	}

	public void testPriorityAndConditions() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Bäckerei Müller", "Brötchen", "-8.40"),
			new Line("b", 2, "Bäckerei Müller", "Erstattung", "8.40"),
			new Line("c", 3, "BAECKEREI MUELLER", "Catering", "-250.00"));
		statement(PAYPAL, EXTRA_IBAN, new Line("d", 4, "Bäckerei Müller", "Brötchen", "-3.00"));
		TLObject small = transaction(_giro, "Brötchen");
		TLObject refund = transaction(_giro, "Erstattung");
		TLObject catering = transaction(_giro, "Catering");
		TLObject other = transaction(_extra, "Brötchen");

		TLObject general = rule("Bäcker", 50, _groceries, Map.of("counterpartyContains", "bäckerei müller"));
		Suggestions suggestions = new Suggestions();
		for (TLObject transaction : List.of(small, refund, catering, other)) {
			assertSame("Umlauts and case do not count.", general, suggestions.of(transaction).rule());
		}

		// A rule of higher priority for large outgoing amounts of the giro account.
		TLObject large = rule("Feier", 10, _gifts, Map.of("counterpartyContains", "Baeckerei", "direction",
			Fin.classifier("RuleDirection", "Outgoing"), "amountFrom", Double.valueOf(100), "sourceAccount", _giro));
		suggestions = new Suggestions();
		assertSame(large, suggestions.of(catering).rule());
		assertSame("Below the amount.", general, suggestions.of(small).rule());
		assertSame("Incoming.", general, suggestions.of(refund).rule());
		assertSame("Another account.", general, suggestions.of(other).rule());

		// Priority decides between two matching rules, whatever was created first.
		set(large, "amountFrom", null);
		suggestions = new Suggestions();
		assertSame(large, suggestions.of(small).rule());
		set(large, "priority", Integer.valueOf(60));
		suggestions = new Suggestions();
		assertSame(general, suggestions.of(small).rule());

		// An inactive rule proposes nothing.
		set(general, "active", Boolean.FALSE);
		suggestions = new Suggestions();
		assertSame(large, suggestions.of(small).rule());
		assertNull(suggestions.of(refund));
		assertTrue("The test view of a rule does not ask whether it is active.",
			Suggestions.openMatches(general).contains(refund));
	}

	public void testRuleNeverProposesTheAccountOfTheLineOrAPosition() {
		statement(CSV, EXTRA_IBAN, new Line("a", 1, "Max Mustermann", "Umbuchung", "100.00"));
		rule("Umbuchung", 10, _extra, Map.of("purposeContains", "Umbuchung"));
		rule("Sonst", 20, _gifts, Map.of("counterpartyContains", "Mustermann"));
		Suggestion suggestion = new Suggestions().of(transaction(_extra, "Max Mustermann"));
		assertSame("The first rule would book on the account of the line itself: the next one decides.", _gifts,
			suggestion.account());
	}

	public void testAutomaticRuleAtImportMarkUndoAndReimport() {
		TLObject rule = rule("Geldautomat", 10, _cash, Map.of("counterpartyContains", "GELDAUTOMAT"));
		Line atm = new Line("a", 1, "Geldautomat Musterstadt", "Auszahlung", "-100.00").balance("900.00");
		Line shop = new Line("b", 2, "Laden A", "Einkauf", "-10.00").balance("890.00");
		Line opening = new Line("o", LocalDate.of(2031, 8, 31), "Eröffnung", "Übertrag", null, "1000.00", "1000.00");

		// A rule that only proposes books nothing at import.
		TLObject first = statement(CSV, GIRO_IBAN, opening);
		assertNull(first.tValueByName("importNote"));
		set(rule, "automatic", Boolean.TRUE);
		assertOneSided(transaction(_giro, "Eröffnung"));

		TLObject document = statement(CSV, GIRO_IBAN, atm, shop);
		TLObject transaction = transaction(_giro, "Geldautomat Musterstadt");
		assertBalancedBy(transaction, _cash, "Automatic");
		assertSame(rule, transaction.tValueByName("appliedRule"));
		assertOneSided(transaction(_giro, "Laden A"));
		String note = (String) document.tValueByName("importNote");
		assertTrue(note, note.contains("1 line(s) were balanced by automatic booking rules: \"Geldautomat\" (1)"));
		assertEquals(100.0, balance(_cash), 0.0001);

		// Undo restores the one-sided state.
		undo(transaction);
		assertOneSided(transaction);
		assertEquals(0.0, balance(_cash), 0.0001);
		assertEquals("The line itself stays.", 1, PostingSources.of(postings(transaction).get(0)).size());

		// A rule applies only when a line is first booked: the next import leaves the line as it is.
		book(document, CSV, GIRO_IBAN, atm, shop);
		assertEquals("Parsed", status(document, "parseStatus"));
		assertOneSided(transaction);
		assertNull(document.tValueByName("importNote"));
		assertEquals(3, Fin.all("Transaction").size());

		// The rule still proposes.
		assertSame(rule, new Suggestions().of(transaction).rule());
	}

	public void testAutomaticRuleOfLowerPriorityDoesNotOverruleAProposingRule() {
		rule("Vorschlag", 10, _gifts, Map.of("counterpartyContains", "Geldautomat"));
		TLObject automatic = rule("Automatik", 20, _cash, Map.of("counterpartyContains", "Geld"));
		set(automatic, "automatic", Boolean.TRUE);
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Geldautomat A", "Auszahlung", "-100.00"),
			new Line("b", 2, "Geldbote", "Lieferung", "-20.00"));
		assertOneSided(transaction(_giro, "Geldautomat A"));
		assertBalancedBy(transaction(_giro, "Geldbote"), _cash, "Automatic");
	}

	// History.

	public void testHistoryProposesAfterThreeManualAssignments() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Supermarkt Muster", "Einkauf 1", "-21.00"),
			new Line("b", 2, "Supermarkt Muster", "Einkauf 2", "-22.00"),
			new Line("c", 3, "Supermarkt Muster", "Einkauf 3", "-23.00"));
		TLObject first = transaction(_giro, "Einkauf 1");
		assign(List.of(first), _groceries);
		// The fourth line arrives in another format, in upper case.
		statement(PDF, GIRO_IBAN, new Line("d", 9, "SUPERMARKT MUSTER", "Einkauf 4", "-24.00"));
		TLObject fourth = transaction(_giro, "Einkauf 4");
		assertNull("One earlier case with another purpose is not enough.", new Suggestions().of(fourth));

		assign(List.of(transaction(_giro, "Einkauf 2"), transaction(_giro, "Einkauf 3")), _groceries);
		Suggestion suggestion = new Suggestions().of(fourth);
		assertSame(_groceries, suggestion.account());
		assertNull(suggestion.rule());
		assertEquals(3, suggestion.cases());

		assertEquals(1, applySuggestions(List.of(fourth)).size());
		assertBalancedBy(fourth, _groceries, "History");
		assertNull(fourth.tValueByName("appliedRule"));
	}

	public void testHistoryMinimumAndExactTextMatch() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Stadtwerke Muster", "Abschlag Strom", "-50.00"),
			new Line("b", 2, "Stadtwerke Muster", "Abschlag Strom", "-50.00"),
			new Line("c", 3, "Stadtwerke Muster", "Nachzahlung Wasser", "-12.00"),
			new Line("d", 4, "Stadtwerke Muster", "Erstattung", "30.00"));
		List<TLObject> power = new ArrayList<>();
		for (TLObject posting : Fin.referers(_giro, "Posting", "account")) {
			if ("Abschlag Strom".equals(posting.tValueByName("purpose"))) {
				power.add(posting.tContainer());
			}
		}
		assign(List.of(power.get(0)), _groceries);

		Suggestions suggestions = new Suggestions();
		assertSame("The same counterparty and purpose once is enough.", _groceries,
			suggestions.of(power.get(1)).account());
		assertNull("One case of the counterparty with another purpose is not.",
			suggestions.of(transaction(_giro, "Nachzahlung Wasser")));

		assign(List.of(power.get(1)), _groceries);
		suggestions = new Suggestions();
		assertSame(_groceries, suggestions.of(transaction(_giro, "Nachzahlung Wasser")).account());
		assertNull("Money back is another direction: the history of payments says nothing about it.",
			suggestions.of(transaction(_giro, "Erstattung")));
	}

	public void testAmbiguousHistoryProposesNothing() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Erika Mustermann", "Danke 1", "20.00"),
			new Line("b", 2, "Erika Mustermann", "Danke 2", "20.00"),
			new Line("c", 3, "Erika Mustermann", "Danke 3", "20.00"),
			new Line("d", 4, "Erika Mustermann", "Danke 4", "20.00"),
			new Line("e", 5, "Erika Mustermann", "Danke 5", "20.00"));
		assign(List.of(transaction(_giro, "Danke 1"), transaction(_giro, "Danke 2")), _gifts);
		assign(List.of(transaction(_giro, "Danke 3"), transaction(_giro, "Danke 4")), _cash);
		TLObject fifth = transaction(_giro, "Danke 5");
		assertNull("Two accounts were used equally often.", new Suggestions().of(fifth));
		assertEquals(0, applySuggestions(List.of(fifth)).size());
		assertOneSided(fifth);
	}

	public void testHistoryWithoutCounterpartyUsesPurposeAndBookingText() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, null, "Kontoführung September 2031", "-4.90"),
			new Line("b", 2, null, "Kontoführung", "-4.90"), new Line("c", 3, null, "Kontoführung Oktober", "-4.90"),
			new Line("d", 4, null, null, "-1.00").bookingText("Entgelt"),
			new Line("e", 5, null, null, "-1.00").bookingText("Entgelt"),
			new Line("f", 6, null, null, "-1.00").bookingText("Entgelt"));
		TLObject fees = account("Gebühren", "Expense", null, null);
		assign(List.of(transaction(_giro, "Kontoführung September 2031"), transaction(_giro, "Kontoführung Oktober")),
			fees);
		assertSame("The purposes agree: one contains the other.", fees,
			new Suggestions().of(transaction(_giro, "Kontoführung")).account());

		List<TLObject> plain = new ArrayList<>();
		for (TLObject posting : Fin.referers(_giro, "Posting", "account")) {
			if ("Entgelt".equals(posting.tValueByName("bookingText"))) {
				plain.add(posting.tContainer());
			}
		}
		assertNull(new Suggestions().of(plain.get(2)));
		assign(plain.subList(0, 2), fees);
		assertSame(fees, new Suggestions().of(plain.get(2)).account());
	}

	// Transfers between own accounts.

	public void testOtherHalfOfATransferArrivesWithTheStatementOfTheOtherAccount() {
		statement(CSV, EXTRA_IBAN, new Line("o", 1, "Eröffnung", "Übertrag", "500.00").balance("500.00"));
		statement(CSV, GIRO_IBAN, new Line("a", 10, "Max Mustermann", "Umbuchung auf Extra", "-200.00"));
		TLObject transfer = transaction(_giro, "Max Mustermann");
		assign(List.of(transfer), _extra);
		assertBalancedBy(transfer, _extra, "Manual");
		TLObject counter = postings(transfer).get(1);
		assertTrue(PostingSources.of(counter).isEmpty());

		// The statement of the Extra account states the other half two days later, with its own text.
		TLObject statement = statement(PDF, EXTRA_IBAN,
			new Line("x", 12, "Mustermann, Max", "Gutschrift vom Girokonto", "200.00").balance("700.00"),
			new Line("y", 13, "Bank", "Zinsen", "1.00").balance("701.00"));

		assertEquals("Still one transaction for the transfer.", 3, Fin.all("Transaction").size());
		assertEquals(2, postings(transfer).size());
		assertSame(counter, postings(transfer).get(1));
		assertEquals("Balanced", status(transfer, "balanceStatus"));
		assertSame("The posting carries the source.", statement, sourceDocument(counter));
		assertEquals(PDF + ":x", sourceKey(counter));
		assertEquals("Mustermann, Max", counter.tValueByName("counterparty"));
		assertEquals("Gutschrift vom Girokonto", counter.tValueByName("purpose"));
		assertEquals(Fin.date(LocalDate.of(2031, 9, 12)), counter.tValueByName("bookingDate"));
		assertEquals(700.0, number(counter, "statedBalance"), 0.0);
		assertEquals("The stated balances of the Extra account reconcile.", "Parsed",
			status(statement, "parseStatus"));
		assertEquals(701.0, balance(_extra), 0.0001);

		// The next import of the statement recognizes the line by its key.
		book(statement, PDF, EXTRA_IBAN,
			new Line("x", 12, "Mustermann, Max", "Gutschrift vom Girokonto", "200.00").balance("700.00"),
			new Line("y", 13, "Bank", "Zinsen", "1.00").balance("701.00"));
		assertEquals("Parsed", status(statement, "parseStatus"));
		assertEquals(3, Fin.all("Transaction").size());
		assertEquals(4, Fin.all("Posting").size());

		// The undo never removes a posting a document states: the half becomes a line of its own.
		undo(transfer);
		assertOneSided(transfer);
		assertTrue(counter.tValid());
		assertOneSided(counter.tContainer());
		assertNotSame(transfer, counter.tContainer());
		assertEquals(701.0, balance(_extra), 0.0001);
		assertEquals(4, Fin.all("Transaction").size());
	}

	public void testBothHalvesWereImportedBeforeTheAssignment() {
		statement(CSV, GIRO_IBAN, new Line("a", 10, "Max Mustermann", "Umbuchung auf Extra", "-200.00"),
			new Line("b", 11, "Laden A", "Einkauf", "-10.00"));
		TLObject statement =
			statement(PDF, EXTRA_IBAN, new Line("x", 12, "Mustermann, Max", "Gutschrift vom Girokonto", "200.00"));
		TLObject transfer = transaction(_giro, "Max Mustermann");
		TLObject half = transaction(_extra, "Mustermann, Max");
		TLObject arrived = postings(half).get(0);
		assertEquals(3, open().size());
		assertEquals(Map.of(transfer, half), Assignments.plan(List.of(transfer), _extra, true));
		assertTrue(Assignments.plan(List.of(transfer), _extra, false).isEmpty());

		assign(List.of(transfer), _extra);

		assertFalse("The emptied transaction is deleted.", half.tValid());
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals("No posting was created.", 3, Fin.all("Posting").size());
		assertEquals("Balanced", status(transfer, "balanceStatus"));
		assertEquals("Max Mustermann", transfer.tValueByName("description"));
		assertEquals(List.of(postings(transfer).get(0), arrived), postings(transfer));
		assertSame(_giro, postings(transfer).get(0).tValueByName("account"));
		assertSame(statement, sourceDocument(arrived));
		assertEquals("Manual", status(arrived, "assignedBy"));
		assertEquals(1, open().size());

		// The undo separates the halves again; no posting from a document is removed.
		undo(transfer);
		assertEquals(3, Fin.all("Posting").size());
		assertEquals(3, open().size());
		assertOneSided(transfer);
		assertOneSided(arrived.tContainer());
		assertEquals("Mustermann, Max: Gutschrift vom Girokonto", arrived.tContainer().tValueByName("description"));
	}

	public void testBothSelectedHalvesAreMerged() {
		statement(CSV, GIRO_IBAN, new Line("a", 10, "Max Mustermann", "Umbuchung auf Extra", "-200.00"));
		statement(PDF, EXTRA_IBAN, new Line("x", 10, "Mustermann, Max", "Gutschrift vom Girokonto", "200.00"));
		TLObject transfer = transaction(_giro, "Max Mustermann");
		TLObject half = transaction(_extra, "Mustermann, Max");
		assertNull("The half on the account itself is merged, not refused.",
			Assignments.refusal(List.of(half, transfer), _extra));
		assertEquals(1, assign(List.of(half, transfer), _extra).size());
		assertEquals(1, Fin.all("Transaction").size());
		assertEquals(0, open().size());
	}

	public void testTransferWindow() {
		statement(CSV, GIRO_IBAN, new Line("a", 10, "Max Mustermann", "Umbuchung 1", "-100.00"),
			new Line("b", 10, "Max Mustermann", "Umbuchung 2", "-300.00"),
			new Line("c", 10, "Max Mustermann", "Umbuchung 3", "-500.00"));
		// Three days later is within the window, four days are not; another amount never is.
		statement(PDF, EXTRA_IBAN, new Line("x", 13, "Mustermann", "Gutschrift 1", "100.00"),
			new Line("y", 14, "Mustermann", "Gutschrift 2", "300.00"),
			new Line("z", 10, "Mustermann", "Gutschrift 3", "500.01"));
		TLObject first = transaction(_giro, "Umbuchung 1");
		TLObject second = transaction(_giro, "Umbuchung 2");
		TLObject third = transaction(_giro, "Umbuchung 3");
		assertSame(transaction(_extra, "Gutschrift 1"), Assignments.partner(first, _extra, Set.of()));
		assertNull(Assignments.partner(second, _extra, Set.of()));
		assertNull(Assignments.partner(third, _extra, Set.of()));

		assign(List.of(first, second, third), _extra);
		assertEquals("Merged.", "Gutschrift 1", postings(first).get(1).tValueByName("purpose"));
		assertBalancedBy(second, _extra, "Manual");
		assertTrue("Outside the window a counter posting is created.",
			PostingSources.of(postings(second).get(1)).isEmpty());
		assertTrue(PostingSources.of(postings(third).get(1)).isEmpty());
	}

	public void testImportWindowOfTheOtherHalf() {
		statement(CSV, GIRO_IBAN, new Line("a", 10, "Max Mustermann", "Umbuchung 1", "-100.00"),
			new Line("b", 10, "Max Mustermann", "Umbuchung 2", "-300.00"),
			new Line("c", 10, "Max Mustermann", "Umbuchung 3", "-500.00"));
		TLObject first = transaction(_giro, "Umbuchung 1");
		TLObject second = transaction(_giro, "Umbuchung 2");
		TLObject third = transaction(_giro, "Umbuchung 3");
		assign(List.of(first, second, third), _extra);
		assertEquals(6, Fin.all("Posting").size());

		statement(PDF, EXTRA_IBAN, new Line("x", 7, "Mustermann", "Gutschrift 1", "100.00"),
			new Line("y", 14, "Mustermann", "Gutschrift 2", "300.00"),
			new Line("z", 10, "Mustermann", "Gutschrift 3", "500.01"));
		assertEquals("Three days before: the counter posting is the line.", "Gutschrift 1",
			postings(first).get(1).tValueByName("purpose"));
		assertTrue("Four days after: a line of its own.", PostingSources.of(postings(second).get(1)).isEmpty());
		assertOneSided(transaction(_extra, "Gutschrift 2"));
		assertTrue("Another amount: a line of its own.", PostingSources.of(postings(third).get(1)).isEmpty());
		assertOneSided(transaction(_extra, "Gutschrift 3"));
		assertEquals(8, Fin.all("Posting").size());
	}

	public void testNearestCounterPostingIsTakenAndATieIsLeftToTheUser() {
		statement(CSV, GIRO_IBAN, new Line("a", 5, "Max Mustermann", "Sparen früh", "-50.00"),
			new Line("b", 9, "Max Mustermann", "Sparen spät", "-50.00"));
		TLObject early = transaction(_giro, "Sparen früh");
		TLObject late = transaction(_giro, "Sparen spät");
		assign(List.of(early, late), _extra);

		// The line of day 8 is nearer to the transaction of day 9.
		statement(PDF, EXTRA_IBAN, new Line("x", 8, "Mustermann", "Gutschrift", "50.00"));
		assertTrue(PostingSources.of(postings(early).get(1)).isEmpty());
		assertEquals("Gutschrift", postings(late).get(1).tValueByName("purpose"));

		// Two counter postings equally near: the line is not booked, the user decides.
		statement(CSV, GIRO_IBAN, new Line("c", 20, "Max Mustermann", "Sparen A", "-70.00"),
			new Line("d", 20, "Max Mustermann", "Sparen B", "-70.00"));
		TLObject a = transaction(_giro, "Sparen A");
		TLObject b = transaction(_giro, "Sparen B");
		assign(List.of(a, b), _extra);
		TLObject document = document("tie");
		book(document, PDF, EXTRA_IBAN, new Line("t", 21, "Mustermann", "Gutschrift Sparen", "70.00"));
		assertEquals("Inconsistent", status(document, "parseStatus"));
		String reason = (String) document.tValueByName("parseError");
		assertTrue(reason, reason.startsWith("Possible other half of a transfer"));
		List<TLObject> duplicates = new ArrayList<>(Fin.list(document, "possibleDuplicates"));
		assertEquals(1, duplicates.size());
		assertEquals(2, Fin.list(duplicates.get(0), "candidates").size());
		assertTrue(PostingSources.of(postings(a).get(1)).isEmpty());
		assertTrue(PostingSources.of(postings(b).get(1)).isEmpty());

		// The decision is followed.
		TLObject chosen = postings(b).get(1);
		try (Transaction tx = begin()) {
			duplicates.get(0).tUpdateByName("decision", Fin.classifier("DuplicateDecision", "SameBooking"));
			duplicates.get(0).tUpdateByName("target", chosen);
			tx.commit();
		}
		book(document, PDF, EXTRA_IBAN, new Line("t", 21, "Mustermann", "Gutschrift Sparen", "70.00"));
		assertEquals((String) document.tValueByName("parseError"), "Parsed", status(document, "parseStatus"));
		assertSame(document, sourceDocument(chosen));
		assertTrue(PostingSources.of(postings(a).get(1)).isEmpty());
		assertEquals("Nothing was booked for the line.", 8, Fin.all("Posting").size());
	}

	public void testAutomaticRuleMergesAndCreatesTheHalvesOfATransfer() {
		TLObject rule = rule("Umbuchung", 10, _extra, Map.of("purposeContains", "Umbuchung auf Extra"));
		set(rule, "automatic", Boolean.TRUE);

		// The statement of the Extra account was imported first: the rule merges at import.
		statement(PDF, EXTRA_IBAN, new Line("x", 11, "Mustermann", "Gutschrift", "200.00"));
		statement(CSV, GIRO_IBAN, new Line("a", 10, "Max Mustermann", "Umbuchung auf Extra", "-200.00"),
			new Line("b", 20, "Max Mustermann", "Umbuchung auf Extra", "-300.00"));
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(0, open().size());
		List<TLObject> transfers = new ArrayList<>();
		for (TLObject transaction : Fin.all("Transaction")) {
			assertSame(rule, transaction.tValueByName("appliedRule"));
			assertTrue(BalanceStatusRule.balanced(transaction));
			assertEquals("Automatic", status(postings(transaction).get(1), "assignedBy"));
			transfers.add(transaction);
		}
		assertEquals(4, Fin.all("Posting").size());

		// The other half of the second transfer arrives later and is the counter posting of the rule.
		statement(PDF, EXTRA_IBAN, new Line("y", 21, "Mustermann", "Gutschrift", "300.00"));
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(4, Fin.all("Posting").size());
		for (TLObject posting : Fin.referers(_extra, "Posting", "account")) {
			assertEquals(1, PostingSources.of(posting).size());
		}
	}

	public void testUndoKeepsPostingsFromDocumentsAndFromTheForm() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Laden A", "Einkauf", "-30.00"));
		TLObject transaction = transaction(_giro, "Laden A");
		// A split entered in the form, completed by the command.
		try (Transaction tx = begin()) {
			TLObject byHand = Fin.create("Posting");
			byHand.tUpdateByName("account", _gifts);
			byHand.tUpdateByName("amount", Double.valueOf(10));
			byHand.tUpdateByName("value", Double.valueOf(10));
			List<TLObject> postings = postings(transaction);
			postings.add(byHand);
			transaction.tUpdateByName("postings", postings);
			tx.commit();
		}
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		assign(List.of(transaction), _groceries);
		assertEquals("Balanced", status(transaction, "balanceStatus"));
		assertEquals(3, postings(transaction).size());
		assertEquals("The counter posting balances the rest.", 20.0, number(postings(transaction).get(2), "value"),
			0.0001);

		assertTrue(Assignments.assigned(transaction));
		undo(transaction);
		assertEquals(2, postings(transaction).size());
		assertSame(_giro, postings(transaction).get(0).tValueByName("account"));
		assertSame(_gifts, postings(transaction).get(1).tValueByName("account"));
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));

		// Without a marked posting there is nothing to undo.
		assertFalse(Assignments.assigned(transaction));
		undo(transaction);
		assertEquals(2, postings(transaction).size());
	}

	// Remembering an assignment as a rule.

	public void testRememberCreatesARuleFromTheLine() {
		statement(CSV, GIRO_IBAN, new Line("a", 1, "Geldautomat  Musterstadt", "Auszahlung 1", "-100.00"),
			new Line("b", 2, "GELDAUTOMAT MUSTERSTADT", "Auszahlung 2", "-60.00"),
			new Line("c", 3, null, "Kontoführung", "-4.90"));
		TLObject first = transaction(_giro, "Auszahlung 1");
		TLObject rule;
		try (Transaction tx = begin()) {
			Assignments.assign(List.of(first), _cash, null, null, Assignments.MANUAL, null, true);
			rule = Assignments.remember(first, _cash, Fin.classifier("TransactionKind", "Cash"));
			tx.commit();
		}
		assertEquals("Geldautomat Musterstadt", rule.tValueByName("counterpartyContains"));
		assertNull("The rule is not bound to the account of the line.", rule.tValueByName("sourceAccount"));
		assertSame(_cash, rule.tValueByName("counterAccount"));
		assertEquals(Boolean.TRUE, rule.tValueByName("active"));
		assertEquals("A remembered rule only proposes.", Boolean.FALSE, rule.tValueByName("automatic"));
		assertEquals("Geldautomat Musterstadt → Bargeld", rule.tValueByName("name"));
		assertSame(rule, new Suggestions().of(transaction(_giro, "Auszahlung 2")).rule());

		try (Transaction tx = begin()) {
			assertSame("Not created twice.", rule, Assignments.remember(first, _cash, null));
			TLObject other = Assignments.remember(transaction(_giro, "Kontoführung"), _groceries, null);
			assertEquals("Kontoführung", other.tValueByName("purposeContains"));
			assertEquals(20, ((Number) other.tValueByName("priority")).intValue());
			tx.commit();
		}
		assertEquals(2, Fin.all("BookingRule").size());
	}

	public static Test suite() {
		return suite(TestAssignments.class);
	}
}
