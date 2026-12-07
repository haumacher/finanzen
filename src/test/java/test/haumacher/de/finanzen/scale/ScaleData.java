/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.scale;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import test.haumacher.de.finanzen.parser.ArtificialAccountCsv.Row;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;

import com.top_logic.basic.io.binary.BinaryDataFactory;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.parser.ValueParsers;

/**
 * Generator of books with a long history, for measuring how the application scales
 * (<code>doc/performance.md</code>). All data is invented and reproducible: the same size gives the
 * same books.
 *
 * <p>
 * It writes what an import would have written, directly as objects (importing 55,000 lines through
 * the parsers would measure the generator, not the application):
 * </p>
 * <ul>
 * <li>a <b>current account</b> with one-sided statement lines over 50 years, several per day, each
 * with counterparty, purpose, booking text, booking and value date and a source (document, type,
 * line, row key); the newest lines state the balance of the bank;</li>
 * <li>a <b>second account</b> with a tenth of that;</li>
 * <li>a <b>depot</b> with positions and balanced buy/sell transactions against a clearing account,
 * and a snapshot of the depot that the books explain;</li>
 * <li>the <b>documents</b> the lines come from, <b>booking rules</b>, and a share of the lines of
 * the current account <b>balanced</b> with a counter posting on a category, so that the proposals
 * from earlier bookings have material.</li>
 * </ul>
 */
@SuppressWarnings("javadoc")
public final class ScaleData {

	/**
	 * How much is generated.
	 *
	 * @param lines
	 *        The statement lines of the current account.
	 * @param statedBalances
	 *        The number of newest lines of the current account that state a balance.
	 * @param balanced
	 *        The number of lines of the current account that are balanced with a counter posting.
	 * @param secondLines
	 *        The statement lines of the second account.
	 * @param positions
	 *        The positions of the depot.
	 * @param trades
	 *        The buy/sell transactions of the depot.
	 * @param documents
	 *        The documents.
	 * @param rules
	 *        The booking rules.
	 */
	public record Size(int lines, int statedBalances, int balanced, int secondLines, int positions, int trades,
			int documents, int rules) {
		// Pure data.
	}

	/** The books of the issue: a current account of 50 years. */
	public static final Size FULL = new Size(50_000, 10_000, 2_000, 5_000, 30, 3_000, 200, 20);

	/** The same shape in small, for the tests of the normal suite. */
	public static final Size SMALL = new Size(600, 150, 60, 80, 4, 40, 12, 5);

	/** The bank code of the invented bank. */
	public static final String BANK_CODE = "50010517";

	/** The IBAN of the current account. */
	public static final String IBAN = ValueParsers.germanIban(BANK_CODE, "5000000001");

	/** The IBAN of the second account. */
	public static final String SECOND_IBAN = ValueParsers.germanIban(BANK_CODE, "5000000002");

	/** The depot number. */
	public static final String DEPOT = "5000000003";

	/** The first day of the history. */
	public static final LocalDate START = LocalDate.of(1977, 1, 3);

	/** The last day of the history. */
	public static final LocalDate END = LocalDate.of(2026, 11, 27);

	private static final int COUNTERPARTIES = 300;

	private static final int CATEGORIES = 15;

	private static final int COMMIT_SIZE = 2_500;

	private static final String[] TEXTS = { "Lastschrift", "Überweisung", "Gutschrift", "Dauerauftrag", "Entgelt" };

	private static final DateTimeFormatter GERMAN = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	/**
	 * What was generated.
	 *
	 * @param account
	 *        The current account.
	 * @param second
	 *        The second account.
	 * @param depot
	 *        The depot.
	 * @param clearing
	 *        The account the trades of the depot are paid from.
	 * @param balanceCents
	 *        The balance of the current account in cents.
	 * @param valuesCents
	 *        The values of the lines of the current account in cents, in the order of the ledger.
	 * @param days
	 *        The booking days of those lines.
	 */
	public record Books(TLObject account, TLObject second, TLObject depot, TLObject clearing, long balanceCents,
			long[] valuesCents, LocalDate[] days) {

		/** The sum of the lines of the current account booked before the given day, in cents. */
		public long before(LocalDate day) {
			long sum = 0;
			for (int n = 0; n < days.length && days[n].isBefore(day); n++) {
				sum += valuesCents[n];
			}
			return sum;
		}
	}

	private final Size _size;

	private final Random _random = new Random(14);

	private Transaction _tx;

	private int _pending;

	private long _keys;

	private final List<TLObject> _categories = new ArrayList<>();

