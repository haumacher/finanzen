/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.scale;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import junit.framework.Test;
import junit.framework.TestSuite;

import test.com.top_logic.basic.BasicTestCase;
import test.com.top_logic.basic.module.ServiceTestSetup;
import test.com.top_logic.knowledge.KBSetup;
import test.haumacher.de.finanzen.scale.ScaleData.Books;

import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.assign.AssignFunctions;
import haumacher.de.finanzen.assign.Suggestions;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.RowKeyIndex;
import haumacher.de.finanzen.ledger.Ledger;
import haumacher.de.finanzen.ledger.LedgerFunctions;
import haumacher.de.finanzen.ledger.Transactions;
import haumacher.de.finanzen.ledger.Positions;

/**
 * Performance probe with the books of {@link ScaleData#FULL}: a current account of 50,000 lines.
 * Prints how long the operations behind the views and the import take
 * (<code>doc/performance.md</code>). All data is invented.
 *
 * <p>
 * Not part of the normal suite, because generating the books and measuring takes minutes: it runs
 * only with the system property <code>finanzen.scale</code>:
 * </p>
 *
 * <pre>
 * mvn test -DskipTests=false -Dtest=TestScaleProbe -Dfinanzen.scale=true
 * </pre>
 *
 * <p>
 * "cold" is the first call after the knowledge base dropped its cached objects (they are held by
 * soft references and reloaded from the database), "warm" the call after it.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestScaleProbe extends BasicTestCase {

	/** The system property that switches the probe on. */
	public static final String PROPERTY = "finanzen.scale";

	private final List<String> _report = new ArrayList<>();

	public void testScale() {
		long start = System.nanoTime();
		Books books = ScaleData.generate(ScaleData.FULL);
		record("generate", millis(start), -1, Fin.all("Transaction").size() + " transactions, "
			+ Fin.all("Posting").size() + " postings, " + Fin.all("PostingSource").size() + " sources, "
			+ Fin.all("Document").size() + " documents");
		System.gc();
		Runtime runtime = Runtime.getRuntime();
		record("heap after generation (MB)", (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024), -1, "");

		TLObject account = books.account();

		measure("ledger, all postings of the account sorted + both sums", () -> {
			List<TLObject> ledger = LedgerFunctions.sorted(Fin.referers(account, "Posting", "account"));
			double sum = 0;
			for (TLObject posting : ledger) {
				sum += ((Number) posting.tValueByName("amount")).doubleValue();
				sum += ((Number) posting.tValueByName("value")).doubleValue();
			}
			return ledger.size() + " rows, sum " + sum;
		});
		measureMore(account, books);
		measure("transactions page: all transactions with their day", () -> {
			int count = 0;
			for (TLObject transaction : Fin.all("Transaction")) {
				if (transaction.tValueByName("executedAt") != null) {
					count++;
				}
			}
			return count + " rows";
		});
		measure("inbox: unbalanced transactions (scan of all)", () -> {
			int count = 0;
			for (TLObject transaction : Fin.all("Transaction")) {
				if (transaction.tValueByName("balanceStatus") != Fin.classifier("BalanceStatus", "Balanced")) {
					count++;
				}
			}
			return count + " rows";
		});
		measure("inbox: documents to check (scan of all)", () -> {
			int count = 0;
			for (TLObject document : Fin.all("Document")) {
				if (document.tValueByName("parseStatus") != Fin.classifier("ParseStatus", "Parsed")) {
					count++;
				}
			}
			return count + " rows";
		});
		measure("inbox: open lines", () -> AssignFunctions.openLines().size() + " rows");
		measure("inbox: suggestion of 50 open lines (one page)", () -> {
			int found = 0;
			List<TLObject> open = Suggestions.openLines();
			for (TLObject transaction : open.subList(0, Math.min(50, open.size()))) {
				if (AssignFunctions.suggestion(transaction) != null) {
					found++;
				}
			}
			return found + " of 50";
		});
		measure("inbox: 'Apply suggestions' asks for all open lines with a suggestion",
			() -> AssignFunctions.suggested(null).size() + " lines");
		measure("depots page: positions with quantity, value and difference", () -> {
			double sum = 0;
			int count = 0;
			for (TLObject depot : Positions.depots()) {
				for (TLObject position : Positions.positions(depot, false)) {
					sum += Positions.quantity(position) + Positions.bookedValue(position);
					Double difference = Positions.difference(position);
					assertEquals("The books explain the snapshot.", 0.0, difference.doubleValue(), 0.0001);
					count++;
				}
				sum += Positions.depotBookedValue(depot);
			}
			return count + " positions, " + sum;
		});

		byte[] statement = ScaleData.statement(books.balanceCents(), 30);
		DocumentImporter importer = new DocumentImporter();
		int before = Fin.all("Transaction").size();
		TLObject[] document = new TLObject[1];
		dropCache();
		start = System.nanoTime();
		document[0] = importer.upload("neu.csv", "text/csv", statement);
		long cold = millis(start);
		assertEquals((String) document[0].tValueByName("parseError"), before + 30, Fin.all("Transaction").size());
		assertEquals("Parsed", ((com.top_logic.model.TLClassifier) document[0].tValueByName("parseStatus")).getName());
		start = System.nanoTime();
		importer.importDocument(document[0]);
		long again = millis(start);
		assertEquals(before + 30, Fin.all("Transaction").size());
		dropCache();
		start = System.nanoTime();
		importer.importDocument(document[0]);
		long againCold = millis(start);
		start = System.nanoTime();
		TLObject next = importer.upload("neu2.csv", "text/csv", ScaleData.statement(books.balanceCents(), 60));
		long warm = millis(start);
		assertEquals((String) next.tValueByName("parseError"), before + 60, Fin.all("Transaction").size());
		record("import of a statement of 30 new lines", cold, warm, "booked 30 (warm: 30 known + 30 new lines)");
		record("import of the same statement again", againCold, again, "nothing new");

		System.out.println();
		System.out.println("| Operation | cold ms | warm ms | Result |");
		System.out.println("|---|---:|---:|---|");
		for (String line : _report) {
			System.out.println(line);
		}
	}

	/** The ledger of a period, and the queries of the inbox. */
	private void measureMore(TLObject account, Books books) {
		LocalDate today = ScaleData.END.plusDays(11);
		measure("ledger of the default period: carry-forward, lines, running balance", () -> {
			Map<String, Object> sheet = LedgerFunctions.sheet(account, Ledger.defaultPeriod(account, today), "carry");
			assertEquals(books.balanceCents() / 100.0, ((Double) sheet.get("amount")).doubleValue(), 0.001);
			return ((List<?>) sheet.get("rows")).size() + " rows, closing " + sheet.get("closingAmount");
		});
		measure("ledger: the first view after a commit (lines of the account read again)", () -> {
			try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
				Fin.create("Institution").tUpdateByName("name", "Probe");
				tx.commit();
			}
			return Ledger.sheet(account, "2000", today).rows().size() + " rows of 2000";
		});
		measure("ledger: another period (cached lines)",
			() -> Ledger.sheet(account, "1990", today).rows().size() + " rows of 1990");
		measure("ledger: periods offered", () -> Ledger.periods(account).size() + " periods");
		measure("inbox: unbalanced transactions (by status)", () -> Transactions.unbalanced().size() + " rows");
		measure("inbox: transactions of a status nobody has (by status)", () -> Fin
			.referers(Fin.classifier("BalanceStatus", "Inconsistent"), "Transaction", "balanceStatus").size() + " rows");
		measure("inbox: documents to check (by status)", () -> Transactions.documentsToCheck().size() + " rows");
		measure("import: row key index, first use (all sources read once)",
			() -> RowKeyIndex.scan().size() + " keys");
	}

	private void measure(String label, Supplier<String> operation) {
		dropCache();
		long start = System.nanoTime();
		String result = operation.get();
		long cold = millis(start);
		start = System.nanoTime();
		operation.get();
		long warm = millis(start);
		record(label, cold, warm, result);
	}

	private void record(String label, long cold, long warm, String result) {
		String line = "| " + label + " | " + cold + " | " + (warm < 0 ? "" : String.valueOf(warm)) + " | " + result + " |";
		_report.add(line);
		System.out.println(line);
	}

	private static long millis(long start) {
		return (System.nanoTime() - start) / 1_000_000;
	}

	/**
	 * Makes the knowledge base forget the objects it has loaded: they are held by soft references,
	 * which the virtual machine clears before it reports that the memory is exhausted.
	 */
	@SuppressWarnings("unused")
	private static void dropCache() {
		List<long[]> hog = new ArrayList<>();
		try {
			while (true) {
				hog.add(new long[8 * 1024 * 1024]);
			}
		} catch (OutOfMemoryError expected) {
			hog.clear();
		}
		System.gc();
	}

	public static Test suite() {
		if (!Boolean.getBoolean(PROPERTY)) {
			return new TestSuite("TestScaleProbe needs -D" + PROPERTY + "=true");
		}
		return KBSetup.getSingleKBTest(TestScaleProbe.class, ServiceTestSetup
			.createStarterFactoryForModules(SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE));
	}
}
