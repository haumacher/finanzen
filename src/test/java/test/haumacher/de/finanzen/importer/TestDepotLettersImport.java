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

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.assign.Exchanges;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.ImportFunctions;
import haumacher.de.finanzen.importer.OpeningBalances.Outcome;
import haumacher.de.finanzen.importer.StatedCosts;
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

	private void hold(double quantity, double cost) {
		upload("bestand.pdf", transferIn("1", String.valueOf(quantity).replace('.', ',') + " Stück", "01.03.2031"));
		set(postings(Fin.all("Transaction").get(0)).get(0), cost);
	}

	private void assertExchanged(TLObject in, TLObject out) {
		for (TLObject document : List.of(in, out)) {
			assertEquals(error(document), "Parsed", status(document, "parseStatus"));
		}
		// The transfer in, and the exchange.
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(0, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
		Gains.Position after = Gains.of(position(OTHER));
		assertEquals(1500, after.summary(null).costBasis(), CENT);
		assertEquals(0, after.summary(null).realized(), CENT);
		assertEquals(1, after.lots().lots().size());
		assertEquals("The day of the first acquisition stays.", "2031-03-01", after.lots().lots().get(0).day().toString());
		assertEquals(5, Positions.quantity(position(OTHER)), CENT);
	}

	/** Both sides of an exchange become one transaction, whichever comes first. */
	public void testExchangeMovesTheCost() {
		hold(10, 1500);
		TLObject out = upload("ausgang.pdf", exchangeOut("2", "10,00 Stück", "05.03.2031"));
		TLObject in = upload("eingang.pdf", exchangeIn("3", "5,00 Stück", "07.03.2031"));
		assertExchanged(in, out);
		assertTrue(note(in), note(in).contains("other side of the exchange"));

		// Again: nothing changes.
		_importer.importDocument(out);
		_importer.importDocument(in);
		assertExchanged(in, out);

		// A sale afterwards has the gain since the first acquisition.
		TLObject exchange = postings(Fin.all("Transaction").get(1)).get(0).tContainer();
		try (Transaction tx = begin()) {
			Assignments.undo(List.of(exchange));
			tx.commit();
		}
		assertEquals(3, Fin.all("Transaction").size());
		assertEquals(0, Gains.of(position(OTHER)).summary(null).costBasis(), CENT);
	}

	public void testExchangeIncomingFirst() {
		hold(10, 1500);
		TLObject in = upload("eingang.pdf", exchangeIn("3", "5,00 Stück", "05.03.2031"));
		assertEquals("Inconsistent", status(in, "parseStatus"));
		TLObject out = upload("ausgang.pdf", exchangeOut("2", "10,00 Stück", "05.03.2031"));
		assertExchanged(in, out);
	}

	/** Another quantity than the ratio says, or too far away: not the other side. */
	public void testNoExchange() {
		hold(10, 1500);
		upload("ausgang.pdf", exchangeOut("2", "10,00 Stück", "05.03.2031"));
		TLObject other = upload("eingang.pdf", exchangeIn("3", "6,00 Stück", "05.03.2031"));
		assertEquals("Inconsistent", status(other, "parseStatus"));
		TLObject late = upload("spaet.pdf", exchangeIn("4", "5,00 Stück", "25.03.2031"));
		assertEquals("Inconsistent", status(late, "parseStatus"));
		assertEquals(4, Fin.all("Transaction").size());
	}

	/** Without a known cost of the shares given away, the cost of the new ones is still missing. */
	public void testExchangeWithoutCost() {
		upload("ausgang.pdf", exchangeOut("2", "10,00 Stück", "05.03.2031"));
		TLObject in = upload("eingang.pdf", exchangeIn("3", "5,00 Stück", "05.03.2031"));
		assertEquals("Inconsistent", status(in, "parseStatus"));
		assertTrue(error(in), error(in).startsWith("Cost missing: 5 of "));
	}

	/** Only the notice of the shares leaving is there: the other side by its ratio, and the notice later. */
	public void testCompleteExchange() {
		hold(10, 1500);
		TLObject out = upload("ausgang.pdf", exchangeOut("2", "10,00 Stück", "05.03.2031"));
		TLObject exchange = postings(Fin.all("Transaction").get(1)).get(0).tContainer();
		assertTrue(Exchanges.refusal(exchange), Exchanges.refusal(exchange).contains("TEST02"));
		try (Transaction tx = begin()) {
			TLObject instrument = Fin.create("Instrument");
			instrument.tUpdateByName("isin", OTHER);
			instrument.tUpdateByName("wkn", "TEST02");
			instrument.tUpdateByName("name", "Artificial Balanced Fund");
			tx.commit();
		}
		assertNull(Exchanges.refusal(exchange));
		try (Transaction tx = begin()) {
			Exchanges.complete(exchange);
			tx.commit();
		}
		assertEquals(5, Positions.quantity(position(OTHER)), CENT);
		assertEquals(1500, Gains.of(position(OTHER)).summary(null).costBasis(), CENT);
		assertNotNull(Exchanges.refusal(exchange));

		TLObject in = upload("eingang.pdf", exchangeIn("3", "5,004 Stück", "07.03.2031"));
		assertEquals(error(in), "Parsed", status(in, "parseStatus"));
		assertEquals(5.004, Positions.quantity(position(OTHER)), 0.00001);
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals("Parsed", status(out, "parseStatus"));
	}

	private TLObject snapshotPosition() {
		return Fin.list(Fin.all("Snapshot").get(0), "positions").iterator().next();
	}

	/** The cost the bank states goes to the shares that came in without one; their notice is complete then. */
	public void testStatedCostForSharesWithoutCost() {
		TLObject in = upload("eingang.pdf", transferIn("1", "10,00 Stück", "04.03.2031"));
		upload("depotbewertung.csv", valuation("1.000,00", WITH_COST));
		assertEquals("Inconsistent", status(in, "parseStatus"));
		TLObject position = snapshotPosition();
		assertEquals(0, StatedCosts.booked(position), CENT);
		assertEquals(1500, StatedCosts.difference(position).doubleValue(), CENT);
		assertNull(StatedCosts.refusal(position));

		assertEquals(1, StatedCosts.take(List.of(position), _importer));

		assertEquals(error(in), "Parsed", status(in, "parseStatus"));
		assertEquals(1500, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
		assertEquals(1, Fin.all("Transaction").size());
		assertEquals("Balanced", status(Fin.all("Transaction").get(0), "balanceStatus"));
		assertEquals(0, StatedCosts.take(List.of(position), _importer));

		_importer.importDocument(in);
		assertEquals(1500, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
		assertEquals(2, postings(Fin.all("Transaction").get(0)).size());
	}

	/** A cost the books have already is corrected by the difference, the facts stay. */
	public void testStatedCostAsAdjustment() {
		hold(10, 1200);
		upload("depotbewertung.csv", valuation("1.000,00", WITH_COST));
		assertEquals(1, StatedCosts.take(List.of(snapshotPosition()), _importer));
		assertEquals(1500, Gains.of(position(ISIN)).summary(null).costBasis(), CENT);
		assertEquals(10, Positions.quantity(position(ISIN)), CENT);
		assertEquals(0, Gains.of(position(ISIN)).summary(null).realized(), CENT);
		assertEquals(2, Fin.all("Transaction").size());
		assertEquals(0, StatedCosts.take(List.of(snapshotPosition()), _importer));
	}

	/** Another quantity, no stated cost: refused. */
	public void testStatedCostRefused() {
		hold(4, 600);
		upload("depotbewertung.csv", valuation("1.250,00", WITH_COST, WITHOUT_COST));
		List<TLObject> positions = List.copyOf(Fin.list(Fin.all("Snapshot").get(0), "positions"));
		assertTrue(StatedCosts.refusal(positions.get(0)), StatedCosts.refusal(positions.get(0)).contains("4"));
		assertNotNull(StatedCosts.refusal(positions.get(1)));
		assertEquals(0, StatedCosts.take(positions, _importer));
		assertEquals(1, Fin.all("Transaction").size());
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
