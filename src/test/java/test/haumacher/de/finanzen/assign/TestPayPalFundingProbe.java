/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.assign;

import java.time.LocalDate;
import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialPayPalCsv;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;

/**
 * Review probe that composes three packages built independently: a debit on the bank account that
 * the user assigned to the PayPal account, and the PayPal export that later states the funding of
 * the same day. The funding line must become the other half of that transfer, not a second booking,
 * and the balances PayPal states must still be reproduced. All values are invented.
 *
 * <p>
 * Starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestPayPalFundingProbe extends AbstractFinanzenTest {

	public void testFundingIsTheOtherHalfOfTheDebit() {
		TLObject giro = account("Giro", "Asset", "IBAN", IBAN);
		TLObject paypal = account("PayPal", "Asset", null, null);

		// The debit of 59,90 on the bank account, booked one day after PayPal moved the money.
		TLObject debit;
		try (Transaction tx = begin()) {
			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", giro);
			posting.tUpdateByName("amount", -59.90);
			posting.tUpdateByName("value", -59.90);
			debit = Fin.create("Transaction");
			debit.tUpdateByName("executedAt", Fin.date(LocalDate.of(2032, 5, 4)));
			debit.tUpdateByName("description", "PayPal Lastschrift");
			debit.tUpdateByName("postings", List.of(posting));
			tx.commit();
		}
		assertEquals("Unbalanced", status(debit, "balanceStatus"));

		try (Transaction tx = begin()) {
			Assignments.assign(List.of(debit), paypal, null, null, Assignments.MANUAL, null, true);
			tx.commit();
		}
		assertEquals("Balanced", status(debit, "balanceStatus"));
		assertEquals(2, postings(debit).size());

		// The export: purchase -59,90, funding +59,90 (the same second), a payment received with a
		// fee, a refund. The funding is the counter posting that already exists.
		TLObject export = new DocumentImporter().upload("paypal.csv", "text/csv",
			ArtificialPayPalCsv.EXPORT.toBytes(), paypal);

		assertEquals((String) export.tValueByName("parseError"), "Parsed", status(export, "parseStatus"));
		// The transfer and three more: purchase, payment received, refund.
		assertEquals(4, Fin.all("Transaction").size());
		assertEquals(2, postings(debit).size());
		TLObject counter = postings(debit).get(0).tValueByName("account") == paypal ? postings(debit).get(0)
			: postings(debit).get(1);
		assertSame(paypal, counter.tValueByName("account"));
		assertEquals(1, PostingSources.of(counter).size());
		assertEquals("Balanced", status(debit, "balanceStatus"));

		// The PayPal account ends at the balance its last line states: 117,51.
		double balance = 0;
		for (TLObject posting : Fin.all("Posting")) {
			if (posting.tValueByName("account") == paypal) {
				balance += number(posting, "value");
			}
		}
		assertEquals(117.51, balance, 0.001);
	}

	public static Test suite() {
		return suite(TestPayPalFundingProbe.class);
	}
}
