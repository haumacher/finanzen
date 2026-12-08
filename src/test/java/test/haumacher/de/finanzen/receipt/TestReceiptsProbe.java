/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.receipt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialPdf;

import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;
import haumacher.de.finanzen.receipt.ReceiptReader;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * Review probe for the receipts: an accepted receipt together with what exists already - taking
 * the assignment back, the statement of the payment imported once more, and the same receipt
 * accepted again. All values are invented.
 */
@SuppressWarnings("javadoc")
public class TestReceiptsProbe extends AbstractFinanzenTest {

	private static final String GIRO_IBAN = "DE00123456789012345678";

	private static final String FACTS = "{\"date\": \"2031-09-02\", \"total\": 432.10, \"currency\": \"EUR\","
		+ " \"counterparty\": \"Werkstatt Beispiel GmbH\", \"purpose\": \"Inspektion\","
		+ " \"invoiceNumber\": \"RE-2031-0815\", \"identifiers\": [\"X-QZ4711\"], \"suggestedAccount\": null,"
		+ " \"problem\": null}";

	private DocumentImporter _importer;

	private TLObject _giro;

	private TLObject _car;

	private TLObject _statement;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		ReceiptReader reader = new ReceiptReader() {
			@Override
			public Reading read(BinaryData file, List<KnownAccount> accounts) {
				return new Reading("assistant:test/fake-model", FACTS);
			}
		};
		_importer = new DocumentImporter(new Receipts(reader));
		_giro = account("Giro", "Asset", "IBAN", GIRO_IBAN);
		_car = account("Auto", "Expense", null, null);
		try (Transaction tx = begin()) {
			TLObject identifier = Fin.create("AccountIdentifier");
			identifier.tUpdateByName("kind", Fin.classifier("IdentifierKind", "Custom"));
			identifier.tUpdateByName("kindName", "Kennzeichen");
			identifier.tUpdateByName("value", "X-QZ 4711");
			List<TLObject> identifiers = new ArrayList<>(Fin.list(_car, "identifiers"));
			identifiers.add(identifier);
			_car.tUpdateByName("identifiers", identifiers);

			_statement = Fin.create("Document");
			_statement.tUpdateByName("fileName", "statement");
			_statement.tUpdateByName("uploadedAt", new Date());
			_statement.tUpdateByName("contentHash", "statement");
			_statement.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
			_statement.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Pending"));
			tx.commit();
		}
	}

	/** The statement with the payment of the invoice, as a statement import books it. */
	private void importStatement() {
		LocalDate day = LocalDate.of(2031, 9, 5);
		Map<String, Object> attributes = new LinkedHashMap<>();
		attributes.put("bookingDate", day);
		attributes.put("valueDate", day);
		attributes.put("counterparty", "WERKSTATT BEISPIEL GMBH");
		ProposedPosting posting = new ProposedPosting(new AccountRef.Iban(GIRO_IBAN), new BigDecimal("-432.10"),
			new BigDecimal("-432.10"), null, "TEST:Statement:1", Integer.valueOf(1), attributes);
		_importer.book(_statement, new ParseResult("TEST:Statement", "sha256:test", Map.of(),
			List.of(new ProposedTransaction(day, null, "WERKSTATT BEISPIEL GMBH", List.of(posting))), List.of(),
			List.of()));
		assertEquals((String) _statement.tValueByName("parseError"), "Parsed", status(_statement, "parseStatus"));
	}

	private static double sum(TLObject transaction) {
		BigDecimal sum = BigDecimal.ZERO;
		for (TLObject posting : postings(transaction)) {
			sum = sum.add(BigDecimal.valueOf(number(posting, "value")));
		}
		return sum.doubleValue();
	}

	private static double booked(TLObject account) {
		double sum = 0;
		for (TLObject posting : Fin.all("Posting")) {
			if (posting.tValueByName("account") == account) {
				sum += number(posting, "value");
			}
		}
		return sum;
	}

	public void testStatementAgainUndoAndAcceptAgain() {
		importStatement();
		TLObject payment = PostingSources.transactionsOf(_statement).iterator().next();
		byte[] invoice = new ArtificialPdf().text(70, 100, "Werkstatt Beispiel GmbH")
			.text(70, 130, "Rechnung RE-2031-0815 vom 02.09.2031").text(70, 160, "Fahrzeug: X-QZ4711")
			.text(70, 220, "Rechnungsbetrag 432,10 EUR").toPdf();
		TLObject receipt = _importer.upload("rechnung.pdf", "application/pdf", invoice);
		assertEquals((String) receipt.tValueByName("parseError"), "Proposed", status(receipt, "parseStatus"));
		Receipts.accept(receipt, null, false);
		assertEquals("Balanced", status(payment, "balanceStatus"));

		// The statement comes once more: the line is the booked one, the counter posting stays.
		importStatement();
		assertEquals(1, Fin.all("Transaction").size());
		assertEquals(2, postings(payment).size());
		assertEquals("Balanced", status(payment, "balanceStatus"));
		assertEquals(0.0, sum(payment), 0.0);
		assertEquals(List.of(receipt), new ArrayList<>(Fin.list(payment, "attachedDocuments")));

		// The same file again is the same document, and it is not booked a second time.
		assertEquals(receipt, _importer.upload("kopie.pdf", "application/pdf", invoice));
		assertEquals("Parsed", status(receipt, "parseStatus"));
		assertEquals(2, Fin.all("Posting").size());

		// Taking the assignment back never deletes the posting of the receipt: it has a source.
		try (Transaction tx = begin()) {
			Assignments.undo(List.of(payment));
			tx.commit();
		}
		assertEquals(2, Fin.all("Posting").size());
		assertEquals(-432.10, booked(_giro), 0.000001);
		assertEquals(432.10, booked(_car), 0.000001);
		assertEquals(2, Fin.all("Transaction").size());
		for (TLObject transaction : Fin.all("Transaction")) {
			assertEquals(1, postings(transaction).size());
			assertEquals("Unbalanced", status(transaction, "balanceStatus"));
		}
		TLObject own = PostingSources.transactionsOf(receipt).iterator().next();
		assertNotSame(payment, own);
		assertTrue("The receipt moved away with its posting.", Fin.list(payment, "attachedDocuments").isEmpty());
		assertEquals(List.of(receipt), new ArrayList<>(Fin.list(own, "attachedDocuments")));

		// Assigning the account again brings the two together.
		try (Transaction tx = begin()) {
			Assignments.assign(List.of(payment), _car, null, null, Assignments.MANUAL, null, true);
			tx.commit();
		}
		assertEquals(1, Fin.all("Transaction").size());
		assertEquals(2, Fin.all("Posting").size());
		assertEquals("Balanced", status(payment, "balanceStatus"));
		assertEquals(432.10, booked(_car), 0.000001);
	}

	public static Test suite() {
		return suite(TestReceiptsProbe.class);
	}
}
