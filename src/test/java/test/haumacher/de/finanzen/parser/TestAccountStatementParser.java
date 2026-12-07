/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.parser;

import static test.haumacher.de.finanzen.parser.ParserTests.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import junit.framework.Test;

import test.com.top_logic.basic.BasicTestCase;

import haumacher.de.finanzen.parser.DocumentParseException;
import haumacher.de.finanzen.parser.DocumentParseException.Reason;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * Test of the parser script for <code>ING:Umsatzanzeige</code> shipped with the application, against
 * the artificial fixtures {@link ArtificialAccountCsv}.
 *
 * <p>
 * The test evaluates TL-Script and therefore starts the knowledge base and the model service, which
 * takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestAccountStatementParser extends BasicTestCase {

	private static final String EXPORT = "ING:Umsatzanzeige";

	private static final AccountRef ACCOUNT = new AccountRef.Iban(ArtificialAccountCsv.IBAN);

	private static final String[] CHECKS = { "amounts in EUR", "bookings within the period" };

	private static ParseResult parse(ArtificialAccountCsv fixture) throws DocumentParseException {
		return DocumentParser.getInstance().parse(EXPORT, fixture.toBytes(), "Umsatzanzeige.csv");
	}

	private static List<String> keys(ParseResult result) {
		return result.transactions().stream().map(ProposedTransaction::sourceLineHash).toList();
	}

	private static void assertTransaction(ProposedTransaction transaction, LocalDate executedAt, LocalDate valueDate,
			String kind, String description, String amount, String memo) {
		assertEquals(executedAt, transaction.executedAt());
		assertEquals(valueDate, transaction.valueDate());
		assertEquals(kind, transaction.kind());
		assertEquals(description, transaction.description());
		// One posting on the current account; the other side is not proposed.
		assertEquals(1, transaction.postings().size());
		ProposedPosting posting = transaction.postings().get(0);
		assertEquals(ACCOUNT, posting.account());
		assertNumber(amount, posting.amount());
		assertNumber(amount, posting.value());
		assertEquals(memo, posting.memo());
		assertFalse(transaction.balanced());
		assertTrue(transaction.sourceLineHash(), transaction.sourceLineHash().matches("[0-9a-f]{64}"));
	}

	public void testExport() throws DocumentParseException {
		ParseResult result = parse(ArtificialAccountCsv.EXPORT);

		assertEquals(EXPORT, result.documentType());
		Map<String, Object> fields = result.fields();
		assertEquals(new TreeSet<>(List.of("exportedAt", "customer", "accountType", "accountNumber", "iban",
			"periodStart", "periodEnd", "balance", "balanceCurrency", "balanceDate", "rowCount")),
			new TreeSet<>(fields.keySet()));
		assertEquals(LocalDateTime.of(2031, 12, 18, 0, 20), fields.get("exportedAt"));
		assertEquals("Erika Mustermann", fields.get("customer"));
		assertEquals("Girokonto", fields.get("accountType"));
		assertEquals("1234567890", fields.get("accountNumber"));
		assertEquals("DE70500105171234567890", fields.get("iban"));
		assertEquals(LocalDate.of(2031, 3, 23), fields.get("periodStart"));
		assertEquals(LocalDate.of(2031, 12, 18), fields.get("periodEnd"));
		assertNumber("-849.62", fields.get("balance"));
		assertEquals("EUR", fields.get("balanceCurrency"));
		assertEquals(LocalDate.of(2031, 12, 18), fields.get("balanceDate"));
		assertNumber("5", fields.get("rowCount"));

		// A transaction per line, in the order of the file.
		List<ProposedTransaction> transactions = result.transactions();
		assertEquals(5, transactions.size());
		assertTransaction(transactions.get(0), LocalDate.of(2031, 9, 12), LocalDate.of(2031, 9, 11), "Credit",
			"ARTIFICIAL TEST BANK: TAGESSUMME TESTBONUS", "0.5", "Gutschrift");
		// The lines of the purpose are joined, the money leaves the account.
		assertTransaction(transactions.get(1), LocalDate.of(2031, 9, 12), LocalDate.of(2031, 9, 10), "DirectDebit",
			"VISA TESTMARKT MUSTERSTADT: NR000000000 MUSTERSTADT KAUFUMSATZ 08.09 20.43 UHR", "-84.68",
			"Lastschrifteinzug");
		// Umlauts, the separator inside a quoted cell, a thousands separator, an unmapped booking text.
		assertTransaction(transactions.get(2), LocalDate.of(2031, 8, 29), LocalDate.of(2031, 8, 29), null,
			"Müller & Söhne GmbH: Lohn August; Prämie für Überstunden", "1234.56", "Gehalt/Rente");
		// A quote inside a quoted cell.
		assertTransaction(transactions.get(3), LocalDate.of(2031, 8, 1), LocalDate.of(2031, 8, 1), "Transfer",
			"Mustermann, Erika: Miete \"Musterweg 1\" Größe 80 m²", "-2500", "Überweisung");
		// No purpose.
		assertTransaction(transactions.get(4), LocalDate.of(2031, 6, 9), LocalDate.of(2031, 6, 9), "Credit",
			"MUSTERMANN, MAX", "500", "Gutschrift");

		// The balance at the day of the export.
		assertEquals(List.of(new ProposedSnapshot(ACCOUNT, LocalDate.of(2031, 12, 18), num("-849.62"), List.of())),
			result.snapshots());

		assertPassed(result, CHECKS);
	}

	/**
	 * A line has the same key in every export that contains it: the same file read twice, and a later
	 * export with new lines and without the oldest one.
	 */
	public void testKeysAcrossExports() throws DocumentParseException {
		List<String> keys = keys(parse(ArtificialAccountCsv.EXPORT));
		assertEquals(5, new HashSet<>(keys).size());
		assertEquals(keys, keys(parse(ArtificialAccountCsv.EXPORT)));

		ParseResult later = parse(ArtificialAccountCsv.LATER_EXPORT);
		List<String> laterKeys = keys(later);
		assertEquals(6, laterKeys.size());
		assertEquals(6, new HashSet<>(laterKeys).size());
		// The four lines both exports have, at other places of the file.
		assertEquals(keys.subList(0, 4), laterKeys.subList(2, 6));
		// The new lines are new, also the credit that differs from an old one by its dates only.
		assertFalse(keys.contains(laterKeys.get(0)));
		assertFalse(keys.contains(laterKeys.get(1)));
		// The oldest line is not part of the later export.
		assertFalse(laterKeys.contains(keys.get(4)));

		assertNumber("-899.12", later.snapshots().get(0).totalValue());
		assertEquals(LocalDate.of(2032, 1, 5), later.snapshots().get(0).snapshotDate());
		assertPassed(later, CHECKS);

		// The padding and the line ends of the export do not matter.
		String compact = ArtificialAccountCsv.EXPORT.text().replaceAll(" +\"(;|\r)", "\"$1").replace("\r\n", "\n");
		assertEquals(keys, keys(DocumentParser.getInstance().parse(EXPORT,
			compact.getBytes(ArtificialAccountCsv.CHARSET), null)));

		// The same lines of another account are other lines.
		ArtificialAccountCsv export = ArtificialAccountCsv.EXPORT;
		ParseResult other = parse(new ArtificialAccountCsv(export.exportedAt(), "42", export.period(),
			export.balance(), export.currency(), export.rows()));
		assertEquals(new AccountRef.Iban("DE57500105170000000042"), other.transactions().get(0).postings().get(0).account());
		for (String key : keys(other)) {
			assertFalse(keys.contains(key));
		}
	}

	/**
	 * Lines that are equal in every column are different bookings: they get different keys, the
	 * same ones in every export that has all of them, and an export with a further equal line adds
	 * one key.
	 */
	public void testEqualLines() throws DocumentParseException {
		ArtificialAccountCsv.Row bonus = ArtificialAccountCsv.BONUS;
		ArtificialAccountCsv.Row card = ArtificialAccountCsv.CARD;
		ArtificialAccountCsv export = ArtificialAccountCsv.EXPORT;

		List<String> single = keys(parse(export.withRows(List.of(bonus, card))));
		List<String> twice = keys(parse(export.withRows(List.of(bonus, card, bonus))));
		assertEquals(3, new HashSet<>(twice).size());
		// The first of the equal lines has the key of the line when it is alone.
		assertEquals(single, twice.subList(0, 2));

		// The same lines in another order: the same keys for the equal lines, in the order of the file.
		List<String> reordered = keys(parse(export.withRows(List.of(bonus, bonus, card))));
		assertEquals(List.of(twice.get(0), twice.get(2), twice.get(1)), reordered);
		assertEquals(new HashSet<>(twice), new HashSet<>(reordered));

		// A third equal line adds one key and keeps the others.
		List<String> thrice = keys(parse(export.withRows(List.of(bonus, bonus, card, bonus))));
		assertEquals(4, new HashSet<>(thrice).size());
		assertTrue(thrice.containsAll(twice));
	}

	/**
	 * An export of an earlier period states the balance of the day of the export: it is no balance
	 * of the last day of the period and therefore no snapshot.
	 */
	public void testEarlierPeriod() throws DocumentParseException {
		ArtificialAccountCsv export = ArtificialAccountCsv.EXPORT;
		ParseResult result = parse(new ArtificialAccountCsv(export.exportedAt(), export.accountNumber(),
			"01.06.2031 - 30.09.2031", "17,00", export.currency(), export.rows()));
		assertEquals(List.of(), result.snapshots());
		assertNumber("17", result.fields().get("balance"));
		assertEquals(LocalDate.of(2031, 12, 18), result.fields().get("balanceDate"));
		assertEquals(5, result.transactions().size());
		assertPassed(result, CHECKS);
	}

	public void testFailedChecks() throws DocumentParseException {
		ArtificialAccountCsv export = ArtificialAccountCsv.EXPORT;

		// A line before the exported period.
		ParseResult result = parse(new ArtificialAccountCsv(export.exportedAt(), export.accountNumber(),
			"01.07.2031 - 18.12.2031", export.balance(), export.currency(), export.rows()));
		assertEquals("1 of 5 booking(s) outside 01.07.2031 - 18.12.2031",
			assertFailed(result, "bookings within the period").message());
		assertEquals(5, result.transactions().size());

		// A line in another currency.
		ArtificialAccountCsv.Row card = ArtificialAccountCsv.CARD;
		result = parse(export.withRows(List.of(ArtificialAccountCsv.BONUS, new ArtificialAccountCsv.Row(card.booking(),
			card.valueDate(), card.counterparty(), card.bookingText(), card.purpose(), card.amount(), "USD"))));
		assertEquals("other currencies: USD", assertFailed(result, "amounts in EUR").message());
	}

	public void testDocumentDoesNotFit() {
		// Another CSV file.
		byte[] other = "\"Datum\";\"Text\";\"Betrag\"\r\n\"01.02.2031\";\"Test\";\"1,00\"\r\n"
			.getBytes(ArtificialAccountCsv.CHARSET);
		DocumentParseException ex = assertFails(Reason.EVALUATION_FAILED, EXPORT, other, "other.csv");
		assertEquals("The document does not fit the parser for 'ING:Umsatzanzeige': Table header not found: "
			+ "no line has the columns [Buchung, Valuta, Auftraggeber/Empfänger, Buchungstext, Verwendungszweck, "
			+ "Betrag, Währung]", ex.getMessage());

		// The table without the lines before it.
		String text = ArtificialAccountCsv.EXPORT.text();
		byte[] tableOnly = text.substring(text.indexOf("\"Buchung\"")).getBytes(ArtificialAccountCsv.CHARSET);
		ex = assertFails(Reason.EVALUATION_FAILED, EXPORT, tableOnly, "table.csv");
		assertTrue(ex.getMessage(), ex.getMessage().endsWith("Field not found: 'Umsatzanzeige vom'"));

		// An amount that is no number.
		byte[] broken = text.replace("\"-84,68\"", "\"84.68-\"").getBytes(ArtificialAccountCsv.CHARSET);
		ex = assertFails(Reason.EVALUATION_FAILED, EXPORT, broken, "broken.csv");
		assertTrue(ex.getMessage(), ex.getMessage().endsWith("Decimal number expected: '84.68-'"));

		// A line with a cell too few.
		byte[] shortLine = text.replace(";\"0,5\";\"EUR\"", ";\"0,5\"").getBytes(ArtificialAccountCsv.CHARSET);
		ex = assertFails(Reason.EVALUATION_FAILED, EXPORT, shortLine, "short.csv");
		assertTrue(ex.getMessage(), ex.getMessage().contains("Table row 1 has 6 cell(s), the header row has 7"));

		// The file in another charset: the umlauts of the header row are not found.
		ex = assertFails(Reason.EVALUATION_FAILED, EXPORT, text.getBytes(StandardCharsets.UTF_8), "utf8.csv");
		assertTrue(ex.getMessage(), ex.getMessage().contains("Table header not found"));

		// A PDF is no text file, whatever the API is told.
		ex = assertFails(Reason.EVALUATION_FAILED, EXPORT, ArtificialHoldings.SINGLE.toPdf(), "Umsatzanzeige.csv");
		assertTrue(ex.getMessage(), ex.getMessage().endsWith("The document is a PDF, no text file"));
		try {
			DocumentParser.getInstance().parse(EXPORT, ArtificialAccountCsv.EXPORT.toBytes());
			fail("The API for PDFs reads no text file.");
		} catch (DocumentParseException problem) {
			assertEquals(Reason.UNREADABLE_DOCUMENT, problem.getReason());
		}
	}

	/**
	 * The blocks for text files called from a script on a second layout: a comma-separated UTF-8
	 * file without lines before the table; and the blocks the shipped scripts do not use.
	 */
	public void testBlocksFromScript() throws DocumentParseException {
		String script = """
			doc -> {
				csv = $doc.finCsv("UTF-8", ",", "'");
				rows = $csv.finCsvTable(["Date", "Amount"]).finKeyRows(["Date", "Text", "Amount"]);
				{
					"fields": {
						"header": $csv.finCsvFields(["Date"]),
						"all": $csv.finCsvFields().keySet().size(),
						"texts": $rows.map(row -> $row["Text"]),
						"sum": $rows.map(row -> $row["Amount"].finDecimal()).sum(),
						"keys": $rows.map(row -> $row["rowKey"]),
						"days": finDays(finDate("28.02.2032"), finDate("01.03.2032")),
						"daysBack": finDays(finDate("01.03.2032"), finDate("28.02.2032")),
						"iban": $csv.finCsvFields(["Date"]).finField("IBAN").firstElement().finIban().finIbanValid(),
						"noIban": "DE00123456789012345678".finIbanValid(),
						"isin": "US0378331005".finIsinValid()
					},
					"checks": []
				}
			}
			""";
		DocumentParser parser = new DocumentParser(type -> "TEST:Csv".equals(type) ? script : null);
		byte[] file = ("IBAN,DE89 3704 0044 0532 0130 00\n\nDate,Text,Amount\n01.02.2031,'Müller, Erika','-12,50'\n"
			+ "02.02.2031,\"Test\",'1.000,00'\n02.02.2031,\"Test\",'1.000,00'\n").getBytes(StandardCharsets.UTF_8);
		Map<String, Object> fields = parser.parse("TEST:Csv", file, "test.csv").fields();
		assertEquals(Map.of("IBAN", List.of("DE89 3704 0044 0532 0130 00")), fields.get("header"));
		// The first line of a key wins: two lines start with the same date.
		assertNumber("4", fields.get("all"));
		// The double quote is no quote of this file.
		assertEquals(List.of("Müller, Erika", "\"Test\"", "\"Test\""), fields.get("texts"));
		assertNumber("1987.5", fields.get("sum"));
		List<?> rowKeys = (List<?>) fields.get("keys");
		assertEquals(3, new HashSet<>(rowKeys).size());
		assertNumber("2", fields.get("days"));
		assertNumber("-2", fields.get("daysBack"));
		assertEquals(Boolean.TRUE, fields.get("iban"));
		assertEquals(Boolean.FALSE, fields.get("noIban"));
		assertEquals(Boolean.TRUE, fields.get("isin"));

		// A separator of more than one character.
		DocumentParser broken = new DocumentParser(
			type -> "doc -> {\"fields\": {\"n\": $doc.finCsv('UTF-8', ';;').finCsvFields().size()}, \"checks\": []}");
		try {
			broken.parse("TEST:Csv", file, "test.csv");
			fail("No separator.");
		} catch (DocumentParseException ex) {
			assertEquals(Reason.EVALUATION_FAILED, ex.getReason());
			assertTrue(ex.getMessage(), ex.getMessage().endsWith("One character expected as separator: ';;'"));
		}
	}

	public void testDeterministic() throws DocumentParseException {
		for (ArtificialAccountCsv fixture : List.of(ArtificialAccountCsv.EXPORT, ArtificialAccountCsv.LATER_EXPORT)) {
			assertDeterministic(EXPORT, fixture.toBytes(), "Umsatzanzeige.csv");
		}
	}

	public static Test suite() {
		return ParserTests.suite(TestAccountStatementParser.class);
	}
}
