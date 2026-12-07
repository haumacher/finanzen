/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialGainDocuments;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Gains.Summary;
import haumacher.de.finanzen.ledger.Lots;
import haumacher.de.finanzen.ledger.Positions;

/**
 * The gains of a depot through the import of its documents: settlements of buys and sales, a
 * dividend and a depot statement ({@link ArtificialGainDocuments}, where the expected numbers are
 * computed by hand). Every document is uploaded without a document type, so each is recognized by
 * its script and refused by all others. All values are invented.
 *
 * <p>
 * The test evaluates the parser scripts of all document types for seven documents, which takes
 * some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestGainsImport extends AbstractFinanzenTest {

	private static final double CENT = 0.000001;

	private final DocumentImporter _importer = new DocumentImporter();

	private TLObject _depot;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		account("Verrechnungskonto", "Asset", "IBAN", IBAN.replace(" ", ""));
	}

	private TLObject upload(String name, byte[] content, String type) {
		TLObject document = _importer.upload(name, "application/pdf", content);
		assertEquals((String) document.tValueByName("parseError"), "Parsed", status(document, "parseStatus"));
		assertEquals(type, document.tValueByName("documentType"));
		assertSame(_depot, document.tValueByName("account"));
		return document;
	}

	private TLObject position(String isin) {
		for (TLObject position : Positions.positions(_depot, true)) {
			if (isin.equals(((TLObject) position.tValueByName("instrument")).tValueByName("isin"))) {
				return position;
			}
		}
		throw new AssertionError("No position of " + isin);
	}

	private static void assertNumber(double expected, Object actual) {
		assertNotNull(actual);
		assertEquals(expected, ((Number) actual).doubleValue(), CENT);
	}

	public void testDepotThroughImport() {
		// The sale first: the books lack its buys.
		upload("verkauf.pdf", ArtificialGainDocuments.sale("230,00").toPdf(), "ING:Wertpapierabrechnung");
		TLObject held = position(ArtificialGainDocuments.HELD);
		Summary summary = Gains.summary(held, null);
		assertNumber(8, summary.uncovered());
		// Proceeds 1.034,00 without any cost; the bank states 230,00.
		assertNumber(1034, summary.realized());
		assertNumber(804, summary.statedDifference());
		assertNumber(52.75, summary.taxes());

		upload("kauf-2.pdf", ArtificialGainDocuments.secondBuy().toPdf(), "ING:Wertpapierabrechnung");
		upload("kauf-1.pdf", ArtificialGainDocuments.firstBuy().toPdf(), "ING:Wertpapierabrechnung");
		summary = Gains.summary(held, null);
		assertNumber(0, summary.uncovered());
		assertNumber(7, Positions.quantity(held));
		assertNumber(230, summary.realized());
		assertNumber(0, summary.statedDifference());
		assertNumber(806, summary.costBasis());
		assertNumber(16, summary.costs());
		assertNull(summary.unrealized());
		List<Lots.Lot> lots = Gains.of(held).lots().lots();
		assertEquals(2, lots.size());
		assertNumber(1005, lots.get(0).cost());
		assertNumber(2, lots.get(0).remaining());
		assertNumber(605, lots.get(1).remainingCost());

		// The dividend: no posting on the position, but the income and its taxes name the security.
		TLObject dividend = upload("dividende.pdf", ArtificialGainDocuments.dividend().toPdf(), "ING:Ertragsabrechnung");
		assertEquals(7, Fin.referers(held, "Posting", "account").size() + 4);
		List<TLObject> transactions = haumacher.de.finanzen.ledger.PostingSources.transactionsOf(dividend);
		assertEquals(1, transactions.size());
		assertEquals("Dividend", status(transactions.get(0), "kind"));
		assertEquals("Balanced", status(transactions.get(0), "balanceStatus"));
		int named = 0;
		for (TLObject posting : postings(transactions.get(0))) {
			assertNull(((TLObject) posting.tValueByName("account")).tValueByName("instrument"));
			if (posting.tValueByName("instrument") != null) {
				assertSame(held.tValueByName("instrument"), posting.tValueByName("instrument"));
				named++;
			}
		}
		assertEquals(3, named);
		summary = Gains.summary(held, null);
		assertNumber(7, summary.income());
		assertNumber(54.59, summary.taxes());
		assertNumber(7, Positions.quantity(held));

		upload("kauf-b.pdf", ArtificialGainDocuments.closedBuy().toPdf(), "ING:Wertpapierabrechnung");
		upload("verkauf-b.pdf", ArtificialGainDocuments.closedSale().toPdf(), "ING:Wertpapierabrechnung");
		upload("depotauszug.pdf", ArtificialGainDocuments.statement().toPdf(), "ING:Jahresdepotauszug");
		TLObject closed = position(ArtificialGainDocuments.CLOSED);
		assertEquals(List.of(held), Positions.positions(_depot, false));
		assertNumber(40, Gains.summary(closed, null).realized());
		assertNull(Gains.summary(closed, null).unrealized());

		summary = Gains.summary(held, null);
		assertNumber(875, summary.marketValue());
		assertNumber(69, summary.unrealized());
		// 230 + 69 + 7.
		assertNumber(306, summary.result());

		Summary depot = Gains.summary(_depot, null);
		assertNumber(806, depot.costBasis());
		assertNumber(270, depot.realized());
		assertNumber(69, depot.unrealized());
		assertNumber(7, depot.income());
		assertNumber(16, depot.costs());
		assertNumber(54.59, depot.taxes());
		assertNumber(346, depot.result());
		assertNumber(0, depot.statedDifference());
		assertNumber(0, depot.uncovered());

		Summary first = Gains.summary(_depot, Integer.valueOf(2031));
		assertNumber(40, first.realized());
		assertNumber(10, first.costs());
		assertNumber(0, first.taxes());
		assertNumber(40, first.result());
		Summary second = Gains.summary(_depot, Integer.valueOf(2032));
		assertNumber(230, second.realized());
		assertNumber(7, second.income());
		assertNumber(6, second.costs());
		assertNumber(54.59, second.taxes());
		assertNumber(237, second.result());
		assertEquals(List.of(Integer.valueOf(2032), Integer.valueOf(2031)), Gains.years(_depot));
	}

	/** A sale stating another gain than the lots give: the difference shows, the document stays Parsed. */
	public void testStatedGainDiffers() {
		upload("kauf-1.pdf", ArtificialGainDocuments.firstBuy().toPdf(), "ING:Wertpapierabrechnung");
		TLObject sale = upload("verkauf.pdf", ArtificialGainDocuments.sale("310,00").toPdf(), "ING:Wertpapierabrechnung");

		TLObject held = position(ArtificialGainDocuments.HELD);
		Summary summary = Gains.summary(held, null);
		assertNumber(230, summary.realized());
		assertNumber(-80, summary.statedDifference());
		assertEquals("Parsed", status(sale, "parseStatus"));

		// Imported again, the result is the same.
		_importer.importDocument(sale);
		assertEquals("Parsed", status(sale, "parseStatus"));
		assertNumber(-80, Gains.summary(position(ArtificialGainDocuments.HELD), null).statedDifference());
		assertNumber(2, Positions.quantity(held));
	}

	/**
	 * A dividend for a security the depot has no position of yet: the position is created, so that
	 * the income shows on the Depots page; a depot nobody knows stops the document.
	 */
	public void testDividendWithoutPosition() {
		TLObject dividend = upload("dividende.pdf", ArtificialGainDocuments.dividend().toPdf(), "ING:Ertragsabrechnung");
		TLObject held = position(ArtificialGainDocuments.HELD);
		assertNumber(0, Positions.quantity(held));
		assertNumber(7, Gains.summary(held, null).income());
		assertNumber(1.84, Gains.summary(held, null).taxes());
		assertNumber(7, Gains.summary(_depot, null).result());
		assertEquals(List.of(), Positions.positions(_depot, false));

		// Imported again: one transaction, one position.
		_importer.importDocument(dividend);
		assertEquals(1, Positions.positions(_depot, true).size());
		assertNumber(7, Gains.summary(_depot, null).income());
		assertEquals(1, Fin.all("Transaction").size());
	}

	public void testDividendOfUnknownDepot() {
		try (com.top_logic.knowledge.service.Transaction tx = begin()) {
			for (TLObject identifier : Fin.list(_depot, "identifiers")) {
				identifier.tUpdateByName("value", "5555555555");
			}
			tx.commit();
		}
		TLObject document = _importer.upload("dividende.pdf", "application/pdf", ArtificialGainDocuments.dividend().toPdf());
		assertEquals("Failed", status(document, "parseStatus"));
		String reason = (String) document.tValueByName("parseError");
		assertTrue(reason, reason.startsWith("Unknown depot: no account has an identifier of kind DepotNumber with the value 1234567890."));
		assertEquals(0, Fin.all("Transaction").size());
		assertEquals(1, Fin.list(document, "missingIdentifiers").size());
	}

	public static Test suite() {
		return suite(TestGainsImport.class);
	}
}
