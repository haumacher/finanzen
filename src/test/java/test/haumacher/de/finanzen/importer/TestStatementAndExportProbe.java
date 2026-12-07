/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialAccountCsv.Row;
import test.haumacher.de.finanzen.parser.ArtificialBankStatement;
import test.haumacher.de.finanzen.parser.ArtificialBankStatement.Booking;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.ValueParsers;

/**
 * Review probe across two packages that were built independently: the bookings of a printed account
 * statement (PDF, mixed case, value date only) and the same bookings as the bank's export (CSV,
 * written here in upper case with the purpose in one line) are one set of postings, whichever
 * comes first. All values are invented.
 *
 * <p>
 * Starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestStatementAndExportProbe extends AbstractFinanzenTest {

	private static final ArtificialBankStatement STATEMENT = ArtificialBankStatement.FIRST;

	private static final String IBAN_OF_STATEMENT =
		ValueParsers.germanIban(ArtificialBankStatement.BANK_CODE, STATEMENT.account());

	/** The bookings of the statement as an export of the same account, the newest line first. */
	private static ArtificialIbanAccountCsv export() {
		List<Row> rows = new ArrayList<>();
		for (Booking booking : STATEMENT.bookings()) {
			String counterparty = booking.counterparty() == null ? "" : booking.counterparty().toUpperCase(Locale.ROOT);
			String purpose = String.join(" ", booking.purpose()).toUpperCase(Locale.ROOT);
			rows.add(0, new Row(booking.valueDate(), booking.valueDate(), counterparty, booking.bookingText(), purpose,
				booking.amount()));
		}
		return ArtificialIbanAccountCsv
			.descending(STATEMENT.date() + " 08:00", "01.01.2031 - " + STATEMENT.date(), STATEMENT.newBalance(), rows)
			.withIban(IBAN_OF_STATEMENT);
	}

	private void check(boolean statementFirst) {
		TLObject account = account("Extra", "Asset", "IBAN", IBAN_OF_STATEMENT);
		DocumentImporter importer = new DocumentImporter();
		byte[] pdf = STATEMENT.toPdf();
		byte[] csv = export().toBytes();

		TLObject first = statementFirst ? importer.upload("statement.pdf", "application/pdf", pdf)
			: importer.upload("export.csv", "text/csv", csv);
		int lines = STATEMENT.bookings().size();
		assertEquals((String) first.tValueByName("parseError"), lines, Fin.all("Transaction").size());

		TLObject second = statementFirst ? importer.upload("export.csv", "text/csv", csv)
			: importer.upload("statement.pdf", "application/pdf", pdf);

		// The second source adds no booking, and every posting on the account knows both documents.
		assertEquals((String) second.tValueByName("parseError"), lines, Fin.all("Transaction").size());
		int onAccount = 0;
		for (TLObject posting : Fin.all("Posting")) {
			if (posting.tValueByName("account") == account) {
				onAccount++;
				assertEquals(2, PostingSources.of(posting).size());
			}
		}
		assertEquals(lines, onAccount);

		// Importing both again changes nothing.
		importer.importDocument(first);
		importer.importDocument(second);
		assertEquals(lines, Fin.all("Transaction").size());
	}

	public void testStatementThenExport() {
		check(true);
	}

	public void testExportThenStatement() {
		check(false);
	}

	public static Test suite() {
		return suite(TestStatementAndExportProbe.class);
	}
}
