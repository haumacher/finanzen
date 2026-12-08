/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialDepotStatement;
import test.haumacher.de.finanzen.parser.ArtificialDepotStatement.Position;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.OpeningBalances.Outcome;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Positions;

/**
 * Review probe for the opening balances: two depot statements of consecutive years taken over one
 * after the other, with a corrected cost basis in between. All values are invented.
 *
 * <p>
 * The statements are artificial PDF files; the detection of the document type evaluates every
 * parser script, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestOpeningBalancesProbe extends AbstractFinanzenTest {

	private static final double CENT = 0.000001;

	private static final String FIRST = "XX000TEST010";

	private static final String SECOND = "XX000TEST028";

	private final DocumentImporter _importer = new DocumentImporter();

	private TLObject _depot;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_depot = account("Depot", "Asset", "DepotNumber", DEPOT);
	}

	private static Position first(String quantity, String price, String value) {
		return new Position(quantity, List.of("ARTIFICIAL TECH FUND", "Inhaber-Anteile"), FIRST, "TEST01",
			price, value);
	}

	private static Position second(String price, String value) {
		return new Position("2,5", List.of("Artificial Balanced Fund I", "Inhaber-Anteile LD"), SECOND, "TEST02",
			price, value);
	}

	private TLObject upload(String name, String documentDate, String statementDate, String total,
			Position... positions) {
		byte[] pdf = new ArtificialDepotStatement(documentDate, statementDate, DEPOT, List.of("Erika Mustermann"),
			List.of(positions), positions.length, null, String.valueOf(positions.length), total).toPdf();
		return _importer.upload(name, "application/pdf", pdf);
	}

	private TLObject position(String isin) {
		for (TLObject position : Positions.positions(_depot, true)) {
			if (isin.equals(((TLObject) position.tValueByName("instrument")).tValueByName("isin"))) {
				return position;
			}
		}
		throw new AssertionError("No position of " + isin);
	}

	private static List<TLObject> openingsOn(TLObject account) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : Fin.all("Transaction")) {
			if (!"Opening".equals(status(transaction, "kind"))) {
				continue;
			}
			for (TLObject posting : postings(transaction)) {
				if (posting.tValueByName("account") == account) {
					result.add(transaction);
				}
			}
		}
		result.sort((a, b) -> ((Date) a.tValueByName("executedAt")).compareTo((Date) b.tValueByName("executedAt")));
		return result;
	}

	/**
	 * The second statement adds the two shares the books lack, keeps the corrected cost basis of
	 * the first, and both statements reconcile.
	 */
	public void testTwoStatementsAndCorrectedCost() {
		TLObject older = upload("depotauszug-2031.pdf", "09.01.2032", "31.12.2031", "1.250,00 EUR",
			first("10", "100,00 EUR", "1.000,00 EUR"), second("100,00 EUR", "250,00 EUR"));
		_importer.openingBalances(older);
		assertEquals("Parsed", status(older, "parseStatus"));

		// The user knows the real purchase price of the first position: 900,00.
		TLObject opening = openingsOn(position(FIRST)).get(0);
		try (Transaction tx = begin()) {
			for (TLObject posting : postings(opening)) {
				boolean own = posting.tValueByName("account") == position(FIRST);
				posting.tUpdateByName("value", own ? 900.0 : -900.0);
				if (!own) {
					posting.tUpdateByName("amount", -900.0);
				}
			}
			tx.commit();
		}
		assertEquals("Balanced", status(opening, "balanceStatus"));
		assertEquals(900, Gains.summary(position(FIRST), null).costBasis(), CENT);

		TLObject newer = upload("depotauszug-2032.pdf", "08.01.2033", "31.12.2032", "1.800,00 EUR",
			first("12", "125,00 EUR", "1.500,00 EUR"), second("120,00 EUR", "300,00 EUR"));
		assertEquals(String.valueOf(newer.tValueByName("parseError")), "Inconsistent", status(newer, "parseStatus"));

		Outcome outcome = _importer.openingBalances(newer);
		assertEquals(outcome.reasons() + " / " + newer.tValueByName("parseError") + " / " + status(newer, "parseStatus"), 1, outcome.transactions());
		assertEquals(0, outcome.accounts());

		List<TLObject> openings = openingsOn(position(FIRST));
		assertEquals(2, openings.size());
		assertEquals(LocalDate.of(2032, 12, 31), Fin.day((Date) openings.get(1).tValueByName("executedAt")));
		assertEquals(12, Positions.quantity(position(FIRST)), CENT);
		// Two shares at the unit value of the newer statement (1.500,00 / 12), not its value minus
		// the corrected cost of the first ten.
		assertEquals(250, number(postingOf(openings.get(1), position(FIRST)), "value"), CENT);
		assertEquals(1150, Gains.summary(position(FIRST), null).costBasis(), CENT);
		// The value of the second position changed, its quantity did not: nothing is booked.
		assertEquals(1, openingsOn(position(SECOND)).size());

		assertEquals((String) newer.tValueByName("parseError"), "Parsed", status(newer, "parseStatus"));
		assertEquals("Parsed", status(older, "parseStatus"));

		// The corrected cost of the first ten shares is still there.
		double cost = Gains.summary(position(FIRST), null).costBasis();
		assertTrue("Cost basis " + cost, cost > 900 - CENT && cost < 1500 + CENT);
		assertEquals(900, number(postingOf(openings.get(0), position(FIRST)), "value"), CENT);

		// Nothing more on a repetition of either statement.
		assertEquals(0, _importer.openingBalances(older).transactions());
		assertEquals(0, _importer.openingBalances(newer).transactions());
		assertEquals(3, Fin.all("Transaction").size());
		assertEquals("Parsed", status(older, "parseStatus"));
		assertEquals("Parsed", status(newer, "parseStatus"));
	}

	private static TLObject postingOf(TLObject transaction, TLObject account) {
		for (TLObject posting : postings(transaction)) {
			if (posting.tValueByName("account") == account) {
				return posting;
			}
		}
		throw new AssertionError("No posting on the account.");
	}

	public static Test suite() {
		return suite(TestOpeningBalancesProbe.class);
	}
}
