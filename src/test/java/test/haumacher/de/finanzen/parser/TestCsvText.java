/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.parser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import junit.framework.TestCase;

import haumacher.de.finanzen.parser.CsvText;
import haumacher.de.finanzen.parser.DocumentText;
import haumacher.de.finanzen.parser.ParseBlockException;

/**
 * Test of the blocks for text files: {@link DocumentText} for a file that is no PDF and
 * {@link CsvText}, on two layouts: the export {@link ArtificialAccountCsv} (semicolons, every cell
 * quoted and padded, ISO-8859-15, CR LF, key/value lines before the table) and a comma-separated
 * UTF-8 file with a byte order mark, quotes only where needed and a repeated column name.
 */
@SuppressWarnings("javadoc")
public class TestCsvText extends TestCase {

	private static final List<String> COLUMNS = List.of("Buchung", "Valuta", "Auftraggeber/Empfänger",
		"Buchungstext", "Verwendungszweck", "Betrag", "Währung");

	/** The second layout. */
	private static final String COMMA_FILE = "﻿Statement,Test Account\n"
		+ "IBAN: DE89370400440532013000\n"
		+ "\n"
		+ "Date,Text,Amount,Currency,Balance,Currency\n"
		+ "2031-02-01,\"Müller, Erika\",-12.50,EUR,87.50,EUR\n"
		+ "2031-02-02,\"a \"\"quoted\"\" word\nand a second line\",,EUR,87.50,EUR\n"
		+ "\n"
		+ "2031-02-03,last line without line end,1,EUR,88.50,EUR";

	private static void assertFails(String expectedMessage, Runnable block) {
		try {
			block.run();
			fail("Expected failure: " + expectedMessage);
		} catch (ParseBlockException ex) {
			assertEquals(expectedMessage, ex.getMessage());
		}
	}

	private static CsvText export() {
		DocumentText doc = DocumentText.ofText(ArtificialAccountCsv.EXPORT.toBytes());
		return CsvText.parse(doc.text("ISO-8859-15"), ';', '"');
	}

	private static CsvText commaFile() {
		DocumentText doc = DocumentText.ofText(COMMA_FILE.getBytes(StandardCharsets.UTF_8));
		return CsvText.parse(doc.text("UTF-8"), ',', '"');
	}

	public void testTextDocument() throws IOException {
		byte[] bytes = ArtificialAccountCsv.EXPORT.toBytes();
		DocumentText doc = DocumentText.read(bytes, "Umsatzanzeige.csv");
		assertFalse(doc.isPdf());
		assertEquals(List.of(), doc.pages());
		assertEquals(ArtificialAccountCsv.EXPORT.text(), doc.text("ISO-8859-15"));
		// The other charset of the family reads the same umlauts.
		assertEquals(ArtificialAccountCsv.EXPORT.text(), doc.text("ISO-8859-1"));
		// The byte order mark is no part of the text.
		assertTrue(DocumentText.ofText(COMMA_FILE.getBytes(StandardCharsets.UTF_8)).text("UTF-8")
			.startsWith("Statement,"));

		assertFails("The document is a text file, no PDF: it has no pages", () -> doc.page(0));
		// An umlaut of ISO-8859-15 is no valid UTF-8.
		assertFails("The document is no text in the charset UTF-8", () -> doc.text("UTF-8"));
		assertFails("Unknown charset: 'no-such-charset'", () -> doc.text("no-such-charset"));

		// The document does not share the array it was created from.
		bytes[0] = 'X';
		assertEquals(ArtificialAccountCsv.EXPORT.text(), doc.text("ISO-8859-15"));
	}

	public void testFormatDetection() throws IOException {
		byte[] pdf = ArtificialHoldings.SINGLE.toPdf();
		byte[] csv = ArtificialAccountCsv.EXPORT.toBytes();
		assertTrue(DocumentText.looksLikePdf(pdf, null));
		assertTrue(DocumentText.looksLikePdf(pdf, "export.csv"));
		assertFalse(DocumentText.looksLikePdf(csv, null));
		assertFalse(DocumentText.looksLikePdf(csv, "export.csv"));
		assertFalse(DocumentText.looksLikePdf(new byte[0], null));
		// The name decides for a content that does not tell.
		assertTrue(DocumentText.looksLikePdf(csv, "Export.PDF"));

		DocumentText doc = DocumentText.read(pdf, "bestand.pdf");
		assertTrue(doc.isPdf());
		assertEquals(1, doc.pages().size());
		assertFails("The document is a PDF, no text file", () -> doc.text("UTF-8"));
		try {
			DocumentText.read(csv, "export.pdf");
			fail("No PDF.");
		} catch (IOException ex) {
			// Expected.
		}
	}

