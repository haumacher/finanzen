/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;

import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.BalanceStatusRule;

/**
 * Test of {@link BalanceStatusRule} as annotated in the model: the balance status follows the
 * postings for plain model operations, no view and no import involved.
 *
 * <p>
 * The test starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestBalanceStatusRule extends AbstractFinanzenTest {

	private TLObject _cash;

	private TLObject _expense;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_cash = account("Cash", "Asset", null, null);
		_expense = account("Food", "Expense", null, null);
	}

	private static TLObject posting(TLObject account, double value) {
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(value));
		posting.tUpdateByName("value", Double.valueOf(value));
		return posting;
	}

	/** A transaction created without any status and without postings. */
	private static TLObject createEmpty() {
		try (Transaction tx = begin()) {
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", new Date());
			tx.commit();
			return transaction;
		}
	}

	private static void add(TLObject transaction, TLObject account, double value) {
		try (Transaction tx = begin()) {
			List<TLObject> postings = postings(transaction);
			postings.add(posting(account, value));
			transaction.tUpdateByName("postings", postings);
			tx.commit();
		}
	}

	private static String balance(TLObject transaction) {
		return status(transaction, "balanceStatus");
	}

	public void testCreatedWithoutPostingsIsUnbalanced() {
		assertEquals("Unbalanced", balance(createEmpty()));
	}

	public void testCreatedWithBalancedPostings() {
		TLObject transaction;
		try (Transaction tx = begin()) {
			transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", new Date());
			// A writer claiming the wrong status is corrected.
			transaction.tUpdateByName("balanceStatus", Fin.classifier("BalanceStatus", "Unbalanced"));
			transaction.tUpdateByName("postings", List.of(posting(_cash, -10.10), posting(_expense, 10.10)));
			tx.commit();
		}
		assertEquals("Balanced", balance(transaction));
	}

	public void testAddingAndRemovingPostings() {
		TLObject transaction = createEmpty();

		add(transaction, _cash, -12.34);
		assertEquals("One-sided.", "Unbalanced", balance(transaction));

		add(transaction, _expense, 12.34);
		assertEquals("Balanced", balance(transaction));

		try (Transaction tx = begin()) {
			postings(transaction).get(1).tDelete();
			tx.commit();
		}
		assertEquals(1, postings(transaction).size());
		assertEquals("Unbalanced", balance(transaction));

		add(transaction, _expense, 12.34);
		assertEquals("Balanced", balance(transaction));

		// Taking the postings out of the transaction without deleting them.
		List<TLObject> removed = postings(transaction);
		try (Transaction tx = begin()) {
			transaction.tUpdateByName("postings", new ArrayList<>());
			tx.commit();
		}
		assertEquals("Unbalanced", balance(transaction));
		assertTrue(removed.get(0).tValid());
	}

	public void testChangingTheValueOfAPosting() {
		TLObject transaction = createEmpty();
		add(transaction, _cash, -50);
		add(transaction, _expense, 50);
		assertEquals("Balanced", balance(transaction));

		TLObject expense = postings(transaction).get(1);
		try (Transaction tx = begin()) {
			expense.tUpdateByName("value", Double.valueOf(49.99));
			tx.commit();
		}
		assertEquals("Unbalanced", balance(transaction));

		// Less than half a cent is rounding noise.
		try (Transaction tx = begin()) {
			expense.tUpdateByName("value", Double.valueOf(50.004));
			tx.commit();
		}
		assertEquals("Balanced", balance(transaction));
	}

	/** The mark Inconsistent stays while the postings do not balance and goes when they do. */
	public void testInconsistentIsResetWhenBalanced() {
		TLObject transaction = createEmpty();
		add(transaction, _cash, -50);
		try (Transaction tx = begin()) {
			transaction.tUpdateByName("balanceStatus", Fin.classifier("BalanceStatus", "Inconsistent"));
			tx.commit();
		}
		assertEquals("Inconsistent", balance(transaction));

		add(transaction, _expense, 40);
		assertEquals("Still not balanced.", "Inconsistent", balance(transaction));

		add(transaction, _expense, 10);
		assertEquals("Balanced", balance(transaction));
	}

	public static Test suite() {
		return suite(TestBalanceStatusRule.class);
	}
}
