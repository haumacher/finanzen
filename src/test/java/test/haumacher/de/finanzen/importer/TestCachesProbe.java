/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.knowledge.service.KBUtils;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Ledger;

/**
 * Review probe for the lookup structures added for long histories: they are caches and must never
 * answer from a state that is gone. A line that was booked, deleted by the user and imported again
 * must be booked again (the row key index must forget it), and the ledger must show every committed
 * change at once. All values are invented.
 *
 * <p>
 * Starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestCachesProbe extends AbstractFinanzenTest {

	private static double sumOnAccount(TLObject account) {
		double sum = 0;
		for (TLObject posting : Fin.all("Posting")) {
			if (posting.tValueByName("account") == account) {
				sum += number(posting, "value");
			}
		}
		return sum;
	}

	public void testDeletedLineIsBookedAgainAndTheLedgerFollows() {
		TLObject giro = account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);
		DocumentImporter importer = new DocumentImporter();
		TLObject export = importer.upload("export.csv", "text/csv", ArtificialAccountCsv.EXPORT.toBytes());
		assertEquals(5, Fin.all("Transaction").size());
		LocalDate today = LocalDate.of(2032, 6, 1);
		assertEquals(-849.62, Ledger.sheet(giro, Ledger.ALL, today).closingValue().doubleValue(), 0.001);

		// A second import knows every line.
		importer.importDocument(export);
		assertEquals(5, Fin.all("Transaction").size());

		// The user deletes two of the bookings.
		List<TLObject> doomed = new ArrayList<>(Fin.all("Transaction")).subList(0, 2);
		double removed = 0;
		for (TLObject transaction : doomed) {
			removed += number(postings(transaction).get(0), "value");
		}
		try (Transaction tx = begin()) {
			KBUtils.deleteAll(doomed);
			tx.commit();
		}
		assertEquals(3, Fin.all("Transaction").size());
		assertEquals(-849.62 - removed, Ledger.sheet(giro, Ledger.ALL, today).closingValue().doubleValue(), 0.001);
		assertEquals(sumOnAccount(giro), Ledger.sheet(giro, Ledger.ALL, today).closingValue().doubleValue(), 0.001);

		// Importing the statement again books exactly the deleted lines again.
		importer.importDocument(export);
		assertEquals(5, Fin.all("Transaction").size());
		assertEquals(-849.62, Ledger.sheet(giro, Ledger.ALL, today).closingValue().doubleValue(), 0.001);
		assertEquals(-849.62, sumOnAccount(giro), 0.001);

		// And once more: nothing is added.
		importer.importDocument(export);
		assertEquals(5, Fin.all("Transaction").size());
	}

	public static Test suite() {
		return suite(TestCachesProbe.class);
	}
}