	private ScaleData(Size size) {
		_size = size;
	}

	/**
	 * Writes the books of the given size into the knowledge base, in transactions of its own.
	 */
	public static Books generate(Size size) {
		return new ScaleData(size).run();
	}

	private Books run() {
		_tx = PersistencyLayer.getKnowledgeBase().beginTransaction();
		TLObject institution = Fin.create("Institution");
		institution.tUpdateByName("name", "Artificial Scale Bank");

		TLObject account = account("Girokonto Skala", "Asset", "IBAN", IBAN, null, institution);
		TLObject second = account("Tagesgeld Skala", "Asset", "IBAN", SECOND_IBAN, null, institution);
		TLObject depot = account("Depot Skala", "Asset", "DepotNumber", DEPOT, null, institution);
		TLObject clearing = account("Verrechnungskonto Skala", "Asset", null, null, null, institution);
		TLObject expenses = account("Aufwand Skala", "Expense", null, null, null, null);
		for (int n = 0; n < CATEGORIES; n++) {
			_categories.add(account(String.format("Kategorie %02d", Integer.valueOf(n)), "Expense", null, null, expenses,
				null));
		}
		for (int n = 0; n < _size.rules(); n++) {
			TLObject rule = Fin.create("BookingRule");
			rule.tUpdateByName("name", String.format("Regel %02d", Integer.valueOf(n)));
			rule.tUpdateByName("active", Boolean.TRUE);
			rule.tUpdateByName("automatic", Boolean.valueOf(n % 4 == 0));
			rule.tUpdateByName("priority", Integer.valueOf(10 * (n + 1)));
			// The counterparties 200.. have rules; those below leave the proposal to the history.
			rule.tUpdateByName("counterpartyContains", counterparty(200 + n));
			rule.tUpdateByName("direction", Fin.classifier("RuleDirection", "Any"));
			rule.tUpdateByName("counterAccount", _categories.get(n % CATEGORIES));
		}
		commit();

		int depotDocuments = Math.max(1, _size.documents() / 10);
		int secondDocuments = Math.max(1, _size.documents() * 3 / 20);
		int mainDocuments = Math.max(1, _size.documents() - depotDocuments - secondDocuments);

		long[] values = new long[_size.lines()];
		LocalDate[] days = new LocalDate[_size.lines()];
		long balance = lines(account, _size.lines(), mainDocuments, _size.statedBalances(), _size.balanced(), "giro",
			values, days);
		lines(second, _size.secondLines(), secondDocuments, 0, 0, "tagesgeld", new long[_size.secondLines()],
			new LocalDate[_size.secondLines()]);
		trades(depot, clearing, depotDocuments);
		commit();
		_tx.close();
		return new Books(account, second, depot, clearing, balance, values, days);
	}

	private static TLObject account(String name, String type, String kind, String identifier, TLObject parent,
			TLObject institution) {
		TLObject account = Fin.create("Account");
		account.tUpdateByName("name", name);
		account.tUpdateByName("accountType", Fin.classifier("AccountType", type));
		account.tUpdateByName("parent", parent);
		account.tUpdateByName("institution", institution);
		if (kind != null) {
			TLObject id = Fin.create("AccountIdentifier");
			id.tUpdateByName("kind", Fin.classifier("IdentifierKind", kind));
			id.tUpdateByName("value", identifier);
			account.tUpdateByName("identifiers", List.of(id));
		}
		return account;
	}

	private static String counterparty(int index) {
		return String.format("Handel %03d Muster GmbH", Integer.valueOf(index));
	}

	/** The day of the n-th of count lines spread evenly over the history. */
	private static LocalDate day(int n, int count) {
		long span = END.toEpochDay() - START.toEpochDay();
		return START.plusDays(span * n / Math.max(1, count - 1));
	}