	public void testRecords() {
		List<List<String>> records = export().records();
		assertEquals(13, records.size());
		// The cells as written, with their padding.
		assertEquals(List.of("Umsatzanzeige vom ", "18.12.2031 00:20"), records.get(0));
		assertEquals(List.of(), records.get(2));
		assertEquals(List.of("Zeitraum: 23.03.2031 - 18.12.2031"), records.get(4));
		assertEquals(COLUMNS, records.get(7));
		assertEquals(7, records.get(8).size());
		assertEquals("ARTIFICIAL TEST BANK       ", records.get(8).get(2));
		// The separator and the quote inside quoted cells.
		assertEquals("Lohn August; Prämie für Überstunden", records.get(10).get(4));
		assertEquals("Miete \"Musterweg 1\" Größe 80 m²", records.get(11).get(4).strip());
		assertEquals("", records.get(12).get(4).strip());

		records = commaFile().records();
		assertEquals(8, records.size());
		assertEquals(List.of("Statement", "Test Account"), records.get(0));
		assertEquals(List.of("2031-02-01", "Müller, Erika", "-12.50", "EUR", "87.50", "EUR"), records.get(4));
		// A line break inside a quoted cell, an empty cell.
		assertEquals(List.of("2031-02-02", "a \"quoted\" word\nand a second line", "", "EUR", "87.50", "EUR"),
			records.get(5));
		assertEquals(List.of(), records.get(6));
		assertEquals("88.50", records.get(7).get(4));

		// Empty cells at the ends of a line, a single empty quoted cell, old line ends.
		assertEquals(List.of(List.of("", "a", ""), List.of(""), List.of(), List.of("b")),
			CsvText.parse(";a;\r\"\"\r\rb\r", ';', '"').records());
		assertEquals(List.of(), CsvText.parse("", ';', '"').records());
		// Another quote character.
		assertEquals(List.of(List.of("a;b", "c\"")), CsvText.parse("'a;b';c\"", ';', '\'').records());

		assertFails("Quoted cell starting in line 2 is not closed", () -> CsvText.parse("a;b\n\"c;d\ne", ';', '"'));
	}

	public void testFields() {
		Map<String, List<String>> fields = export().fields(COLUMNS);
		assertEquals(List.of("Umsatzanzeige vom", "Kunde", "Konto", "Zeitraum", "Kontosaldo"),
			List.copyOf(fields.keySet()));
		assertEquals(List.of("18.12.2031 00:20"), fields.get("Umsatzanzeige vom"));
		assertEquals(List.of("Girokonto: 1234567890"), fields.get("Konto"));
		// A line of one cell with key and value.
		assertEquals(List.of("23.03.2031 - 18.12.2031"), fields.get("Zeitraum"));
		assertEquals(List.of("-849,62", "EUR"), fields.get("Kontosaldo"));

		fields = commaFile().fields(List.of("Date", "Amount"));
		assertEquals(Map.of("Statement", List.of("Test Account"), "IBAN", List.of("DE89370400440532013000")), fields);

		// Without table, all lines are read; the first line of a key wins.
		fields = commaFile().fields(null);
		assertEquals(6, fields.size());
		assertEquals(List.of("Text", "Amount", "Currency", "Balance", "Currency"), fields.get("Date"));
		assertEquals(List.of("Müller, Erika", "-12.50", "EUR", "87.50", "EUR"), fields.get("2031-02-01"));

		assertFails("Table header not found: no line has the columns [Date, Betrag]",
			() -> commaFile().fields(List.of("Date", "Betrag")));
	}

	public void testTable() {
		List<Map<String, String>> rows = export().table(COLUMNS);
		assertEquals(5, rows.size());
		assertEquals(COLUMNS, List.copyOf(rows.get(0).keySet()));
		// The cells without their padding.
		assertEquals(Map.of("Buchung", "12.09.2031", "Valuta", "11.09.2031", "Auftraggeber/Empfänger",
			"ARTIFICIAL TEST BANK", "Buchungstext", "Gutschrift", "Verwendungszweck", "TAGESSUMME TESTBONUS", "Betrag",
			"0,5", "Währung", "EUR"), rows.get(0));
		assertEquals("1.234,56", rows.get(2).get("Betrag"));
		assertEquals("", rows.get(4).get("Verwendungszweck"));
		// Some columns are enough to find the table.
		assertEquals(rows, export().table(List.of("Betrag", "Buchung")));

		rows = commaFile().table(List.of("Date", "Amount"));
		assertEquals(3, rows.size());
		// The second column of a name.
		assertEquals(List.of("Date", "Text", "Amount", "Currency", "Balance", "Currency#2"),
			List.copyOf(rows.get(0).keySet()));
		assertEquals("Müller, Erika", rows.get(0).get("Text"));
		assertEquals("", rows.get(1).get("Amount"));
		// The empty line is no row.
		assertEquals("2031-02-03", rows.get(2).get("Date"));

		assertFails("Table header not found: no line has the columns [Buchung, Saldo]",
			() -> export().table(List.of("Buchung", "Saldo")));
		assertFails("No columns given to find the header row of the table", () -> export().table(List.of()));
		assertFails("Table row 2 has 2 cell(s), the header row has 3: [a, b, c]",
			() -> CsvText.parse("a;b;c\n1;2;3\n4;5\n", ';', '"').table(List.of("a")));
	}
}
