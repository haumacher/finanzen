/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.assign;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.SideEffectFree;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

import haumacher.de.finanzen.assign.Suggestions.Suggestion;

/**
 * Categorizing open lines as TL-Script functions for the views: every public static method is the
 * function <code>finAssign</code> + its capitalized name. The rules are described at
 * {@link Assignments} and {@link Suggestions}.
 *
 * <p>
 * The functions that change data do not commit: they are called in a transaction of the view (an
 * <code>&lt;execute-script&gt;</code> in a <code>&lt;with-transaction&gt;</code>, the
 * <code>&lt;update&gt;</code> of a column). Where transactions are expected, a single transaction, a
 * collection of them or nothing is accepted: that is what the selection of a table holds.
 * </p>
 */
@ScriptPrefix(AssignFunctions.PREFIX)
public class AssignFunctions extends TLScriptFunctions {

	/**
	 * The common prefix of the names of the functions.
	 */
	public static final String PREFIX = "finAssign";

	/**
	 * The open lines: the transactions with postings whose values do not sum up to 0.
	 */
	@SideEffectFree
	public static List<TLObject> openLines() {
		return Suggestions.openLines();
	}

	/**
	 * Why the transactions cannot all be balanced with a counter posting on the account.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s.
	 * @param account
	 *        The <code>finanzen:Account</code> for the counter postings.
	 * @param merge
	 *        Whether the other halves of transfers are merged.
	 * @return The reason in the language of the user, nothing if the assignment is possible.
	 */
	@SideEffectFree
	public static String refusal(Object transactions, TLObject account, boolean merge) {
		return Assignments.refusal(list(transactions), account, merge);
	}

	/**
	 * The transactions that would be merged into the given ones as the other half of a transfer, if
	 * the account were assigned as their counter account.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s.
	 * @param account
	 *        The <code>finanzen:Account</code> for the counter postings, nothing for none.
	 */
	@SideEffectFree
	public static List<TLObject> partners(Object transactions, TLObject account) {
		return account == null ? List.of()
			: new ArrayList<>(Assignments.plan(list(transactions), account, true).values());
	}

	/**
	 * Balances every given transaction with a counter posting on the account, or by merging the
	 * other half of a transfer. All or nothing: fails with the reason, if one of them cannot be
	 * balanced.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s.
	 * @param account
	 *        The <code>finanzen:Account</code> for the counter postings.
	 * @param kind
	 *        The <code>finanzen:TransactionKind</code> the transactions get, nothing to keep theirs.
	 * @param memo
	 *        The memo of the counter postings, nothing for none.
	 * @param merge
	 *        Whether to merge the other half of a transfer found on the account instead of creating
	 *        a counter posting.
	 * @return The number of balanced transactions.
	 */
	public static double counterAccount(Object transactions, @Mandatory TLObject account, TLObject kind, String memo,
			boolean merge) {
		return Assignments.assign(list(transactions), account, kind, memo, Assignments.MANUAL, null, merge).size();
	}

	/**
	 * Creates the booking rule repeating an assignment, from the first of the given transactions by
	 * day: its counterparty as condition.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s.
	 * @param account
	 *        The counter <code>finanzen:Account</code> of the rule.
	 * @param kind
	 *        The <code>finanzen:TransactionKind</code> of the rule, nothing for none.
	 * @return The <code>finanzen:BookingRule</code>, new or an existing one with the same condition
	 *         and counter account; nothing if the line states no text.
	 */
	public static TLObject remember(Object transactions, @Mandatory TLObject account, TLObject kind) {
		TLObject first = null;
		for (TLObject transaction : list(transactions)) {
			if (first == null || day(transaction) < day(first)) {
				first = transaction;
			}
		}
		return first == null ? null : Assignments.remember(first, account, kind);
	}

	private static long day(TLObject transaction) {
		Object day = transaction.tValueByName("executedAt");
		return day instanceof Date date ? date.getTime() : Long.MAX_VALUE;
	}

	/**
	 * The counter account proposed for an open line, by a booking rule or else by the earlier
	 * bookings of the same counterparty.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The <code>finanzen:Account</code>, nothing if there is no proposal.
	 */
	@SideEffectFree
	public static TLObject suggestion(@Mandatory TLObject transaction) {
		Suggestion suggestion = Suggestions.shared().of(transaction);
		return suggestion == null ? null : suggestion.account();
	}

	/**
	 * The booking rule proposing the counter account of an open line.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The <code>finanzen:BookingRule</code>, nothing if no rule decides the line.
	 */
	@SideEffectFree
	public static TLObject suggestionRule(@Mandatory TLObject transaction) {
		Suggestion suggestion = Suggestions.shared().of(transaction);
		return suggestion == null ? null : suggestion.rule();
	}

