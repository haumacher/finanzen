/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import static test.haumacher.de.finanzen.parser.ArtificialDepotLetters.*;

import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.ImportFunctions;
import haumacher.de.finanzen.importer.OpeningBalances.Outcome;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Positions;

/**
 * Importing the documents of a depot that are no settlement: shares without a cost, the cost basis a
 * valuation states, and documents that state nothing to book. All values are invented.
 *
 * <p>
 * The detection of the document type evaluates every script, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestDepotLettersImport extends AbstractFinanzenTest {

	private static final double CENT = 0.000001;

	private final DocumentImporter _importer = new DocumentImporter();

	private TLObject _depot;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_depot = account("Depot", "Asset", "DepotNumber", AbstractFinanzenTest.DEPOT);
	}

	private TLObject upload(String name, byte[] content) {
		return _importer.upload(name, name.endsWith(".csv") ? "text/csv" : "application/pdf", content);
	}

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	private static String note(TLObject document) {
		return (String) document.tValueByName("importNote");
	}

	private TLObject position(String isin) {
		for (TLObject position : Positions.positions(_depot, true)) {
			if (isin.equals(((TLObject) position.tValueByName("instrument")).tValueByName("isin"))) {
				return position;
			}
		}
		throw new AssertionError("No position of " + isin);
	}

	private static void set(TLObject posting, double value) {
		try (Transaction tx = begin()) {
			posting.tUpdateByName("value", Double.valueOf(value));
			tx.commit();
		}
	}

	/** The shares are booked, the missing cost is a difference until the user enters it; a re-import keeps it. */
	public void testTransferInAsksForTheCost() {
		TLObject document = upload("eingang.pdf", transferIn("0001112223", "10,00 Stück", "04.03.2031"));
		assertEquals(error(document), "ING:Bestandsveraenderung", document.tValueByName("documentType"));
		assertEquals("Inconsistent", status(document, "parseStatus"));
		assertTrue(error(document), error(document).startsWith("Cost missing: 10 of "));
		assertSame(_depot, document.tValueByName("account"));
		assertEquals(10, Positions.quantity(position(ISIN)), CENT);

		assertEquals(1, Fin.all("Transaction").size());
		TLObject transaction = Fin.all("Transaction").get(0);
		set(postings(transaction).get(0), 1500);
		assertEquals("Unbalanced", status(transaction, "balanceStatus"));

		_importer.importDocument(document);
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertEquals(1, Fin.all("Transaction").size());
		assertEquals(1500, number(postings(transaction).get(0), "value"), CENT);
		assertEquals(1500, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
	}

	/** Shares leave at the cost of their lots: no gain, and the document is booked. */
	public void testExchangeOutHasNoGain() {
		upload("eingang.pdf", transferIn("1", "10,00 Stück", "04.03.2031"));
		set(postings(Fin.all("Transaction").get(0)).get(0), 1500);

		TLObject document = upload("ausgang.pdf", exchangeOut("2", "4,00 Stück", "05.03.2031"));
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertTrue(note(document), note(document).contains("left the position without a value"));
		assertEquals(6, Positions.quantity(position(ISIN)), CENT);
		Gains.Summary summary = Gains.of(position(ISIN)).summary(null);
		assertEquals(0, summary.realized(), CENT);
		assertEquals(900, summary.costBasis(), CENT);
	}

	/** A split adds shares without a cost on purpose. */
	public void testSplitNeedsNoCost() {
		upload("eingang.pdf", transferIn("1", "10,00 Stück", "04.03.2031"));
		set(postings(Fin.all("Transaction").get(0)).get(0), 1500);
		TLObject document = upload("split.pdf",
			movement("Aktiensplit", "gutgeschrieben", "2", ISIN, "30 Stück", "05.03.2031", "Split im Verhältnis 1:4"));
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		assertEquals(40, Positions.quantity(position(ISIN)), CENT);
		assertEquals(1500, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
	}

	/** The opening balance takes the cost the bank states, and the market value where it states none. */
	public void testOpeningBalanceWithStatedCost() {
		TLObject document = upload("depotbewertung.csv", valuation("1.250,00", WITH_COST, WITHOUT_COST));
		assertEquals(error(document), "ING:Depotbewertung", document.tValueByName("documentType"));
		assertEquals("Inconsistent", status(document, "parseStatus"));

		Outcome outcome = _importer.openingBalances(document);
		assertEquals(2, outcome.transactions());
		assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		Gains.Summary first = Gains.of(position(ISIN)).summary(null);
		assertEquals(1500, first.costBasis(), CENT);
		assertEquals(-500, first.unrealized().doubleValue(), CENT);
		assertEquals(250, Gains.of(position(OTHER)).summary(null).costBasis(), CENT);

		TLObject snapshot = Fin.all("Snapshot").get(0);
		assertEquals(1500, number(Fin.list(snapshot, "positions").iterator().next(), "costValue"), CENT);
	}

	/** Part of the position is booked already: the opening is its part of the stated cost. */
	public void testPartOfTheStatedCost() {
		upload("eingang.pdf", transferIn("1", "4,00 Stück", "04.03.2031"));
		set(postings(Fin.all("Transaction").get(0)).get(0), 100);
		_importer.openingBalances(upload("depotbewertung.csv", valuation("1.000,00", WITH_COST)));
		// 6 of 10 shares costing 1.500,00.
		assertEquals(1000, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
	}

	/** Documents that state nothing to book are filed at their depot. */
	public void testNothingToBook() {
		for (TLObject document : new TLObject[] { upload("kosten.pdf", costReport("30,00 EUR")),
			upload("order.pdf", orderLetter("Ihre Order vom 16.02.2031 wurde auftragsgemäß gelöscht.")) }) {
			assertEquals(error(document), "Parsed", status(document, "parseStatus"));
			assertSame(_depot, document.tValueByName("account"));
			assertTrue(note(document), note(document).contains("nothing to book"));
			assertNotNull(document.tValueByName("extractedJson"));
		}
		assertTrue(Fin.all("Transaction").isEmpty());
		assertTrue(Fin.all("Snapshot").isEmpty());
	}

	/**
	 * Several documents at once, given in the wrong order: the movements are imported before the
	 * valuation they explain, so it reconciles. A receipt is left out.
	 */
	public void testImportSeveralOldestFirst() {
		TLObject valuation = upload("depotbewertung.csv", valuation("1.000,00", WITH_COST));
		TLObject costs = upload("kosten.pdf", costReport("30,00 EUR"));
		TLObject out = upload("ausgang.pdf", exchangeOut("2", "5,00 Stück", "05.03.2031"));
		TLObject in = upload("eingang.pdf", transferIn("1", "15,00 Stück", "04.03.2031"));
		assertEquals("Inconsistent", status(valuation, "parseStatus"));
		try (Transaction tx = begin()) {
			costs.tUpdateByName("category", Fin.classifier("DocumentCategory", "Receipt"));
			tx.commit();
		}

		assertEquals(List.of(in, out, valuation), _importer.importDocuments(List.of(valuation, costs, out, in)));
		assertEquals(error(valuation), "Parsed", status(valuation, "parseStatus"));
		assertEquals(10, Positions.quantity(position(ISIN)), CENT);
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(1, Fin.all("Snapshot").size());

		// One document, and nothing.
		assertEquals(List.of(out), ImportFunctions.runAll(out));
		assertEquals(List.of(), ImportFunctions.runAll(List.of()));
	}

	public static Test suite() {
		return suite(TestDepotLettersImport.class);
	}
}