	private long lines(TLObject account, int count, int documents, int stated, int balanced, String prefix,
			long[] values, LocalDate[] days) {
		int perDocument = (count + documents - 1) / documents;
		int balanceEvery = balanced == 0 ? 0 : Math.max(1, count / balanced);
		int due = 0;
		long balance = 0;
		TLObject document = null;
		int line = 0;
		for (int n = 0; n < count; n++) {
			LocalDate day = day(n, count);
			if (n % perDocument == 0) {
				LocalDate last = day(Math.min(count - 1, n + perDocument - 1), count);
				document = document(prefix + "-" + (n / perDocument + 1) + ".csv", "ING:Umsatzanzeige", account,
					last.plusDays(1));
				line = 0;
			}
			line++;
			int party = _random.nextInt(COUNTERPARTIES);
			// Mostly payments, a salary now and then: the balance stays near zero over the years.
			long cents = n % 20 == 0 ? 180_000 + _random.nextInt(40_000) : -(500 + _random.nextInt(20_000));
			balance += cents;
			values[n] = cents;
			days[n] = day;

			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", account);
			posting.tUpdateByName("amount", Double.valueOf(cents / 100.0));
			posting.tUpdateByName("value", Double.valueOf(cents / 100.0));
			posting.tUpdateByName("bookingDate", Fin.date(day));
			posting.tUpdateByName("valueDate", Fin.date(day));
			posting.tUpdateByName("counterparty", counterparty(party));
			// Half of the counterparties always state the same purpose, the others a new one per line.
			posting.tUpdateByName("purpose", party % 2 == 0 ? "Abschlag Kunde " + party
				: "Rechnung " + (100_000 + n) + " vom " + GERMAN.format(day));
			posting.tUpdateByName("bookingText", TEXTS[party % TEXTS.length]);
			if (n >= count - stated) {
				posting.tUpdateByName("statedBalance", Double.valueOf(balance / 100.0));
			}
			TLObject source = Fin.create("PostingSource");
			source.tUpdateByName("document", document);
			source.tUpdateByName("documentType", "ING:Umsatzanzeige");
			source.tUpdateByName("line", Integer.valueOf(line));
			source.tUpdateByName("lineHash", String.format("%064x", Long.valueOf(++_keys)));
			posting.tUpdateByName("sources", List.of(source));

			List<TLObject> postings = new ArrayList<>();
			postings.add(posting);
			// Only counterparties without rule are balanced: what the history proposes for them.
			if (balanceEvery > 0 && n % balanceEvery == 0) {
				due++;
			}
			if (due > 0 && party < 200) {
				due--;
				TLObject counter = Fin.create("Posting");
				counter.tUpdateByName("account", _categories.get(party % CATEGORIES));
				counter.tUpdateByName("amount", Double.valueOf(-cents / 100.0));
				counter.tUpdateByName("value", Double.valueOf(-cents / 100.0));
				counter.tUpdateByName("assignedBy", Fin.classifier("Assignment", "Manual"));
				postings.add(counter);
			}
			transaction(day, counterparty(party), null, postings);
		}
		return balance;
	}

	private void trades(TLObject depot, TLObject clearing, int documents) {
		List<TLObject> instruments = new ArrayList<>();
		List<TLObject> positions = new ArrayList<>();
		long[] held = new long[_size.positions()];
		for (int n = 0; n < _size.positions(); n++) {
			TLObject instrument = Fin.create("Instrument");
			instrument.tUpdateByName("name", String.format("Musterfonds %02d", Integer.valueOf(n)));
			instrument.tUpdateByName("isin", String.format("XX00000%05d", Integer.valueOf(n)));
			instrument.tUpdateByName("kind", Fin.classifier("InstrumentKind", "Fund"));
			instruments.add(instrument);
			TLObject position = account(String.format("Musterfonds %02d", Integer.valueOf(n)), "Asset", null, null, depot,
				null);
			position.tUpdateByName("instrument", instrument);
			positions.add(position);
		}
		int perDocument = (_size.trades() + documents - 1) / documents;
		TLObject document = null;
		for (int n = 0; n < _size.trades(); n++) {
			LocalDate day = day(n, _size.trades());
			if (n % perDocument == 0) {
				document = document("depot-" + (n / perDocument + 1) + ".pdf", "ING:Wertpapierabrechnung", depot,
					day(Math.min(_size.trades() - 1, n + perDocument - 1), _size.trades()).plusDays(1));
			}
			int index = n % _size.positions();
			boolean sell = held[index] >= 20 && _random.nextInt(3) == 0;
			long shares = sell ? -10 : 5 + _random.nextInt(10);
			held[index] += shares;
			long cents = shares * (5_000 + _random.nextInt(5_000));

			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", positions.get(index));
			posting.tUpdateByName("amount", Double.valueOf(shares));
			posting.tUpdateByName("value", Double.valueOf(cents / 100.0));
			posting.tUpdateByName("price", Double.valueOf(cents / 100.0 / shares));
			TLObject source = Fin.create("PostingSource");
			source.tUpdateByName("document", document);
			source.tUpdateByName("documentType", "ING:Wertpapierabrechnung");
			posting.tUpdateByName("sources", List.of(source));

			TLObject counter = Fin.create("Posting");
			counter.tUpdateByName("account", clearing);
			counter.tUpdateByName("amount", Double.valueOf(-cents / 100.0));
			counter.tUpdateByName("value", Double.valueOf(-cents / 100.0));
			transaction(day, (sell ? "Verkauf " : "Kauf ") + instruments.get(index).tValueByName("name"),
				sell ? "Sell" : "Buy", List.of(posting, counter));
		}

		TLObject snapshotDocument = document("bestand.pdf", "ING:Bestandsdetails", depot, END.plusDays(2));
		TLObject snapshot = Fin.create("Snapshot");
		snapshot.tUpdateByName("account", depot);
		snapshot.tUpdateByName("snapshotDate", Fin.date(END.plusDays(1)));
		snapshot.tUpdateByName("sourceDocument", snapshotDocument);
		List<TLObject> rows = new ArrayList<>();
		for (int n = 0; n < _size.positions(); n++) {
			if (held[n] == 0) {
				continue;
			}
			TLObject row = Fin.create("SnapshotPosition");
			row.tUpdateByName("instrument", instruments.get(n));
			row.tUpdateByName("quantity", Double.valueOf(held[n]));
			row.tUpdateByName("price", Double.valueOf(75));
			row.tUpdateByName("value", Double.valueOf(75 * held[n]));
			rows.add(row);
		}
		snapshot.tUpdateByName("positions", rows);
	}

