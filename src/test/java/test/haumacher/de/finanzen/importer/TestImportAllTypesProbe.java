/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv;
import test.haumacher.de.finanzen.parser.ArtificialDepotStatement;
import test.haumacher.de.finanzen.parser.ArtificialHoldings;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;

/**
 * Review probe that composes the import pipeline with the parsers written independently of it: an
 * account statement (CSV) in two overlapping exports and in its two layouts, and the detection of the document type among
 * all parser scripts of the application. All values are invented.
 *
 * <p>
 * Starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestImportAllTypesProbe extends AbstractFinanzenTest {

	private DocumentImporter _importer;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_importer = new DocumentImporter();
	}

	private static String type(TLObject document) {
		return (String) document.tValueByName("documentType");
	}

	private static String error(TLObject document) {
		return (String) document.tValueByName("parseError");
	}

	public void testOverlappingAccountStatements() {
		TLObject giro = account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);

		TLObject first = _importer.upload("export-1.csv", "text/csv", ArtificialAccountCsv.EXPORT.toBytes());
		assertEquals(error(first), "ING:Umsatzanzeige", type(first));
		assertEquals(error(first), "Parsed", status(first, "parseStatus"));

		List<TLObject> booked = Fin.all("Transaction");
		assertEquals(5, booked.size());
		Set<Object> keys = new HashSet<>();
		double sum = 0;
		for (TLObject tx : booked) {
			// One-sided: one posting on the current account, not balanced, with its row key.
			assertEquals(1, postings(tx).size());
			assertSame(giro, postings(tx).get(0).tValueByName("account"));
			assertEquals("Unbalanced", status(tx, "balanceStatus"));
			assertNotNull(postings(tx).get(0).tValueByName("sourceLineHash"));
			keys.add(postings(tx).get(0).tValueByName("sourceLineHash"));
			sum += number(postings(tx).get(0), "value");
		}
		assertEquals(5, keys.size());
		assertEquals(-849.62, sum, 0.001);

		// The later export shares four lines and has two new ones; the oldest line is missing.
		TLObject second = _importer.upload("export-2.csv", "text/csv", ArtificialAccountCsv.LATER_EXPORT.toBytes());
		assertEquals(error(second), "Parsed", status(second, "parseStatus"));
		assertEquals(7, Fin.all("Transaction").size());
		double total = 0;
		for (TLObject tx : Fin.all("Transaction")) {
			total += number(postings(tx).get(0), "value");
		}
		// The balance the later export states, reproduced by the postings of both imports.
		assertEquals(-899.12, total, 0.001);

		// Importing the first export again changes nothing.
		_importer.importDocument(first);
		assertEquals(7, Fin.all("Transaction").size());
	}

	/**
	 * The layout of the account statement that states the IBAN and a running balance: all lines are
	 * booked one-sided, the stated balance reconciles, and an overlapping export in either layout
	 * adds its new lines only.
	 */
	public void testOverlappingIbanLayoutStatements() {
		TLObject giro = account("Giro", "Asset", "IBAN", ArtificialAccountCsv.IBAN);

		TLObject first = _importer.upload("export-1.csv", "text/csv", ArtificialIbanAccountCsv.EXPORT.toBytes());
		assertEquals(error(first), "ING:Umsatzanzeige", type(first));
		assertEquals(error(first), "Parsed", status(first, "parseStatus"));

		List<TLObject> booked = Fin.all("Transaction");
		assertEquals(5, booked.size());
		Set<Object> keys = new HashSet<>();
		double sum = 0;
		for (TLObject tx : booked) {
			assertEquals(1, postings(tx).size());
			assertSame(giro, postings(tx).get(0).tValueByName("account"));
			assertEquals("Unbalanced", status(tx, "balanceStatus"));
			keys.add(postings(tx).get(0).tValueByName("sourceLineHash"));
			sum += number(postings(tx).get(0), "value");
		}
		assertEquals(5, keys.size());
		assertFalse(keys.contains(null));
		assertEquals(-849.62, sum, 0.001);

		// The same bookings exported in the other layout: nothing new.
		TLObject otherLayout = _importer.upload("export-old.csv", "text/csv", ArtificialAccountCsv.EXPORT.toBytes());
		assertEquals(error(otherLayout), "Parsed", status(otherLayout, "parseStatus"));
		assertEquals(5, Fin.all("Transaction").size());

		// The later export shares four lines and has two new ones.
		TLObject second =
			_importer.upload("export-2.csv", "text/csv", ArtificialIbanAccountCsv.LATER_EXPORT.toBytes());
		assertEquals(error(second), "ING:Umsatzanzeige", type(second));
		assertEquals(error(second), "Parsed", status(second, "parseStatus"));
		assertEquals(7, Fin.all("Transaction").size());
		double total = 0;
		for (TLObject tx : Fin.all("Transaction")) {
			total += number(postings(tx).get(0), "value");
		}
		assertEquals(-899.12, total, 0.001);

		// The same later export saved by a spreadsheet (tabs, UTF-8): nothing new.
		TLObject tabs =
			_importer.upload("export-2.tsv", "text/csv", ArtificialIbanAccountCsv.LATER_EXPORT.toTabBytes());
		assertEquals(error(tabs), "ING:Umsatzanzeige", type(tabs));
		assertEquals(7, Fin.all("Transaction").size());
	}

	public void testUnknownAccountOfStatementStopsTheLine() {
		TLObject document = _importer.upload("export.csv", "text/csv", ArtificialAccountCsv.EXPORT.toBytes());
		assertEquals("Failed", status(document, "parseStatus"));
		assertTrue(error(document), error(document).contains(ArtificialAccountCsv.IBAN));
		assertEquals(0, Fin.all("Transaction").size());
	}

	/** Each document is recognized by exactly one script, whatever the import then says. */
	public void testDetectionAmongAllScripts() {
		TLObject holdings = _importer.upload("holdings.pdf", "application/pdf", ArtificialHoldings.SINGLE.toPdf());
		assertEquals(error(holdings), "ING:Bestandsdetails", type(holdings));

		TLObject statement =
			_importer.upload("statement.pdf", "application/pdf", ArtificialDepotStatement.TWO_PAGES.toPdf());
		assertEquals(error(statement), "ING:Jahresdepotauszug", type(statement));

		TLObject csv = _importer.upload("export.csv", "text/csv", ArtificialAccountCsv.EXPORT.toBytes());
		assertEquals(error(csv), "ING:Umsatzanzeige", type(csv));
	}

	public static Test suite() {
		return suite(TestImportAllTypesProbe.class);
	}
}