	/**
	 * Where the proposal for an open line comes from, as a text in the language of the user: the
	 * name of the rule, or "as before" with the number of earlier lines.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The text, nothing if there is no proposal.
	 */
	@SideEffectFree
	public static String suggestionOrigin(@Mandatory TLObject transaction) {
		Suggestion suggestion = Suggestions.shared().of(transaction);
		if (suggestion == null) {
			return null;
		}
		if (suggestion.rule() != null) {
			return Assignments.text("origin.rule", "Rule \"{0}\"", suggestion.rule().tValueByName("name"));
		}
		return Assignments.text("origin.history", "as before ({0}×)", Integer.valueOf(suggestion.cases()));
	}

	/**
	 * Those of the given transactions that have a proposal.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s; nothing for all open lines.
	 */
	@SideEffectFree
	public static List<TLObject> suggested(Object transactions) {
		Suggestions suggestions = Suggestions.shared();
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : orOpen(transactions)) {
			if (suggestions.of(transaction) != null) {
				result.add(transaction);
			}
		}
		return result;
	}

	/**
	 * Takes over the proposals of the given transactions; those without proposal stay as they are.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s; nothing for all open lines.
	 * @return The number of balanced transactions.
	 */
	public static double applySuggestions(Object transactions) {
		return Assignments.applySuggestions(orOpen(transactions)).size();
	}

	/**
	 * The open lines the conditions of a rule hold for, whether it is active or not.
	 *
	 * @param rule
	 *        A <code>finanzen:BookingRule</code>.
	 */
	@SideEffectFree
	public static List<TLObject> ruleMatches(@Mandatory TLObject rule) {
		return Suggestions.openMatches(rule);
	}

	/**
	 * Whether an assignment put a posting into the transaction, so that it can be undone.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 */
	@SideEffectFree
	public static boolean assigned(@Mandatory TLObject transaction) {
		return Assignments.assigned(transaction);
	}

	/**
	 * How the transaction was balanced by an assignment.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The <code>finanzen:Assignment</code> of its first posting an assignment put there,
	 *         nothing if there is none.
	 */
	@SideEffectFree
	public static TLObject assignment(@Mandatory TLObject transaction) {
		return Assignments.assignment(transaction);
	}

	/**
	 * Takes back the assignments of the given transactions: a counter posting an assignment created
	 * is removed, the other half of a transfer becomes a transaction of its own again. A posting
	 * from a document or entered by hand is never removed.
	 *
	 * @param transactions
	 *        One or several <code>finanzen:Transaction</code>s.
	 * @return The number of transactions an assignment was taken back of.
	 */
	public static double undo(Object transactions) {
		List<TLObject> assigned = new ArrayList<>();
		for (TLObject transaction : list(transactions)) {
			if (Assignments.assigned(transaction)) {
				assigned.add(transaction);
			}
		}
		Assignments.undo(assigned);
		return assigned.size();
	}

	private static List<TLObject> orOpen(Object transactions) {
		return transactions == null ? Suggestions.openLines() : list(transactions);
	}

	/** What a selection holds: nothing, one object or several. */
	private static List<TLObject> list(Object value) {
		List<TLObject> result = new ArrayList<>();
		if (value instanceof Collection<?> collection) {
			for (Object element : collection) {
				if (element instanceof TLObject object && object.tValid()) {
					result.add(object);
				}
			}
		} else if (value instanceof TLObject object && object.tValid()) {
			result.add(object);
		}
		return result;
	}

	/**
	 * Whether a transaction has only the shares leaving in an exchange of securities.
	 *
	 * @param transaction
	 *        The transaction, nothing if none is selected.
	 */
	@SideEffectFree
	public static boolean isExchange(TLObject transaction) {
		return Exchanges.isExchange(transaction);
	}

	/**
	 * Why the incoming side of an exchange of securities cannot be added to a transaction, nothing if
	 * it can.
	 *
	 * @param transaction
	 *        The transaction of the shares leaving, nothing if none is selected.
	 */
	@SideEffectFree
	public static String exchangeRefusal(TLObject transaction) {
		return Exchanges.refusal(transaction);
	}

	/**
	 * Adds the incoming side of an exchange of securities whose notice is missing. Does not commit.
	 *
	 * @param transaction
	 *        The transaction of the shares leaving.
	 * @return The new posting.
	 */
	public static TLObject completeExchange(@Mandatory TLObject transaction) {
		return Exchanges.complete(transaction);
	}
}