	private TLObject document(String name, String type, TLObject account, LocalDate uploaded) {
		TLObject document = Fin.create("Document");
		document.tUpdateByName("fileName", name);
		document.tUpdateByName("originalFile",
			BinaryDataFactory.createBinaryData(("artificial " + name).getBytes(), "text/plain", name));
		document.tUpdateByName("mimeType", "text/plain");
		document.tUpdateByName("uploadedAt", Fin.dateTime(uploaded.atTime(8, 0)));
		document.tUpdateByName("contentHash", String.format("%064x", Long.valueOf(++_keys)));
		document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
		document.tUpdateByName("documentType", type);
		document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Parsed"));
		document.tUpdateByName("account", account);
		return document;
	}

	private void transaction(LocalDate day, String description, String kind, List<TLObject> postings) {
		TLObject transaction = Fin.create("Transaction");
		transaction.tUpdateByName("executedAt", Fin.date(day));
		transaction.tUpdateByName("description", description);
		transaction.tUpdateByName("kind", kind == null ? null : Fin.classifier("TransactionKind", kind));
		// The model computes the status in the commit.
		transaction.tUpdateByName("balanceStatus", Fin.classifier("BalanceStatus", "Unbalanced"));
		transaction.tUpdateByName("postings", postings);
		if (++_pending >= COMMIT_SIZE) {
			commit();
		}
	}

	private void commit() {
		_tx.commit();
		_tx.close();
		_pending = 0;
		_tx = PersistencyLayer.getKnowledgeBase().beginTransaction();
	}

	/**
	 * An export of the current account with new lines after the generated ones, the oldest first:
	 * one per day from the day after {@link #END}, each stating the balance that follows from the
	 * books.
	 *
	 * @param balanceCents
	 *        The balance of the current account before the first new line.
	 * @param count
	 *        The number of lines.
	 */
	public static byte[] statement(long balanceCents, int count) {
		DecimalFormat format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.GERMANY));
		Random random = new Random(41);
		List<ArtificialIbanAccountCsv.Line> lines = new ArrayList<>();
		long balance = balanceCents;
		LocalDate day = END;
		for (int n = 0; n < count; n++) {
			day = day.plusDays(1);
			int party = random.nextInt(COUNTERPARTIES);
			long cents = -(500 + random.nextInt(20_000));
			balance += cents;
			Row row = new Row(GERMAN.format(day), GERMAN.format(day), counterparty(party), TEXTS[party % TEXTS.length],
				party % 2 == 0 ? "Abschlag Kunde " + party : "Rechnung neu " + n,
				format.format(BigDecimal.valueOf(cents, 2)));
			lines.add(new ArtificialIbanAccountCsv.Line(row, "", format.format(BigDecimal.valueOf(balance, 2)), "EUR"));
		}
		String total = format.format(BigDecimal.valueOf(balance, 2));
		return new ArtificialIbanAccountCsv(GERMAN.format(day.plusDays(1)) + " 08:00",
			IBAN.replaceAll("(.{4})", "$1 ").trim(),
			GERMAN.format(END.plusDays(1)) + " - " + GERMAN.format(day), total, "EUR", ArtificialIbanAccountCsv.ASCENDING,
			lines).toBytes();
	}
}
