/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.util.Collection;

import com.top_logic.knowledge.service.CommitActions;
import com.top_logic.model.TLClass;
import com.top_logic.model.TLEnumeration;
import com.top_logic.model.TLObject;
import com.top_logic.model.TLStructuredTypePart;
import com.top_logic.model.annotate.TLChangeHandler;
import com.top_logic.model.annotate.TLLifecycleHandler;

/**
 * The one place computing <code>finanzen:Transaction#balanceStatus</code>.
 *
 * <p>
 * The rule: a transaction without postings, or whose posting values do not sum up to 0 (absolute
 * sum of at least {@link #TOLERANCE}), is <code>Unbalanced</code>; otherwise it is
 * <code>Balanced</code>. The status <code>Inconsistent</code> is a mark some writer set on purpose:
 * it is kept while the postings do not balance and replaced by <code>Balanced</code> as soon as
 * they do.
 * </p>
 *
 * <p>
 * The rule is annotated in the model (<code>finanzen.model.xml</code>) and runs in the commit of
 * every transaction that creates a <code>Transaction</code> (lifecycle handler), changes the
 * postings of one, or changes the value of a posting (change handlers), whoever writes: a form, the
 * import, a script or an agent.
 * </p>
 */
public class BalanceStatusRule implements TLChangeHandler, TLLifecycleHandler {

	/**
	 * The absolute sum of the posting values from which on a transaction is not balanced: half a
	 * cent, so that the rounding noise of adding <code>double</code> values does not count.
	 */
	public static final double TOLERANCE = 0.005;

	private static final String TRANSACTION = "Transaction";

	private static final String POSTINGS = "postings";

	private static final String VALUE = "value";

	private static final String BALANCE_STATUS = "balanceStatus";

	@Override
	public void created(TLObject object, CommitActions commitActions) {
		update(object);
	}

	@Override
	public void changed(TLObject object, TLStructuredTypePart attribute, Object oldValue, Object newValue,
			CommitActions commitActions) {
		// Either the postings of a transaction or the value of a posting changed.
		TLObject transaction = isTransaction(object) ? object : object.tContainer();
		if (transaction != null && isTransaction(transaction)) {
			update(transaction);
		}
	}

	private static boolean isTransaction(TLObject object) {
		return TRANSACTION.equals(object.tType().getName());
	}

	/**
	 * Sets the balance status of the given transaction from its postings.
	 */
	public static void update(TLObject transaction) {
		TLClass type = (TLClass) transaction.tType();
		TLEnumeration statusType = (TLEnumeration) type.getPart(BALANCE_STATUS).getType();
		Object current = transaction.tValueByName(BALANCE_STATUS);

		Object status;
		if (balanced(transaction)) {
			status = statusType.getClassifier("Balanced");
		} else if (current != null && current == statusType.getClassifier("Inconsistent")) {
			status = current;
		} else {
			status = statusType.getClassifier("Unbalanced");
		}
		if (status != current) {
			transaction.tUpdateByName(BALANCE_STATUS, status);
		}
	}

	/**
	 * Whether the given transaction has postings whose values sum up to 0.
	 */
	public static boolean balanced(TLObject transaction) {
		Collection<?> postings = (Collection<?>) transaction.tValueByName(POSTINGS);
		if (postings == null || postings.isEmpty()) {
			return false;
		}
		return Math.abs(valueSum(postings)) < TOLERANCE;
	}

	private static double valueSum(Collection<?> postings) {
		double sum = 0;
		for (Object posting : postings) {
			Object value = ((TLObject) posting).tValueByName(VALUE);
			if (value instanceof Number number) {
				sum += number.doubleValue();
			}
		}
		return sum;
	}
}
