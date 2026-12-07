/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.scale;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.scale.ScaleData.Books;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.assign.AssignFunctions;
import haumacher.de.finanzen.assign.Suggestions;
import haumacher.de.finanzen.assign.Suggestions.Suggestion;
import haumacher.de.finanzen.importer.BookingTexts;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.RowKeyIndex;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.Ledger;
import haumacher.de.finanzen.ledger.Ledger.Sheet;
import haumacher.de.finanzen.ledger.LedgerFunctions;
import haumacher.de.finanzen.ledger.PostingOrder;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.ledger.Transactions;

/**
 * The lookups that were made fast for a long history give the same results as the plain
 * computations they replace, on the books of {@link ScaleData#SMALL}: the ledger of a period with
 * its carry-forward, the order of the postings, the open cases of the inbox, the proposals from
 * earlier bookings, and the row keys the import recognizes its lines by. All data is invented.
 *
 * <p>
 * Starts the knowledge base and the model service and generates books of some hundred lines, which
 * takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestScaleEquivalence extends AbstractFinanzenTest {

	private static final LocalDate TODAY = ScaleData.END.plusDays(11);

	private Books _books;

	/** The ledger of a long account: one test, so that the books are generated once for it. */
	public void testLedger() {
		_books = ScaleData.generate(ScaleData.SMALL);
		sortedIsTheOrderOfTheComparator();
		closingBalanceOfEveryPeriod();
		defaultPeriod();
		ledgerFollowsCommitsAndTransactions();
	}

	/** The open cases of the inbox and their proposals. */
	public void testInbox() {
		_books = ScaleData.generate(ScaleData.SMALL);
		suggestionsAreThoseOfTheWholeHistory();
		openCasesAreThoseOfAScan();
	}

	private void sortedIsTheOrderOfTheComparator() {
		List<TLObject> postings = new ArrayList<>(Fin.referers(_books.account(), "Posting", "account"));
		List<TLObject> expected = new ArrayList<>(postings);
		expected.sort(PostingOrder.CHRONOLOGICAL);
		assertEquals(expected, PostingOrder.sorted(postings));
	}

	private void closingBalanceOfEveryPeriod() {
		TLObject account = _books.account();
		BigDecimal total = BigDecimal.valueOf(_books.balanceCents(), 2);
		List<String> periods = Ledger.periods(account);
		assertEquals(Ledger.LAST_12_MONTHS, periods.get(0));
		assertEquals(Ledger.ALL, periods.get(periods.size() - 1));
		assertEquals("50 years with postings and the two fixed periods.", 52, periods.size());
		assertEquals("2026", periods.get(1));
		assertEquals("1977", periods.get(50));

		int rows = 0;
		for (String key : periods) {
			Sheet sheet = Ledger.sheet(account, key, TODAY);
			BigDecimal sum = sheet.carryValue();
			for (TLObject posting : sheet.rows()) {
				sum = sum.add(BigDecimal.valueOf(number(posting, "value")));
				assertEquals(key, 0, sum.compareTo(sheet.runningValue(posting)));
			}
			assertEquals(key, 0, sum.compareTo(sheet.closingValue()));
			assertEquals("The balance of the account does not depend on the period: " + key, 0,
				total.compareTo(sheet.totalValue()));
			assertEquals(key, 0, sheet.totalAmount().compareTo(sheet.totalValue()));
			if (sheet.period().from() == null) {
				assertEquals(0, sheet.carryValue().signum());
			} else {
				assertEquals(key, 0, BigDecimal.valueOf(_books.before(sheet.period().from()), 2)
					.compareTo(sheet.carryValue()));
			}
			if (sheet.period().until() == null) {
				assertEquals("Open end: the closing balance is the balance of the account: " + key, 0,
					total.compareTo(sheet.closingValue()));
			} else {
				assertEquals("The closing balance of a year is the carry-forward of the next: " + key, 0,
					BigDecimal.valueOf(_books.before(sheet.period().until()), 2).compareTo(sheet.closingValue()));
				rows += sheet.rows().size();
			}
		}
		assertEquals("Every line is in exactly one year.", ScaleData.SMALL.lines(), rows);

		// The lines of a period are the lines of the whole ledger in that period, in its order.
		List<TLObject> all = PostingOrder.sorted(Fin.referers(account, "Posting", "account"));
		assertEquals(all, Ledger.sheet(account, Ledger.ALL, TODAY).rows());
		Sheet year = Ledger.sheet(account, "2026", TODAY);
		assertEquals(all.stream().filter(p -> PostingOrder.day(p).getYear() == 2026).toList(), year.rows());
		assertFalse(year.rows().isEmpty());
	}

	private void defaultPeriod() {
		TLObject account = _books.account();
		assertEquals(Ledger.LAST_12_MONTHS, Ledger.defaultPeriod(account, TODAY));
		assertEquals("An account not used for years shows its newest year.", "2026",
			Ledger.defaultPeriod(account, LocalDate.of(2031, 5, 5)));
		assertEquals("An account without postings shows everything.", Ledger.ALL,
			Ledger.defaultPeriod(account("Leer", "Asset", null, null), TODAY));
	}

	private void ledgerFollowsCommitsAndTransactions() {
		TLObject account = _books.account();
		BigDecimal before = Ledger.sheet(account, Ledger.ALL, TODAY).totalValue();
		try (Transaction tx = begin()) {
			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", account);
			posting.tUpdateByName("amount", Double.valueOf(12.34));
			posting.tUpdateByName("value", Double.valueOf(12.34));
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", Fin.date(ScaleData.END));
			transaction.tUpdateByName("balanceStatus", Fin.classifier("BalanceStatus", "Unbalanced"));
			transaction.tUpdateByName("postings", List.of(posting));
			assertEquals("A transaction sees its own posting.", 0, before.add(new BigDecimal("12.34"))
				.compareTo(Ledger.sheet(account, Ledger.ALL, TODAY).totalValue()));
			tx.commit();
		}
		assertEquals("The commit drops the cached lines.", 0, before.add(new BigDecimal("12.34"))
			.compareTo(Ledger.sheet(account, Ledger.ALL, TODAY).totalValue()));
	}

	private void openCasesAreThoseOfAScan() {
		Set<TLObject> expected = new HashSet<>();
		for (TLObject transaction : Fin.all("Transaction")) {
			if (!"Balanced".equals(status(transaction, "balanceStatus"))) {
				expected.add(transaction);
			}
		}
		assertFalse(expected.isEmpty());
		assertEquals(expected, new HashSet<>(Transactions.unbalanced()));
		assertEquals(expected.size(), Transactions.unbalanced().size());

		Set<TLObject> open = new HashSet<>();
		for (TLObject transaction : Fin.all("Transaction")) {
			if (Suggestions.open(transaction)) {
				open.add(transaction);
			}
		}
		assertEquals(open, new HashSet<>(Suggestions.openLines()));

		assertTrue(Transactions.documentsToCheck().isEmpty());
		TLObject document = Fin.all("Document").get(0);
		try (Transaction tx = begin()) {
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Failed"));
			tx.commit();
		}
		assertEquals(List.of(document), Transactions.documentsToCheck());
	}

	private void suggestionsAreThoseOfTheWholeHistory() {
		Suggestions suggestions = new Suggestions();
		int proposals = 0;
		int fromHistory = 0;
		for (TLObject transaction : Suggestions.openLines()) {
			Suggestion expected = suggestions.rule(transaction) != null ? null : plainHistory(transaction);
			Suggestion actual = suggestions.of(transaction);
			if (suggestions.rule(transaction) != null) {
				assertNotNull(actual.rule());
				proposals++;
				continue;
			}
			if (expected == null) {
				assertNull(actual);
			} else {
				assertNotNull(actual);
				assertSame(expected.account(), actual.account());
				assertEquals(expected.cases(), actual.cases());
				fromHistory++;
			}
		}
		assertTrue("Rules propose.", proposals > 0);
		assertTrue("The history proposes.", fromHistory > 0);
		assertEquals(proposals + fromHistory, AssignFunctions.suggested(null).size());
	}

	/** An earlier line: balanced by one counter posting on another account. */
	private record Earlier(TLObject counter, String party, String purpose, int sign) {
		// Pure data.
	}

	private final Map<TLObject, List<Earlier>> _earlier = new HashMap<>();

	/**
	 * The proposal from the history as {@link Suggestions} describes it, looking at every earlier
	 * line of the account for every open line.
	 */
	private Suggestion plainHistory(TLObject transaction) {
		TLObject line = Suggestions.line(transaction);
		TLObject account = (TLObject) line.tValueByName("account");
		String party = BookingTexts.normalize(Fin.text(line, "counterparty"));
		String purpose = BookingTexts.normalize(Fin.text(line, "purpose"));
		int sign = Transactions.openAmount(transaction).doubleValue() > 0 ? 1 : -1;
		List<TLObject> exact = new ArrayList<>();
		List<TLObject> sameParty = new ArrayList<>();
		for (Earlier earlier : _earlier.computeIfAbsent(account, TestScaleEquivalence::earlier)) {
			// Every generated line has a counterparty.
			if (earlier.sign() == sign && Suggestions.usable(earlier.counter(), transaction)
				&& earlier.party().equals(party)) {
				sameParty.add(earlier.counter());
				if (earlier.purpose().equals(purpose)) {
					exact.add(earlier.counter());
				}
			}
		}
		return !exact.isEmpty() ? decide(exact, 1) : decide(sameParty, Suggestions.MIN_CASES);
	}

	private static List<Earlier> earlier(TLObject account) {
		List<Earlier> result = new ArrayList<>();
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			TLObject transaction = posting.tContainer();
			Collection<? extends TLObject> postings = Fin.list(transaction, "postings");
			if (PostingSources.first(posting) == null || !BalanceStatusRule.balanced(transaction)
				|| postings.size() != 2) {
				continue;
			}
			TLObject counter = null;
			for (TLObject other : postings) {
				if (other != posting) {
					counter = (TLObject) other.tValueByName("account");
				}
			}
			double value = number(posting, "value");
			if (counter != account && value != 0) {
				result.add(new Earlier(counter, BookingTexts.normalize(Fin.text(posting, "counterparty")),
					BookingTexts.normalize(Fin.text(posting, "purpose")), value > 0 ? 1 : -1));
			}
		}
		return result;
	}

	private static Suggestion decide(List<TLObject> accounts, int minimum) {
		Map<TLObject, Integer> counts = new LinkedHashMap<>();
		for (TLObject account : accounts) {
			counts.merge(account, Integer.valueOf(1), Integer::sum);
		}
		TLObject best = null;
		int bestCount = 0;
		boolean tie = false;
		for (Map.Entry<TLObject, Integer> entry : counts.entrySet()) {
			if (entry.getValue().intValue() > bestCount) {
				best = entry.getKey();
				bestCount = entry.getValue().intValue();
				tie = false;
			} else if (entry.getValue().intValue() == bestCount) {
				tie = true;
			}
		}
		return best == null || tie || bestCount < minimum ? null : new Suggestion(best, null, bestCount);
	}

	public void testImportFindsItsLinesByTheIndex() {
		_books = ScaleData.generate(ScaleData.SMALL);
		TLObject account = _books.account();
		RowKeyIndex index = RowKeyIndex.shared();
		int sources = Fin.all("PostingSource").size();
		assertEquals("Every line of the two accounts has a row key.",
			ScaleData.SMALL.lines() + ScaleData.SMALL.secondLines(), index.size());

		DocumentImporter importer = new DocumentImporter();
		int before = Fin.all("Transaction").size();
		TLObject document = importer.upload("neu.csv", "text/csv", ScaleData.statement(_books.balanceCents(), 30));
		assertEquals((String) document.tValueByName("parseError"), "Parsed", status(document, "parseStatus"));
		assertEquals(before + 30, Fin.all("Transaction").size());
		assertSame("The index is kept, not rebuilt.", index, RowKeyIndex.shared());
		assertEquals("The commit of the import brought its sources into the index.", index.size(),
			RowKeyIndex.scan().size());
		assertEquals(sources + 30, Fin.all("PostingSource").size());

		// The same lines again: all are found by their keys, nothing is booked twice.
		importer.importDocument(document);
		assertEquals("Parsed", status(document, "parseStatus"));
		assertEquals(before + 30, Fin.all("Transaction").size());
		assertEquals(sources + 30, Fin.all("PostingSource").size());

		// Index and scan answer alike for every key.
		RowKeyIndex scan = RowKeyIndex.scan();
		for (TLObject source : Fin.all("PostingSource")) {
			String key = Fin.text(source, "lineHash");
			if (key != null) {
				assertEquals(scan.postings(key), index.postings(key));
				assertEquals(List.of(source.tContainer()), index.postings(key));
			}
		}

		// A deleted line leaves the index with its commit.
		TLObject posting = PostingSources.postingsOf(document).get(0);
		String key = sourceKey(posting);
		try (Transaction tx = begin()) {
			posting.tContainer().tDelete();
			assertTrue("Not found in the transaction that deleted it.", index.postings(key).isEmpty());
			tx.commit();
		}
		assertTrue(index.postings(key).isEmpty());
		assertEquals(RowKeyIndex.scan().size(), index.size());
		assertEquals(ScaleData.SMALL.lines() + 29, Ledger.lines(account).size());
	}

	/**
	 * Several lines of one day from two documents and one entered by hand: the lines of the
	 * document uploaded first come first, in the order of their lines, the one without source last;
	 * the balance runs in that order from the carry-forward.
	 */
	public void testRunningBalanceWithinADay() {
		TLObject account = account("Tageskonto", "Asset", null, null);
		LocalDate day = LocalDate.of(2031, 1, 5);
		TLObject manual;
		TLObject secondOfFirst;
		TLObject firstOfFirst;
		TLObject ofSecond;
		try (Transaction tx = begin()) {
			TLObject first = document("erstes.csv", LocalDate.of(2031, 1, 10));
			TLObject second = document("zweites.csv", LocalDate.of(2031, 1, 12));
			line(account, LocalDate.of(2030, 12, 31), 5, first, 1);
			// Created in another order than the ledger shows them in.
			manual = line(account, day, 1000, null, 0);
			ofSecond = line(account, day, 1, second, 1);
			secondOfFirst = line(account, day, 10, first, 3);
			firstOfFirst = line(account, day, 100, first, 2);
			line(account, LocalDate.of(2032, 2, 1), 7, second, 2);
			tx.commit();
		}
		Sheet sheet = Ledger.sheet(account, "2031", LocalDate.of(2032, 3, 1));
		assertEquals(List.of(firstOfFirst, secondOfFirst, ofSecond, manual), sheet.rows());
		assertEquals(5.0, sheet.carryValue().doubleValue());
		assertEquals(105.0, sheet.runningValue(firstOfFirst).doubleValue());
		assertEquals(115.0, sheet.runningValue(secondOfFirst).doubleValue());
		assertEquals(116.0, sheet.runningValue(ofSecond).doubleValue());
		assertEquals(1116.0, sheet.runningValue(manual).doubleValue());
		assertEquals(1116.0, sheet.closingValue().doubleValue());
		assertEquals(1123.0, sheet.totalValue().doubleValue());
		assertEquals(List.of(Ledger.LAST_12_MONTHS, "2032", "2031", "2030", Ledger.ALL), Ledger.periods(account));

		// What the view gets: the carry-forward as first line, a line that is no stored posting.
		Map<String, Object> view = LedgerFunctions.sheet(account, "2031", "Übertrag");
		List<?> rows = (List<?>) view.get("rows");
		assertEquals(5, rows.size());
		TLObject carry = (TLObject) rows.get(0);
		assertTrue(carry.tTransient());
		assertEquals(5.0, number(carry, "amount"));
		assertEquals("Übertrag", carry.tValueByName("purpose"));
		assertEquals(Fin.date(LocalDate.of(2031, 1, 1)), carry.tValueByName("bookingDate"));
		assertEquals(rows.subList(1, 5), sheet.rows());
		Map<?, ?> running = (Map<?, ?>) view.get("runningAmount");
		assertEquals(Double.valueOf(5), running.get(carry));
		assertEquals(Double.valueOf(1116), running.get(manual));
		assertEquals(Double.valueOf(5), view.get("carryAmount"));
		assertEquals(Double.valueOf(1116), view.get("closingAmount"));
		assertEquals(Double.valueOf(1123), view.get("amount"));
		assertEquals("No carry-forward line without a beginning.", 6,
			((List<?>) LedgerFunctions.sheet(account, "all", "Übertrag").get("rows")).size());
		assertEquals(Double.valueOf(0), LedgerFunctions.sheet(null, "all", null).get("amount"));
	}

	private static TLObject document(String name, LocalDate uploaded) {
		TLObject document = Fin.create("Document");
		document.tUpdateByName("fileName", name);
		document.tUpdateByName("uploadedAt", Fin.dateTime(uploaded.atTime(8, 0)));
		document.tUpdateByName("contentHash", "hash of " + name);
		document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
		document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Parsed"));
		return document;
	}

	private static TLObject line(TLObject account, LocalDate day, double value, TLObject document, int line) {
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(value));
		posting.tUpdateByName("value", Double.valueOf(value));
		if (document != null) {
			posting.tUpdateByName("bookingDate", Fin.date(day));
			TLObject source = Fin.create("PostingSource");
			source.tUpdateByName("document", document);
			source.tUpdateByName("line", Integer.valueOf(line));
			posting.tUpdateByName("sources", List.of(source));
		}
		TLObject transaction = Fin.create("Transaction");
		transaction.tUpdateByName("executedAt", Fin.date(day));
		transaction.tUpdateByName("balanceStatus", Fin.classifier("BalanceStatus", "Unbalanced"));
		transaction.tUpdateByName("postings", List.of(posting));
		return posting;
	}

	public static Test suite() {
		return suite(TestScaleEquivalence.class);
	}
}
