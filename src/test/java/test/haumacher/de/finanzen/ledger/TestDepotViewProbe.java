/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialBuySettlement;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.ledger.Positions;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedSnapshotPosition;

/**
 * Review probe that composes the import with the numbers of the Depots page: what the import books
 * and stores is what the page computes, and the page agrees with the verdict of the import. All
 * values are invented.
 *
 * <p>
 * Starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestDepotViewProbe extends AbstractFinanzenTest {

	private static ParseResult snapshotOf(String quantity) {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("kind", "probe");
		return new ParseResult("TEST:Manual", "sha256:test", fields, List.of(),
			List.of(new ProposedSnapshot(new AccountRef.Depot(DEPOT), LocalDate.of(2032, 12, 31),
				new BigDecimal("1260.00"),
				List.of(new ProposedSnapshotPosition("YY0000TEST25", "TEST02", "Artificial Industries",
					new BigDecimal(quantity), new BigDecimal("105"), new BigDecimal("1260.00"))))),
			List.of());
	}

	public void testImportedBuyAndStatementOnTheDepotsPage() {
		TLObject depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		account("Giro", "Asset", "IBAN", IBAN);
		DocumentImporter importer = new DocumentImporter();

		// 12 shares for 1.242,00, bought on 11.11.2032.
		TLObject buy = importer.upload("order.pdf", "application/pdf", ArtificialBuySettlement.SINGLE_ORDER.toPdf());
		assertEquals((String) buy.tValueByName("parseError"), "Parsed", status(buy, "parseStatus"));

		assertEquals(List.of(depot), Positions.depots());
		List<TLObject> positions = Positions.positions(depot, false);
		assertEquals(1, positions.size());
		TLObject position = positions.get(0);
		assertEquals(12.0, Positions.quantity(position), 0.0);
		assertEquals(1242.0, Positions.bookedValue(position), 0.0);
		assertEquals(1242.0, Positions.depotBookedValue(depot), 0.0);
		// No statement yet: nothing to compare with.
		assertNull(Positions.difference(position));

		// A statement that agrees: the import says Parsed, the page says difference 0.
		TLObject agreeing = importer.upload("statement.pdf", "application/pdf", new byte[] { 1 });
		importer.book(agreeing, snapshotOf("12"));
		assertEquals("Parsed", status(agreeing, "parseStatus"));
		assertEquals(12.0, Positions.snapshotQuantity(position), 0.0);
		assertEquals(0.0, Positions.difference(position), 0.0);
		assertEquals(105.0, Positions.snapshotPrice(position), 0.0);
		assertEquals(1260.0, Positions.snapshotValue(position), 0.0);

		// A later statement of the same day that disagrees: Inconsistent, and the page shows -1.
		TLObject disagreeing = importer.upload("statement-2.pdf", "application/pdf", new byte[] { 2 });
		importer.book(disagreeing, snapshotOf("13"));
		assertEquals("Inconsistent", status(disagreeing, "parseStatus"));
	}

	public static Test suite() {
		return suite(TestDepotViewProbe.class);
	}
}
