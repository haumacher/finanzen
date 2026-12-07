/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv.Row;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.BookingTexts;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * Acceptance test of "one booking, several sources": the same bookings of an account arrive as
 * export in the old CSV layout (upper case, counterparty cut to 27 characters, purpose in padded
 * blocks, umlauts transliterated, amounts without trailing zeros), as export in the new CSV layout
 * and as PDF statement (mixed case, full texts, value date only, a key scheme of its own) and are
 * booked once, in every order. All values are invented.
 *
 * <p>
 * The PDF statement is a hand-built parser result of that shape. The test starts the knowledge base
 * and the model service and imports generated CSV exports through the parser script in several
 * orders, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestOneBookingSeveralSources extends AbstractFinanzenTest {

	private static final String PDF = "ING:Kontoauszug";

	/** A booking as the bank knows it. */
	private record Booking(String booking, String valueDate, String counterparty, String bookingText, String purpose,
			String amount) {

		/** The line of the new CSV layout: the texts as they are, the amount with two decimals. */
		Row full() {
			return new Row(booking, valueDate, counterparty, bookingText, purpose, german(amount, true));
		}

		/** The line of the old CSV layout. */
		Row old() {
			return new Row(booking, valueDate, cut(upper(counterparty), 27), bookingText, blocks(upper(purpose), 27),
				german(amount, false));
		}

		/** The line of the PDF statement: one date, counterparty and purpose as printed. */
		ProposedTransaction pdf(int line, String key) {
			Map<String, Object> attributes = new LinkedHashMap<>();
			attributes.put("valueDate", day(valueDate));
			attributes.put("counterparty", counterparty);
			attributes.put("purpose", purpose.isEmpty() ? null : purpose);
			attributes.put("bookingText", bookingText);
			attributes.values().removeIf(value -> value == null);
			ProposedPosting posting = new ProposedPosting(new AccountRef.Iban(ArtificialAccountCsv.IBAN),
				new BigDecimal(amount), new BigDecimal(amount), null, key, Integer.valueOf(line), attributes);
			return new ProposedTransaction(day(valueDate), null, counterparty, List.of(posting));
		}
	}

	private static final Booking BAKERY = new Booking("12.09.2031", "10.09.2031",
		"Bäckerei Müller & Söhne Großhandel GmbH", "Lastschrift",
		"Rechnung 4711 vom 01.09. Kundennummer 123456 Brötchen-Abo für September", "-84.60");

	private static final Booking POWER = new Booking("12.09.2031", "11.09.2031", "Stadtwerke Musterstadt",
		"Lastschrift", "Abschlag Strom September, Vertragskonto 0000123", "-50.00");

	private static final Booking SALARY = new Booking("29.08.2031", "29.08.2031", "Erfundene Maschinenbau AG",
		"Gehalt/Rente", "Lohn August", "2500.00");

	private static final Booking RENT = new Booking("01.09.2031", "01.09.2031", "Mustermann, Erika", "Überweisung",
		"Miete September Musterweg 1", "-700.00");

	/** The bookings, the newest first as the exports list them. */
	private static final List<Booking> BOOKINGS = List.of(BAKERY, POWER, RENT, SALARY);

	private static final String PERIOD = "01.08.2031 - 30.09.2031";

	private DocumentImporter _importer;

	private TLObject _giro;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_importer = new DocumentImporter();
		_giro = account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);
	}

	// The writing of the formats.

	private static String upper(String text) {
		return text.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss").replace("Ä", "AE")
			.replace("Ö", "OE").replace("Ü", "UE").toUpperCase(Locale.ROOT);
	}

	private static String cut(String text, int width) {
		return text.length() <= width ? text : text.substring(0, width);
	}

	/** The text in blocks of the given width, each but the last followed by padding. */
	private static String blocks(String text, int width) {
		StringBuilder out = new StringBuilder();
		for (int start = 0; start < text.length(); start += width) {
			if (start > 0) {
				out.append("   ");
			}
			out.append(text, start, Math.min(text.length(), start + width));
		}
		return out.toString();
	}

	private static String german(String amount, boolean decimals) {
		BigDecimal value = new BigDecimal(amount);
		String pattern = decimals ? "#,##0.00" : "#,##0.##";
		return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.GERMANY)).format(value);
	}

	private static LocalDate day(String german) {
		return LocalDate.of(Integer.parseInt(german.substring(6)), Integer.parseInt(german.substring(3, 5)),
			Integer.parseInt(german.substring(0, 2)));
	}

	private static byte[] oldLayout(List<Booking> bookings) {
		// The period ends before the day of the export: the file proposes no snapshot.
		return new ArtificialAccountCsv("18.12.2031 00:20", "1234567890", PERIOD, "0", "EUR",
			bookings.stream().map(Booking::old).toList()).toBytes();
	}

	private static byte[] newLayout(List<Booking> bookings) {
		BigDecimal balance = BigDecimal.ZERO;
		for (Booking booking : bookings) {
			balance = balance.add(new BigDecimal(booking.amount()));
		}
		return ArtificialIbanAccountCsv.descending("18.12.2031 00:20", PERIOD,
			german(balance.toPlainString(), true), bookings.stream().map(Booking::full).toList()).toBytes();
	}

	/** The PDF statement lists the oldest booking first and numbers its lines. */
	private static ParseResult pdf(List<Booking> newestFirst) {
		List<ProposedTransaction> lines = new ArrayList<>();
		for (int n = newestFirst.size() - 1, line = 1; n >= 0; n--, line++) {
			lines.add(newestFirst.get(n).pdf(line, "pdf:2031-09:" + line));
		}
		return result(PDF, lines);
	}

	private static ParseResult result(String documentType, List<ProposedTransaction> lines) {
		return new ParseResult(documentType, "sha256:test", Map.of(), lines, List.of(), List.of());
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

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	private static void assertParsed(TLObject document) {
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertNull(error(document));
	}

	private TLObject posting(Booking booking) {
		List<TLObject> found = Fin.referers(_giro, "Posting", "account").stream()
			.filter(p -> BookingTexts.agree(booking.counterparty(), (String) p.tValueByName("counterparty"))
				&& new BigDecimal(booking.amount()).compareTo(BigDecimal.valueOf(number(p, "amount"))) == 0)
			.map(p -> (TLObject) p).toList();
		assertEquals(booking.toString(), 1, found.size());
		return found.get(0);
	}

	/** Everything the books say about the postings, to see that an import changed nothing. */
	private static String books() {
		Map<String, String> lines = new TreeMap<>();
		for (TLObject posting : Fin.all("Posting")) {
			StringBuilder out = new StringBuilder();
			for (String attribute : ProposedPosting.BANK_ATTRIBUTES.keySet()) {
				out.append(attribute).append('=').append(posting.tValueByName(attribute)).append(';');
			}
			out.append(number(posting, "amount")).append(';').append(posting.tValueByName("memo")).append(';');
			for (TLObject source : PostingSources.of(posting)) {
				out.append(((TLObject) source.tValueByName("document")).tValueByName("fileName")).append('#')
					.append(source.tValueByName("line")).append('#').append(source.tValueByName("lineHash")).append('#')
					.append(source.tValueByName("documentType")).append(';');
			}
			TLObject transaction = posting.tContainer();
			out.append(transaction.tValueByName("executedAt")).append(';').append(transaction.tValueByName("description"))
				.append(';').append(status(transaction, "balanceStatus")).append(';').append(postings(transaction).size());
			lines.put(out.toString(), "");
		}
		return Fin.all("Posting").size() + " postings\n" + String.join("\n", lines.keySet());
	}

	// Three formats, every order.

	private TLObject importSource(char source) {
		switch (source) {
			case 'O':
				return _importer.upload("old.csv", "text/csv", oldLayout(BOOKINGS));
			case 'N':
				return _importer.upload("new.csv", "text/csv", newLayout(BOOKINGS));
			default:
				TLObject document = document("statement.pdf");
				_importer.book(document, pdf(BOOKINGS));
				return document;
		}
	}

	private void reImport(char source, TLObject document) {
		if (source == 'P') {
			_importer.book(document, pdf(BOOKINGS));
		} else {
			_importer.importDocument(document);
		}
	}

	private void assertOnePostingPerBooking(String order) {
		List<TLObject> documents = new ArrayList<>();
		for (char source : order.toCharArray()) {
			TLObject document = importSource(source);
			documents.add(document);
			assertParsed(document);
			assertEquals(order + " after " + source, BOOKINGS.size(), Fin.all("Posting").size());
			assertEquals(BOOKINGS.size(), Fin.all("Transaction").size());
			assertEquals("Every document states all bookings.", BOOKINGS.size(),
				PostingSources.transactionsOf(document).size());
		}

		for (Booking booking : BOOKINGS) {
			TLObject posting = posting(booking);
			// The attributes of all sources, the complete texts.
			assertEquals(booking.counterparty(), posting.tValueByName("counterparty"));
			assertEquals(booking.purpose(), posting.tValueByName("purpose"));
			assertEquals(booking.bookingText(), posting.tValueByName("bookingText"));
			assertEquals(day(booking.booking()), Fin.day((Date) posting.tValueByName("bookingDate")));
			assertEquals(day(booking.valueDate()), Fin.day((Date) posting.tValueByName("valueDate")));
			assertNotNull("The balance per line of the new layout.", posting.tValueByName("statedBalance"));
			assertEquals(Double.parseDouble(booking.amount()), number(posting, "value"), 0.0);
			// One source per document, the first one being the document booked from.
			assertEquals(documents, sourceDocuments(posting));
			assertEquals(3, PostingSources.keys(posting).size());
			assertEquals(1, postings(posting.tContainer()).size());
		}
		assertEquals(0.0, Fin.referers(_giro, "Posting", "account").stream().mapToDouble(p -> number(p, "value")).sum()
			- 1665.40, 0.001);

		// The re-import of any source changes nothing.
		String books = books();
		for (int n = order.length() - 1; n >= 0; n--) {
			reImport(order.charAt(n), documents.get(n));
			assertParsed(documents.get(n));
			assertEquals(order + ": re-import of " + order.charAt(n), books, books());
		}
		for (int n = 0; n < order.length(); n++) {
			reImport(order.charAt(n), documents.get(n));
			assertEquals(books, books());
		}
	}

	public void testOldCsvThenNewCsvThenPdf() {
		assertOnePostingPerBooking("ONP");
	}

	public void testPdfThenOldCsvThenNewCsv() {
		assertOnePostingPerBooking("PON");
	}

	public void testNewCsvThenPdfThenOldCsv() {
		assertOnePostingPerBooking("NPO");
	}

	public void testPdfThenNewCsvThenOldCsv() {
		assertOnePostingPerBooking("PNO");
	}

	/** The formats really write the bookings differently: their keys differ. */
	public void testTheFormatsHaveDifferentKeys() {
		_importer.upload("old.csv", "text/csv", oldLayout(BOOKINGS));
		TLObject bakery = posting(BAKERY);
		String oldKey = sourceKey(bakery);
		assertEquals("BAECKEREI MUELLER & SOEHNE", bakery.tValueByName("counterparty"));
		assertEquals(-84.6, number(bakery, "amount"), 0.0);

		_importer.upload("new.csv", "text/csv", newLayout(BOOKINGS));
		assertEquals(2, PostingSources.keys(bakery).size());
		assertTrue(PostingSources.keys(bakery).contains(oldKey));
		assertEquals(BAKERY.counterparty(), bakery.tValueByName("counterparty"));
	}

	// Hand-built lines.

	private static ProposedTransaction line(String key, int number, LocalDate valueDate, LocalDate bookingDate,
			String amount, String counterparty, String purpose) {
		Map<String, Object> attributes = new LinkedHashMap<>();
		attributes.put("valueDate", valueDate);
		attributes.put("bookingDate", bookingDate);
		attributes.put("counterparty", counterparty);
		attributes.put("purpose", purpose);
		attributes.values().removeIf(value -> value == null);
		ProposedPosting posting = new ProposedPosting(new AccountRef.Iban(ArtificialAccountCsv.IBAN),
			new BigDecimal(amount), new BigDecimal(amount), null, key, Integer.valueOf(number), attributes);
		return new ProposedTransaction(bookingDate != null ? bookingDate : valueDate, null, counterparty,
			List.of(posting));
	}

	private static final LocalDate DAY = LocalDate.of(2033, 3, 10);

	private static final LocalDate BOOKED = LocalDate.of(2033, 3, 11);

	private static ProposedTransaction csv(String key, int number, String amount, String counterparty,
			String purpose) {
		return line("csv:" + key, number, DAY, BOOKED, amount, counterparty, purpose);
	}

	private static ProposedTransaction statement(String key, int number, String amount, String counterparty,
			String purpose) {
		return line("pdf:" + key, number, DAY, null, amount, counterparty, purpose);
	}

	private TLObject book(String name, String documentType, ProposedTransaction... lines) {
		TLObject document = document(name);
		_importer.book(document, result(documentType, List.of(lines)));
		return document;
	}

	private static TLObject byKey(String key) {
		List<TLObject> found =
			Fin.all("Posting").stream().filter(p -> PostingSources.keys(p).contains(key)).toList();
		assertEquals(key, 1, found.size());
		return found.get(0);
	}

	/**
	 * Two different bookings of the same amount and day, in both sources in another order: paired
	 * by their texts.
	 */
	public void testTwoBookingsOfTheSameAmountAndDay() {
		TLObject csv = book("export.csv", "TEST:Csv",
			csv("a", 1, "-20", "ALPHA HANDEL GMBH & CO KG M", "RECHNUNG 1"),
			csv("b", 2, "-20", "BETA MARKT", "EINKAUF"));
		TLObject pdf = book("statement.pdf", PDF,
			statement("1", 1, "-20.00", "Beta Markt", "Einkauf"),
			statement("2", 2, "-20.00", "Alpha Handel GmbH & Co KG Musterstadt", "Rechnung 1"));

		assertParsed(csv);
		assertParsed(pdf);
		assertEquals(2, Fin.all("Posting").size());
		assertSame(byKey("csv:a"), byKey("pdf:2"));
		assertSame(byKey("csv:b"), byKey("pdf:1"));
		assertEquals("Alpha Handel GmbH & Co KG Musterstadt", byKey("csv:a").tValueByName("counterparty"));
		assertEquals("Beta Markt", byKey("csv:b").tValueByName("counterparty"));
		assertEquals(BOOKED, Fin.day((Date) byKey("pdf:1").tValueByName("bookingDate")));
	}

	/** Three equal lines in one source and two in the other: never fewer postings than the larger side. */
	public void testThreeEqualLinesAgainstTwo() {
		book("export.csv", "TEST:Csv",
			csv("a0", 1, "0.5", "TEST BANK", "TAGESSUMME BONUS"),
			csv("a1", 2, "0.5", "TEST BANK", "TAGESSUMME BONUS"));
		TLObject pdf = book("statement.pdf", PDF,
			statement("1", 1, "0.50", "Test Bank", "Tagessumme Bonus"),
			statement("2", 2, "0.50", "Test Bank", "Tagessumme Bonus"),
			statement("3", 3, "0.50", "Test Bank", "Tagessumme Bonus"));

		assertParsed(pdf);
		assertEquals(3, Fin.all("Posting").size());
		assertSame(byKey("csv:a0"), byKey("pdf:1"));
		assertSame(byKey("csv:a1"), byKey("pdf:2"));
		assertEquals(1, PostingSources.of(byKey("pdf:3")).size());

		// The export with the third line arrives: it is the one the statement added.
		TLObject later = book("later.csv", "TEST:Csv",
			csv("a0", 1, "0.5", "TEST BANK", "TAGESSUMME BONUS"),
			csv("a1", 2, "0.5", "TEST BANK", "TAGESSUMME BONUS"),
			csv("a2", 3, "0.5", "TEST BANK", "TAGESSUMME BONUS"));
		assertParsed(later);
		assertEquals(3, Fin.all("Posting").size());
		assertSame(byKey("csv:a2"), byKey("pdf:3"));
	}

	public void testTwoEqualLinesAgainstThree() {
		book("statement.pdf", PDF,
			statement("1", 1, "0.50", "Test Bank", "Tagessumme Bonus"),
			statement("2", 2, "0.50", "Test Bank", "Tagessumme Bonus"),
			statement("3", 3, "0.50", "Test Bank", "Tagessumme Bonus"));
		TLObject csv = book("export.csv", "TEST:Csv",
			csv("a0", 1, "0.5", "TEST BANK", "TAGESSUMME BONUS"),
			csv("a1", 2, "0.5", "TEST BANK", "TAGESSUMME BONUS"));

		assertParsed(csv);
		assertEquals(3, Fin.all("Posting").size());
		assertEquals(2, PostingSources.transactionsOf(csv).size());
	}

	/** A single candidate of that account, amount and day is the same booking, whatever the texts. */
	public void testSingleCandidateWhateverTheTexts() {
		book("export.csv", "TEST:Csv", csv("a", 1, "-33.3", "KARTENZAHLUNG 4711", "TERMINAL 12"));
		TLObject pdf = book("statement.pdf", PDF, statement("1", 1, "-33.30", "Gamma Dienstleistung", null));

		assertParsed(pdf);
		assertEquals(1, Fin.all("Posting").size());
		// A real conflict: the first source keeps its text.
		assertEquals("KARTENZAHLUNG 4711", byKey("pdf:1").tValueByName("counterparty"));
	}

	/**
	 * Two layouts read by one script have one document type, but keys of their own: in a real
	 * conflict the line the posting was booked from keeps its word, whichever document is imported
	 * again.
	 */
	public void testConflictWithinOneDocumentType() {
		ProposedTransaction first = csv("a", 1, "-33.3", "KARTENZAHLUNG 4711", "TERMINAL 12");
		ProposedTransaction other = csv("other-layout", 1, "-33.30", "Gamma Dienstleistung", "Terminal 12");
		TLObject export = book("export.csv", "TEST:Csv", first);
		TLObject second = book("second.csv", "TEST:Csv", other);

		assertParsed(second);
		TLObject posting = byKey("csv:a");
		assertSame(posting, byKey("csv:other-layout"));
		assertEquals("KARTENZAHLUNG 4711", posting.tValueByName("counterparty"));
		// Texts that agree are no conflict: the original writing is kept.
		assertEquals("Terminal 12", posting.tValueByName("purpose"));

		String books = books();
		_importer.book(second, result("TEST:Csv", List.of(other)));
		assertEquals(books, books());
		_importer.book(export, result("TEST:Csv", List.of(first)));
		assertEquals(books, books());

		// The line of the first source states something new: it is written.
		_importer.book(export, result("TEST:Csv", List.of(csv("a", 1, "-33.3", "KARTENZAHLUNG 4712", "TERMINAL 12"))));
		assertEquals("KARTENZAHLUNG 4712", posting.tValueByName("counterparty"));
	}

	/** Another day or another amount is another booking. */
	public void testOtherDayOrAmountIsAnotherBooking() {
		book("export.csv", "TEST:Csv", csv("a", 1, "-33.3", "ALPHA HANDEL", null));
		TLObject pdf = book("statement.pdf", PDF,
			line("pdf:1", 1, DAY.plusDays(2), null, "-33.30", "Alpha Handel", null),
			statement("2", 2, "-33.31", "Alpha Handel", null),
			// The only date of the statement is the booking date of the export.
			line("pdf:3", 3, BOOKED, null, "-33.30", "Alpha Handel", null));

		assertParsed(pdf);
		assertEquals(3, Fin.all("Posting").size());
		assertSame(byKey("csv:a"), byKey("pdf:3"));
	}

	private static final String UNDECIDED = "Possible duplicate: the line of 2033-03-10 over -20.00 on \"Giro\" "
		+ "(\"Gamma Dienstleistung: Auftrag 9\") was not booked. It may be the same booking as one of 2 posting(s) of "
		+ "that amount and day from another source (\"ALPHA HANDEL: RECHNUNG 1\" of 2033-03-11 from export.csv; "
		+ "\"BETA MARKT: EINKAUF\" of 2033-03-11 from export.csv), and the texts do not decide it. Decide on the page "
		+ "of the document: the same booking or a separate one.";

	private TLObject undecided() {
		book("export.csv", "TEST:Csv",
			csv("a", 1, "-20", "ALPHA HANDEL", "RECHNUNG 1"),
			csv("b", 2, "-20", "BETA MARKT", "EINKAUF"),
			csv("c", 3, "-5", "DELTA", null));
		TLObject pdf = book("statement.pdf", PDF,
			statement("1", 1, "-20.00", "Gamma Dienstleistung", "Auftrag 9"),
			statement("2", 2, "-5.00", "Delta", null));

		// The line is neither booked nor merged; the rest of the document is booked.
		assertEquals("Inconsistent", status(pdf, "parseStatus"));
		assertEquals(UNDECIDED, error(pdf));
		assertEquals(3, Fin.all("Posting").size());
		assertSame(byKey("csv:c"), byKey("pdf:2"));
		List<TLObject> open = new ArrayList<>(Fin.list(pdf, "possibleDuplicates"));
		assertEquals(1, open.size());
		TLObject duplicate = open.get(0);
		assertSame(_giro, duplicate.tValueByName("account"));
		assertEquals("pdf:1", duplicate.tValueByName("lineHash"));
		assertEquals(-20.0, number(duplicate, "amount"), 0.0);
		assertEquals(DAY, Fin.day((Date) duplicate.tValueByName("day")));
		assertEquals("Gamma Dienstleistung: Auftrag 9", duplicate.tValueByName("text"));
		assertEquals(List.of(byKey("csv:a"), byKey("csv:b")), new ArrayList<>(Fin.list(duplicate, "candidates")));
		assertNull(duplicate.tValueByName("decision"));

		// Importing again asks again.
		_importer.book(pdf, result(PDF, List.of(statement("1", 1, "-20.00", "Gamma Dienstleistung", "Auftrag 9"),
			statement("2", 2, "-5.00", "Delta", null))));
		assertEquals(UNDECIDED, error(pdf));
		assertEquals(1, Fin.list(pdf, "possibleDuplicates").size());
		assertEquals(1, Fin.all("PossibleDuplicate").size());
		return pdf;
	}

	private void decide(TLObject pdf, TLObject target) {
		TLObject duplicate = Fin.list(pdf, "possibleDuplicates").iterator().next();
		try (Transaction tx = begin()) {
			duplicate.tUpdateByName("decision",
				Fin.classifier("DuplicateDecision", target == null ? "SeparateBooking" : "SameBooking"));
			duplicate.tUpdateByName("target", target);
			tx.commit();
		}
		// The import of the document follows the decision (the command of the view runs it at once).
		_importer.book(pdf, result(PDF, List.of(statement("1", 1, "-20.00", "Gamma Dienstleistung", "Auftrag 9"),
			statement("2", 2, "-5.00", "Delta", null))));
	}

	/** One line against two candidates whose texts do not fit: the user decides - the same booking. */
	public void testUndecidedLineIsTheSameBooking() {
		TLObject pdf = undecided();
		TLObject beta = byKey("csv:b");

		decide(pdf, beta);

		assertParsed(pdf);
		assertEquals(3, Fin.all("Posting").size());
		assertSame(beta, byKey("pdf:1"));
		assertEquals(0, Fin.list(pdf, "possibleDuplicates").size());
		assertEquals(0, Fin.all("PossibleDuplicate").size());
		assertEquals("BETA MARKT", beta.tValueByName("counterparty"));

		// The decision is in the books now: the line is known by its key.
		String books = books();
		_importer.book(pdf, result(PDF, List.of(statement("1", 1, "-20.00", "Gamma Dienstleistung", "Auftrag 9"),
			statement("2", 2, "-5.00", "Delta", null))));
		assertParsed(pdf);
		assertEquals(books, books());
	}

	/** The user decides: a booking of its own. */
	public void testUndecidedLineIsASeparateBooking() {
		TLObject pdf = undecided();

		decide(pdf, null);

		assertParsed(pdf);
		assertEquals(4, Fin.all("Posting").size());
		TLObject gamma = byKey("pdf:1");
		assertEquals("Gamma Dienstleistung", gamma.tValueByName("counterparty"));
		assertEquals(1, PostingSources.of(gamma).size());
		assertEquals(0, Fin.all("PossibleDuplicate").size());
	}

	/**
	 * A line recognized in another source that comes with a fee: the transaction of the line gets
	 * the fee posting, once.
	 */
	public void testRecognizedLineBringsItsFee() {
		book("export.csv", "TEST:Csv", csv("a", 1, "-20", "ALPHA HANDEL", null));
		ProposedPosting main = statement("1", 1, "-20.00", "Alpha Handel", null).postings().get(0);
		ProposedPosting fee = new ProposedPosting(new AccountRef.Category("fee", "Entgelt"), new BigDecimal("0.35"),
			new BigDecimal("0.35"), null);
		ProposedTransaction withFee = new ProposedTransaction(DAY, null, "Alpha Handel", List.of(main, fee), true);
		TLObject pdf = document("statement.pdf");

		_importer.book(pdf, result(PDF, List.of(withFee)));

		assertParsed(pdf);
		TLObject transaction = single(Fin.all("Transaction"));
		assertEquals(2, postings(transaction).size());
		assertEquals(0.35, number(postings(transaction).get(1), "value"), 0.0);
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));

		_importer.book(pdf, result(PDF, List.of(withFee)));
		assertEquals(2, postings(single(Fin.all("Transaction"))).size());
	}

	private static TLObject single(List<TLObject> objects) {
		assertEquals(objects.toString(), 1, objects.size());
		return objects.get(0);
	}

	public static Test suite() {
		return suite(TestOneBookingSeveralSources.class);
	}
}
