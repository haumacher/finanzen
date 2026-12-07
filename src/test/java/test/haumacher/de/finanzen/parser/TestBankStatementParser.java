/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.parser;

import static test.haumacher.de.finanzen.parser.ParserTests.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import junit.framework.Test;

import test.com.top_logic.basic.BasicTestCase;

import haumacher.de.finanzen.parser.DocumentParseException;
import haumacher.de.finanzen.parser.DocumentParseException.Reason;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.ParserScripts;
import haumacher.de.finanzen.parser.ValueParsers;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.CheckResult;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

import test.haumacher.de.finanzen.parser.ArtificialBankStatement.Booking;

/**
 * Test of the parser script for <code>ING:Kontoauszug</code> shipped with the application, against
 * the artificial fixtures {@link ArtificialBankStatement}.
 *
 * <p>
 * The test evaluates TL-Script and therefore starts the knowledge base and the model service, and it
 * generates and parses some dozen PDF files, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestBankStatementParser extends BasicTestCase {

	private static final String STATEMENT = "ING:Kontoauszug";

	private static final String BALANCE_CHECK = "opening balance + bookings = closing balance";

	private static final String TABLE_CHECK = "closing balance of the table = closing balance of the header";

	private static final String CLOSING_CHECK = "closing amount = closing bookings";

	private static final String[] CHECKS = { "amounts in EUR", "IBAN check digits", "bookings up to the statement date",
		BALANCE_CHECK, TABLE_CHECK, CLOSING_CHECK };

	/** The IBAN of the account of the fixtures: invented, with computed check digits. */
	private static final String IBAN = ValueParsers.germanIban(ArtificialBankStatement.BANK_CODE, "2233445566");

	private static final AccountRef ACCOUNT = new AccountRef.Iban(IBAN);

	private static ParseResult parse(ArtificialBankStatement fixture) throws DocumentParseException {
		return DocumentParser.getInstance().parse(STATEMENT, fixture.toPdf());
	}

	private static List<String> keys(ParseResult result) {
		return result.transactions().stream().map(ProposedTransaction::sourceLineHash).toList();
	}

	private static void assertTransaction(ProposedTransaction transaction, LocalDate date, String kind,
			String description, String amount, String memo) {
		// The statement prints the value date only.
		assertEquals(date, transaction.executedAt());
		assertEquals(date, transaction.valueDate());
		assertEquals(kind, transaction.kind());
		assertEquals(description, transaction.description());
		assertEquals(1, transaction.postings().size());
		ProposedPosting posting = transaction.postings().get(0);
		assertEquals(ACCOUNT, posting.account());
		assertNumber(amount, posting.amount());
		assertNumber(amount, posting.value());
		assertEquals(memo, posting.memo());
		assertNotNull(transaction.sourceLineHash());
		assertEquals(64, transaction.sourceLineHash().length());
	}

	private static void assertSnapshot(ProposedSnapshot snapshot, LocalDate date, String balance) {
		assertEquals(ACCOUNT, snapshot.account());
		assertEquals(date, snapshot.snapshotDate());
		assertNumber(balance, snapshot.totalValue());
		assertEquals(List.of(), snapshot.positions());
	}

	/**
	 * A statement with the section about the closing: bookings with and without counterparty, with
	 * a purpose of no, one and two lines, a negative amount.
	 */
	public void testStatement() throws DocumentParseException {
		assertTrue(ValueParsers.ibanValid(IBAN));
		ParseResult result = parse(ArtificialBankStatement.FIRST);

		assertEquals(STATEMENT, result.documentType());
		Map<String, Object> fields = result.fields();
		assertEquals(new TreeSet<>(List.of("statementDate", "statementNumber", "page", "title", "address",
			"accountType", "accountNumber", "bankCode", "iban", "openingBalance", "openingBalanceDate", "closingBalance",
			"closingAmount", "rowCount")), new TreeSet<>(fields.keySet()));
		assertEquals(LocalDate.of(2031, 3, 31), fields.get("statementDate"));
		assertEquals("1", fields.get("statementNumber"));
		assertEquals("1 von 1", fields.get("page"));
		assertEquals("Quartals-Kontoauszug 2031", fields.get("title"));
		assertEquals(List.of("Erika Mustermann", "und Max Mustermann", "Musterweg 1", "12345 Musterstadt"),
			fields.get("address"));
		assertEquals("Extra-Konto", fields.get("accountType"));
		assertEquals("2233445566", fields.get("accountNumber"));
		assertEquals(ArtificialBankStatement.BANK_CODE, fields.get("bankCode"));
		assertEquals(IBAN, fields.get("iban"));
		assertNumber("1000", fields.get("openingBalance"));
		assertEquals(LocalDate.of(2031, 1, 13), fields.get("openingBalanceDate"));
		assertNumber("2165.71", fields.get("closingBalance"));
		assertNumber("3.21", fields.get("closingAmount"));
		assertNumber("4", fields.get("rowCount"));

		List<ProposedTransaction> transactions = result.transactions();
		assertEquals(4, transactions.size());
		assertTransaction(transactions.get(0), LocalDate.of(2031, 1, 14), null,
			"Zins/Dividende ISIN XX000TEST010 ARTIF TECH", "12.5", "Zins//Dividende WP");
		// The purpose of two lines is one text in the description.
		assertTransaction(transactions.get(1), LocalDate.of(2031, 2, 3), null,
			"Erika Mustermann: Sparrate Februar aus dem Haushaltskonto zweite Zeile des Verwendungszwecks", "1250",
			"Umbuchung");
		assertTransaction(transactions.get(2), LocalDate.of(2031, 2, 17), null, "Max Mustermann: Entnahme",
			"-100", "Umbuchung");
		assertTransaction(transactions.get(3), LocalDate.of(2031, 3, 31), "Interest", "", "3.21", "Abschluss");
		for (ProposedTransaction transaction : transactions) {
			assertFalse(transaction.balanced());
		}
		assertEquals(4, new HashSet<>(keys(result)).size());

		// Both balances frame the statement: the old one at the day before the earliest value date.
		assertEquals(2, result.snapshots().size());
		assertSnapshot(result.snapshots().get(0), LocalDate.of(2031, 1, 13), "1000");
		assertSnapshot(result.snapshots().get(1), LocalDate.of(2031, 3, 31), "2165.71");

		assertPassed(result, CHECKS);
		assertEquals("Alter Saldo + sum of 4 booking(s) = 2165.71 matches Neuer Saldo = 2165.71 (tolerance 0.005)",
			result.check(BALANCE_CHECK).message());
		assertEquals("Abschlussbetrag = 3.21 matches sum of 1 booking(s) 'Abschluss' = 3.21 (tolerance 0.005)",
			result.check(CLOSING_CHECK).message());
		assertEquals("IBAN " + IBAN, result.check("IBAN check digits").message());
	}

	/**
	 * The following statement: no section about the closing, the table at another height, a booking
	 * text of the export of the account, two bookings printed the same.
	 */
	public void testFollowingStatement() throws DocumentParseException {
		ParseResult result = parse(ArtificialBankStatement.SECOND);

		assertEquals("2", result.fields().get("statementNumber"));
		assertNull(result.fields().get("closingAmount"));
		List<ProposedTransaction> transactions = result.transactions();
		assertEquals(3, transactions.size());
		assertTransaction(transactions.get(0), LocalDate.of(2031, 5, 2), "Credit",
			"Artificial Test Bank AG: Kapitalrückzahlung aus WKN TEST01 i. H. v. 0,25 EUR/Anteil", "10.25", "Gutschrift");
		assertTransaction(transactions.get(1), LocalDate.of(2031, 5, 20), null, "Max Mustermann: Entnahme", "-50",
			"Umbuchung");
		assertTransaction(transactions.get(2), LocalDate.of(2031, 5, 20), null, "Max Mustermann: Entnahme", "-50",
			"Umbuchung");
		// Lines printed the same are different bookings with different keys.
		assertEquals(3, new HashSet<>(keys(result)).size());

		assertEquals(2, result.snapshots().size());
		assertSnapshot(result.snapshots().get(0), LocalDate.of(2031, 5, 1), "2165.71");
		assertSnapshot(result.snapshots().get(1), LocalDate.of(2031, 6, 30), "2075.96");
		assertPassed(result, CHECKS);
		assertEquals("no section about the closing of the account", result.check(CLOSING_CHECK).message());
	}

	/**
	 * A statement without bookings proposes its closing balance only: there is no day the opening
	 * balance could be dated at.
	 */
	public void testNoBookings() throws DocumentParseException {
		ParseResult result = parse(ArtificialBankStatement.EMPTY);

		String iban = ValueParsers.germanIban(ArtificialBankStatement.BANK_CODE, "77001234");
		assertEquals(iban, result.fields().get("iban"));
		assertNull(result.fields().get("openingBalanceDate"));
		assertEquals(List.of(), result.transactions());
		assertEquals(1, result.snapshots().size());
		assertEquals(new AccountRef.Iban(iban), result.snapshots().get(0).account());
		assertEquals(LocalDate.of(2032, 9, 30), result.snapshots().get(0).snapshotDate());
		assertNumber("415", result.snapshots().get(0).totalValue());
		assertPassed(result, CHECKS);
	}

	/**
	 * A closing balance that does not follow from the opening balance and the bookings is reported
	 * by the named check; the statement is parsed nevertheless.
	 */
	public void testWrongBalance() throws DocumentParseException {
		ParseResult result = parse(ArtificialBankStatement.WRONG_BALANCE);

		CheckResult check = assertFailed(result, BALANCE_CHECK);
		assertEquals("Alter Saldo + sum of 4 booking(s) = 2165.71 differs from Neuer Saldo = 2265.71 (tolerance 0.005)",
			check.message());
		assertEquals(List.of(CHECKS), result.checks().stream().map(CheckResult::name).toList());
		assertEquals(4, result.transactions().size());
		assertNumber("2265.71", result.snapshots().get(1).totalValue());

		// A missing booking is the same failure.
		ArtificialBankStatement first = ArtificialBankStatement.FIRST;
		result = parse(first.withBookings(first.bookings().subList(0, 3)).withClosingAmount(null));
		assertFailed(result, BALANCE_CHECK);
	}

	/**
	 * The other checks: a balance below the table that is not the one of the header, a closing
	 * amount that is not the booking of the closing, a booking after the date of the statement,
	 * balances in another unit.
	 */
	public void testOtherChecks() throws DocumentParseException {
		ArtificialBankStatement first = ArtificialBankStatement.FIRST;

		ParseResult result = parse(first.withTableBalance("2.165,17"));
		assertEquals("Neuer Saldo below the table = 2165.17 differs from Neuer Saldo of the header = 2165.71 "
			+ "(tolerance 0.005)", assertFailed(result, TABLE_CHECK).message());

		result = parse(first.withClosingAmount("3,12"));
		assertEquals("Abschlussbetrag = 3.12 differs from sum of 1 booking(s) 'Abschluss' = 3.21 (tolerance 0.005)",
			assertFailed(result, CLOSING_CHECK).message());

		result = parse(first.withDate("30.03.2031"));
		assertEquals("1 of 4 booking(s) after 30.03.2031",
			assertFailed(result, "bookings up to the statement date").message());

		result = DocumentParser.getInstance().parse(STATEMENT,
			first.layout("USD", ArtificialBankStatement.BANK_CODE).toPdf());
		assertEquals("other units of the balances: USD", assertFailed(result, "amounts in EUR").message());
	}

	/**
	 * A statement that continues another one has other keys; a statement that repeats the last
	 * booking of the one before has the same key for it, so that the booking is booked once.
	 */
	public void testOverlappingStatements() throws DocumentParseException {
		List<String> first = keys(parse(ArtificialBankStatement.FIRST));
		List<String> second = keys(parse(ArtificialBankStatement.SECOND));
		List<String> overlapping = keys(parse(ArtificialBankStatement.SECOND_OVERLAPPING));

		List<String> all = new ArrayList<>(first);
		all.addAll(second);
		assertEquals(7, new HashSet<>(all).size());

		assertEquals(4, overlapping.size());
		assertEquals(first.get(3), overlapping.get(0));
		assertEquals(second, overlapping.subList(1, 4));

		// A further line printed like two others adds exactly one key.
		ArtificialBankStatement base = ArtificialBankStatement.SECOND;
		List<Booking> more = new ArrayList<>(base.bookings());
		more.add(ArtificialBankStatement.WITHDRAWAL_Q2);
		List<String> longer = keys(parse(base.withBookings(more)));
		assertEquals(second, longer.subList(0, 3));
		assertFalse(second.contains(longer.get(3)));

		// The key depends on the account.
		ArtificialBankStatement other = new ArtificialBankStatement(base.date(), base.number(), "77001234",
			base.oldBalance(), base.newBalance(), base.tableBalance(), base.bookings(), null, 0f);
		List<String> otherKeys = keys(parse(other));
		assertEquals(3, otherKeys.size());
		for (String key : otherKeys) {
			assertFalse(second.contains(key));
		}

		// The key does not depend on the position of the table on the page.
		ArtificialBankStatement moved = new ArtificialBankStatement(base.date(), base.number(), base.account(),
			base.oldBalance(), base.newBalance(), base.tableBalance(), base.bookings(), null, 0f);
		assertEquals(second, keys(parse(moved)));
	}

	public void testDeterministic() throws DocumentParseException {
		for (ArtificialBankStatement fixture : List.of(ArtificialBankStatement.FIRST, ArtificialBankStatement.SECOND,
			ArtificialBankStatement.WRONG_BALANCE, ArtificialBankStatement.EMPTY)) {
			ParseResult result = assertDeterministic(STATEMENT, fixture.toPdf(), null);
			// Another generation of the PDF has other bytes and the same result.
			assertEquals(result, parse(fixture));
		}
	}

	/**
	 * The document type is detected by trying every script: the script refuses the documents of the
	 * other types, and the scripts of the other types refuse a statement.
	 */
	public void testMutualRefusal() {
		Map<String, byte[]> others = Map.of(
			"buy settlement (savings plan)", ArtificialBuySettlement.SAVINGS_PLAN.toPdf(),
			"buy settlement (single order)", ArtificialBuySettlement.SINGLE_ORDER.toPdf(),
			"buy settlement (inconsistent)", ArtificialBuySettlement.INCONSISTENT.toPdf(),
			"holdings", ArtificialHoldings.SINGLE.toPdf(),
			"holdings (shifted)", ArtificialHoldings.SHIFTED.toPdf(),
			"holdings (inconsistent)", ArtificialHoldings.INCONSISTENT.toPdf(),
			"depot statement (two pages)", ArtificialDepotStatement.TWO_PAGES.toPdf(),
			"depot statement (one page)", ArtificialDepotStatement.ONE_PAGE.toPdf(),
			"depot statement (wrong total)", ArtificialDepotStatement.WRONG_TOTAL.toPdf());
		for (Map.Entry<String, byte[]> other : others.entrySet()) {
			DocumentParseException ex = assertFails(Reason.EVALUATION_FAILED, STATEMENT, other.getValue(), null);
			assertEquals(other.getKey(), "The document does not fit the parser for 'ING:Kontoauszug': "
				+ "Anchor not found: 'Auszugsnummer'", ex.getMessage());
		}
		for (byte[] csv : List.of(ArtificialAccountCsv.EXPORT.toBytes(), ArtificialIbanAccountCsv.EXPORT.toBytes())) {
			assertFails(Reason.EVALUATION_FAILED, STATEMENT, csv, "Umsatzanzeige.csv");
		}

		List<String> types = ParserScripts.documentTypes();
		assertEquals(List.of("ING:Bestandsdetails", "ING:Jahresdepotauszug", "ING:Kontoauszug", "ING:Umsatzanzeige",
			"ING:Wertpapierabrechnung"), types);
		for (ArtificialBankStatement fixture : List.of(ArtificialBankStatement.FIRST, ArtificialBankStatement.SECOND,
			ArtificialBankStatement.WRONG_BALANCE, ArtificialBankStatement.EMPTY)) {
			byte[] pdf = fixture.toPdf();
			for (String type : types) {
				if (!type.equals(STATEMENT)) {
					assertFails(Reason.EVALUATION_FAILED, type, pdf, "Kontoauszug.pdf");
				}
			}
		}
	}

	/**
	 * A document of another kind, and a statement that lacks a part, fail naming what is missing.
	 */
	public void testDocumentDoesNotFit() {
		String prefix = "The document does not fit the parser for 'ING:Kontoauszug': ";
		DocumentParseException ex = assertFails(Reason.EVALUATION_FAILED, STATEMENT,
			ArtificialDepotStatement.ONE_PAGE.toPdf(), "depot.pdf");
		assertEquals(prefix + "Anchor not found: 'Auszugsnummer'", ex.getMessage());

		// The header alone is no statement.
		ArtificialPdf headerOnly = new ArtificialPdf().text(311.7f, 171.3f, "Datum").text(500f, 171.3f, "31.03.2031")
			.text(311.7f, 183.0f, "Auszugsnummer").text(540f, 183.0f, "1").text(311.7f, 200.4f, "Alter Saldo")
			.text(500f, 200.4f, "1,00 Euro").text(311.7f, 212.4f, "Neuer Saldo").text(500f, 212.4f, "1,00 Euro")
			.text(311.7f, 229.8f, "Seite").text(520f, 229.8f, "1 von 1");
		ex = assertFails(Reason.EVALUATION_FAILED, STATEMENT, headerOnly.toPdf(), null);
		assertEquals(prefix + "Anchor not found: 'Valuta' below 'Seite'", ex.getMessage());

		// A bank code that is none.
		ex = assertFails(Reason.EVALUATION_FAILED, STATEMENT, ArtificialBankStatement.FIRST.layout("Euro", "9000001")
			.toPdf(), null);
		assertEquals(prefix + "Bank code (8 digits) expected: '9000001'", ex.getMessage());

		// An amount that is no number: a sign behind the amount is not read.
		ArtificialBankStatement first = ArtificialBankStatement.FIRST;
		List<Booking> bookings = new ArrayList<>(first.bookings());
		bookings.set(2, new Booking("17.02.2031", "Umbuchung", "Max Mustermann", List.of("Entnahme"), "100,00-"));
		ex = assertFails(Reason.EVALUATION_FAILED, STATEMENT, first.withBookings(bookings).toPdf(), null);
		assertEquals(prefix + "Decimal number expected: '100,00-'", ex.getMessage());

		// A text file.
		assertFails(Reason.EVALUATION_FAILED, STATEMENT, ArtificialAccountCsv.EXPORT.toBytes(), "export.csv");
	}

	public static Test suite() {
		return ParserTests.suite(TestBankStatementParser.class);
	}
}
