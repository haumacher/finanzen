/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Transactions;

/**
 * Test of {@link Transactions}: what a table shows of a transaction in one row - its open amount,
 * its turnover, its accounts, its counterparty and purpose. All values are invented.
 */
@SuppressWarnings("javadoc")
public class TestTransactionColumns extends AbstractFinanzenTest {

	private static TLObject transaction(Object... accountsValuesTexts) {
		try (Transaction tx = begin()) {
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", Fin.date(LocalDate.of(2033, 2, 1)));
			List<TLObject> postings = new ArrayList<>();
			for (int n = 0; n < accountsValuesTexts.length; n += 4) {
				TLObject posting = Fin.create("Posting");
				posting.tUpdateByName("account", accountsValuesTexts[n]);
				posting.tUpdateByName("amount", accountsValuesTexts[n + 1]);
				posting.tUpdateByName("value", accountsValuesTexts[n + 1]);
				posting.tUpdateByName("counterparty", accountsValuesTexts[n + 2]);
				posting.tUpdateByName("purpose", accountsValuesTexts[n + 3]);
				postings.add(posting);
			}
			transaction.tUpdateByName("postings", postings);
			tx.commit();
			return transaction;
		}
	}

	public void testOneSidedLine() {
		TLObject giro = account("Giro", "Asset", null, null);

		TLObject line = transaction(giro, Double.valueOf(-42.5), "Invented Market", "Purchase\n  of   3 items");

		assertEquals(Double.valueOf(-42.5), Transactions.openAmount(line));
		assertEquals(Double.valueOf(42.5), Transactions.turnover(line));
		assertEquals(List.of(giro), Transactions.accounts(line));
		assertEquals("Invented Market", Transactions.counterparty(line));
		assertEquals("Purchase of 3 items", Transactions.purpose(line));
	}

	public void testBalancedTransaction() {
		TLObject giro = account("Giro", "Asset", null, null);
		TLObject food = account("Food", "Expense", null, null);
		TLObject fee = account("Fees", "Expense", null, null);

		TLObject balanced = transaction(food, Double.valueOf(40.1), null, null, giro, Double.valueOf(-42.5),
			"Invented Market", null, fee, Double.valueOf(2.4), null, "Service", giro, Double.valueOf(0), "Other", null);

		assertNull("Nothing is open.", Transactions.openAmount(balanced));
		assertEquals(Double.valueOf(42.5), Transactions.turnover(balanced));
		assertEquals(List.of(food, giro, fee), Transactions.accounts(balanced));
		// Those of the first posting that states one.
		assertEquals("Invented Market", Transactions.counterparty(balanced));
		assertEquals("Service", Transactions.purpose(balanced));
	}

	public void testIncompleteAndEmpty() {
		TLObject wallet = account("Wallet", "Asset", null, null);
		TLObject fee = account("Fees", "Expense", null, null);

		// A payment received with its fee: the gross amount is open.
		TLObject received =
			transaction(wallet, Double.valueOf(97.51), null, null, fee, Double.valueOf(2.49), null, null);
		assertEquals(Double.valueOf(100.0), Transactions.openAmount(received));
		assertEquals(Double.valueOf(100.0), Transactions.turnover(received));
		assertNull(Transactions.counterparty(received));
		assertNull(Transactions.purpose(received));

		TLObject empty = transaction();
		assertNull(Transactions.openAmount(empty));
		assertNull(Transactions.turnover(empty));
		assertEquals(List.of(), Transactions.accounts(empty));
	}

	public static Test suite() {
		return suite(TestTransactionColumns.class);
	}
}
