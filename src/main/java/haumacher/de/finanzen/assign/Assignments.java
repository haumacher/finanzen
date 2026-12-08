/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.assign;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.top_logic.basic.util.ResKey;
import com.top_logic.model.TLObject;
import com.top_logic.util.Resources;
import com.top_logic.util.error.TopLogicException;

import haumacher.de.finanzen.assign.Suggestions.Suggestion;
import haumacher.de.finanzen.importer.BookingTexts;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.PostingOrder;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.ledger.Transactions;
import haumacher.de.finanzen.receipt.ReceiptMatching;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * Balancing open lines with a counter posting, and taking that back. Every method must be called in
 * a transaction of the caller and either does all of its work or throws, so that the caller rolls
 * back: a command over many transactions is all or nothing.
 *
 * <p>
 * <b>Assigning a counter account</b> ({@link #assign}) gives every transaction one further posting
 * on the account whose value is the negated sum of the values of its postings, rounded to cents;
 * the amount is the value, because the account holds money. The balance status follows from the
 * rule of the model ({@link BalanceStatusRule}). The command refuses as a whole ({@link #refusal}),
 * if the account is bound to an instrument (the number of shares cannot be derived), or if one of
 * the transactions is balanced already, or has its line on that very account.
 * </p>
 *
 * <p>
 * <b>What an assignment did is marked</b>: the posting it put into the transaction carries
 * <code>Posting.assignedBy</code> (<code>Manual</code>: the command; <code>History</code>,
 * <code>Rule</code>: a proposal taken over; <code>Automatic</code>: a rule at import), and a
 * transaction balanced by a rule names it in <code>Transaction.appliedRule</code>.
 * </p>
 *
 * <p>
 * <b>A transfer between own accounts</b> has two halves, one in the statement of each account.
 * When the counter account B of a line on account A already has the other half - an unbalanced
 * transaction with a single posting on B whose value balances the line and whose days are within
 * {@link #TRANSFER_WINDOW_DAYS} days of it ({@link #partner}) - no counter posting is created: the
 * posting of the other half moves into the transaction of the line and its emptied transaction is
 * deleted ({@link #merge}). Of several possible halves the one nearest in time is taken, then the
 * first in the order of the ledger ({@link PostingOrder}); they are interchangeable for the books,
 * the user sees the choice before confirming and the undo separates the halves again. The moved
 * posting is marked like a counter posting. The other order - the statement of B arrives after the
 * counter posting was created - is recognized by the import (<code>BookingStep</code>).
 * </p>
 *
 * <p>
 * <b>A receipt waiting for its payment</b> is such an other half, too: the one-sided transaction an
 * accepted receipt without payment left on its account ({@link Receipts}). For it the window is the
 * one a payment has to follow its receipt in ({@link ReceiptMatching#inWindow}), not the few days of
 * a transfer: assigning the account of the receipt to the payment merges the two.
 * </p>
 *
 * <p>
 * <b>The receipt follows its posting</b>: a document is attached to a transaction
 * (<code>Transaction.attachedDocuments</code>) either by the user, or because it is the receipt of
 * one of the postings - the document of a source of the posting whose row key is the one of a
 * receipt ({@link #receiptsOf}). An attachment of the second sort belongs to the transaction that
 * holds that posting, through every operation here that moves a posting ({@link #follow}): a merge
 * brings it along, an undo that makes the posting a transaction of its own takes it there and
 * removes it from the transaction the posting left (unless another posting of the same receipt
 * stays), a later merge brings it back. An attachment the user added is never moved by an undo;
 * when a merge deletes the emptied transaction of the other half, its attachments and notes go to
 * the transaction that remains, so that nothing is lost.
 * </p>
 *
 * <p>
 * <b>Undo</b> ({@link #undo}) works on the marked postings only: a marked posting no document
 * states is removed; a marked posting a document states (the other half of a transfer, merged in or
 * confirmed by a statement since) is never removed - it becomes a one-sided transaction of its own
 * again, with its receipt attached if it is the posting of a receipt. A posting from a document that was not put there by an assignment, and a posting entered in
 * the form, are never touched. The description and kind a rule gave the transaction stay.
 * </p>
 */
public final class Assignments {

	/** Assigned by the command naming an account. */
	public static final String MANUAL = "Manual";

	/** A proposal from the history, taken over. */
	public static final String HISTORY = "History";

	/** A proposal of a rule, taken over. */
	public static final String RULE = "Rule";

	/** Assigned by an automatic rule at import. */
	public static final String AUTOMATIC = "Automatic";

	/**
	 * The number of days two halves of a transfer may be apart: a transfer leaves one account and
	 * arrives on the other within a few days (a weekend in between).
	 */
	public static final int TRANSFER_WINDOW_DAYS = 3;

	private static final String PREFIX = "finanzen.assign.";

	private Assignments() {
		// Static functions only.
	}

	/**
	 * Why the transactions cannot all be balanced with a counter posting on the account.
	 *
	 * @return The reason in the language of the user, <code>null</code> if nothing speaks against
	 *         the assignment.
	 */
	public static String refusal(Collection<? extends TLObject> transactions, TLObject account) {
		return refusal(transactions, account, true);
	}

	/**
	 * Like {@link #refusal(Collection, TLObject)}.
	 *
	 * @param merge
	 *        Whether the other halves of transfers are merged: a selected transaction that is merged
	 *        into another one needs no counter posting.
	 */
	public static String refusal(Collection<? extends TLObject> transactions, TLObject account, boolean merge) {
		if (account == null) {
			return text("noAccount", "No counter account was chosen.");
		}
		if (account.tValueByName("instrument") != null) {
			return text("position",
				"{0} is the position of a security: a counter posting there needs a number of shares, which cannot be derived from an amount. Nothing was assigned. Use the form of the transaction for it.",
				label(account));
		}
		Map<TLObject, TLObject> partners = plan(transactions, account, merge);
		for (TLObject transaction : transactions) {
			if (partners.containsValue(transaction)) {
				continue;
			}
			if (!Suggestions.open(transaction)) {
				return text("balanced", "The transaction \"{0}\" is balanced already. Nothing was assigned.",
					describe(transaction));
			}
			TLObject line = Suggestions.line(transaction);
			if (line.tValueByName("account") == account) {
				return text("sameAccount",
					"The line \"{0}\" is on the account {1} itself; a counter posting on the same account balances nothing. Nothing was assigned.",
					describe(transaction), label(account));
			}
		}
		return null;
	}

	/**
	 * Balances every transaction with a counter posting on the account, or by merging the other
	 * half of a transfer, see {@link Assignments}.
	 *
	 * @param transactions
	 *        The open lines.
	 * @param account
	 *        The counter account.
	 * @param kind
	 *        The <code>finanzen:TransactionKind</code> the transactions get, <code>null</code> to keep
	 *        theirs.
	 * @param memo
	 *        The memo of the counter postings, <code>null</code> for none.
	 * @param origin
	 *        The name of the <code>finanzen:Assignment</code> to mark the postings with.
	 * @param rule
	 *        The rule the assignment comes from, <code>null</code> for none.
	 * @param merge
	 *        Whether to look for the other half of a transfer on the account.
	 * @return The balanced transactions.
	 * @throws TopLogicException
	 *         With the reason of {@link #refusal}, if one of the transactions cannot be balanced;
	 *         nothing must be committed then.
	 */
	public static List<TLObject> assign(Collection<? extends TLObject> transactions, TLObject account, TLObject kind,
			String memo, String origin, TLObject rule, boolean merge) {
		String refusal = refusal(transactions, account, merge);
		if (refusal != null) {
			throw new TopLogicException(ResKey.text(refusal));
		}
		Map<TLObject, TLObject> partners = plan(transactions, account, merge);
		Set<TLObject> consumed = identitySet();
		consumed.addAll(partners.values());

		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : sorted(transactions)) {
			if (consumed.contains(transaction)) {
				continue;
			}
			TLObject partner = partners.get(transaction);
			if (partner != null) {
				merge(transaction, partner, origin);
			} else {
				counterPosting(transaction, account, memo, origin);
			}
			if (kind != null) {
				transaction.tUpdateByName("kind", kind);
			}
			if (rule != null) {
				transaction.tUpdateByName("appliedRule", rule);
				String description = Fin.text(rule, "description");
				if (description != null) {
					transaction.tUpdateByName("description", description);
				}
			}
			BalanceStatusRule.update(transaction);
			if (!BalanceStatusRule.balanced(transaction)) {
				throw new TopLogicException(ResKey.text(text("notBalanced",
					"The transaction \"{0}\" could not be balanced. Nothing was assigned.", describe(transaction))));
			}
			result.add(transaction);
		}
		return result;
	}

	private static void counterPosting(TLObject transaction, TLObject account, String memo, String origin) {
		double open = Transactions.openAmount(transaction).doubleValue();
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(-open));
		posting.tUpdateByName("value", Double.valueOf(-open));
		posting.tUpdateByName("memo", memo == null || memo.isBlank() ? null : memo.trim());
		posting.tUpdateByName("assignedBy", Fin.classifier("Assignment", origin));
		List<TLObject> postings = new ArrayList<>(Fin.list(transaction, "postings"));
		postings.add(posting);
		transaction.tUpdateByName("postings", postings);
	}

	/**
	 * Which of the transactions are balanced by merging which other half, see {@link Assignments}.
	 *
	 * @return The other half per transaction that has one, in the order the transactions are
	 *         processed. No transaction is the other half of two.
	 */
	public static Map<TLObject, TLObject> plan(Collection<? extends TLObject> transactions, TLObject account,
			boolean merge) {
		Map<TLObject, TLObject> result = new LinkedHashMap<>();
		if (!merge || account == null || account.tValueByName("instrument") != null) {
			return result;
		}
		Set<TLObject> used = identitySet();
		for (TLObject transaction : sorted(transactions)) {
			if (used.contains(transaction) || !Suggestions.open(transaction)) {
				continue;
			}
			TLObject line = Suggestions.line(transaction);
			if (line.tValueByName("account") == account) {
				continue;
			}
			TLObject partner = partner(transaction, account, used);
			if (partner != null) {
				result.put(transaction, partner);
				used.add(partner);
				used.add(transaction);
			}
		}
		return result;
	}

	/**
	 * The other half of a transfer for an open line: an unbalanced transaction with a single posting
	 * on the account whose value balances the line, within {@link #TRANSFER_WINDOW_DAYS} days - or,
	 * if that posting is the one of a receipt, with the line in the window of a payment of that
	 * receipt; the nearest in time, then the first in the order of the ledger.
	 *
	 * @param excluded
	 *        Transactions that are not available.
	 * @return The transaction, <code>null</code> if there is none.
	 */
	public static TLObject partner(TLObject transaction, TLObject account, Set<TLObject> excluded) {
		Double open = Transactions.openAmount(transaction);
		if (open == null) {
			return null;
		}
		// The postings that can be the other half first: only those few are put into the order of
		// the ledger, not all postings of the account for every line.
		List<TLObject> halves = new ArrayList<>();
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			if (!posting.tValid() || !(posting.tValueByName("value") instanceof Number value)
				|| Math.abs(value.doubleValue() + open.doubleValue()) >= BalanceStatusRule.TOLERANCE) {
				continue;
			}
			TLObject other = posting.tContainer();
			if (other == null || other == transaction || excluded.contains(other)
				|| Fin.list(other, "postings").size() != 1) {
				continue;
			}
			halves.add(posting);
		}
		Set<LocalDate> days = days(transaction);
		TLObject best = null;
		long bestDistance = Long.MAX_VALUE;
		for (TLObject posting : PostingOrder.sorted(halves)) {
			TLObject other = posting.tContainer();
			long distance = distance(days, days(other));
			boolean near = distance <= TRANSFER_WINDOW_DAYS || (receipt(posting)
				&& ReceiptMatching.inWindow(Fin.day((Date) other.tValueByName("executedAt")), days));
			if (near && distance < bestDistance) {
				best = other;
				bestDistance = distance;
			}
		}
		return best;
	}

	/** Whether the posting is the one of a receipt the assistant read. */
	private static boolean receipt(TLObject posting) {
		return !receiptsOf(posting).isEmpty();
	}

	/**
	 * The days a transaction states: its day of execution and the booking and value dates of its
	 * postings.
	 */
	public static Set<LocalDate> days(TLObject transaction) {
		Set<LocalDate> result = new LinkedHashSet<>();
		add(result, (Date) transaction.tValueByName("executedAt"));
		for (TLObject posting : Fin.list(transaction, "postings")) {
			add(result, (Date) posting.tValueByName("bookingDate"));
			add(result, (Date) posting.tValueByName("valueDate"));
		}
		return result;
	}

	private static void add(Set<LocalDate> days, Date date) {
		if (date != null) {
			days.add(Fin.day(date));
		}
	}

	/**
	 * The smallest number of days between a day of the one and a day of the other set.
	 *
	 * @return The distance, {@link Long#MAX_VALUE} if one of the sets is empty.
	 */
	public static long distance(Collection<LocalDate> days, Collection<LocalDate> others) {
		long result = Long.MAX_VALUE;
		for (LocalDate day : days) {
			for (LocalDate other : others) {
				result = Math.min(result, Math.abs(ChronoUnit.DAYS.between(day, other)));
			}
		}
		return result;
	}

	/**
	 * The receipts of a posting: the documents of its sources whose row key is the one of a receipt
	 * the assistant read. Such a document is attached to the transaction that holds the posting.
	 */
	public static List<TLObject> receiptsOf(TLObject posting) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject source : PostingSources.of(posting)) {
			String key = Fin.text(source, "lineHash");
			TLObject document = (TLObject) source.tValueByName("document");
			if (key != null && key.startsWith(Receipts.ROW_KEY_PREFIX) && document != null
				&& !result.contains(document)) {
				result.add(document);
			}
		}
		return result;
	}

	/**
	 * Lets the receipts of postings follow them, see {@link Assignments}: each receipt of one of the
	 * postings is attached to the transaction that holds them now and, if no posting of the
	 * transaction they left is a posting of that receipt, no longer attached there. Other
	 * attachments of both transactions are not touched.
	 *
	 * @param postings
	 *        The postings that moved.
	 * @param from
	 *        The transaction they left, <code>null</code> if it does not exist any more.
	 * @param to
	 *        The transaction that holds them now.
	 */
	public static void follow(Collection<? extends TLObject> postings, TLObject from, TLObject to) {
		List<TLObject> receipts = new ArrayList<>();
		for (TLObject posting : postings) {
			for (TLObject receipt : receiptsOf(posting)) {
				if (!receipts.contains(receipt)) {
					receipts.add(receipt);
				}
			}
		}
		if (receipts.isEmpty()) {
			return;
		}
		List<TLObject> attached = new ArrayList<>(Fin.list(to, "attachedDocuments"));
		boolean added = false;
		for (TLObject receipt : receipts) {
			if (!attached.contains(receipt)) {
				attached.add(receipt);
				added = true;
			}
		}
		if (added) {
			to.tUpdateByName("attachedDocuments", attached);
		}
		if (from == null || !from.tValid() || from == to) {
			return;
		}
		List<TLObject> staying = new ArrayList<>();
		for (TLObject posting : Fin.list(from, "postings")) {
			staying.addAll(receiptsOf(posting));
		}
		List<TLObject> left = new ArrayList<>(Fin.list(from, "attachedDocuments"));
		if (left.removeIf(document -> receipts.contains(document) && !staying.contains(document))) {
			from.tUpdateByName("attachedDocuments", left);
		}
	}

	/**
	 * Makes one transaction of the two halves of a transfer: the posting of the other half moves
	 * into the transaction, which keeps its description, kind and day and gets the attached
	 * documents and notes of the other one (it is deleted, nothing of it may get lost) - among them
	 * the receipt of a moved posting, which is attached in any case ({@link #follow}); the emptied
	 * transaction is deleted.
	 */
	public static void merge(TLObject transaction, TLObject other, String origin) {
		List<TLObject> moved = new ArrayList<>(Fin.list(other, "postings"));
		other.tUpdateByName("postings", new ArrayList<>());
		List<TLObject> postings = new ArrayList<>(Fin.list(transaction, "postings"));
		for (TLObject posting : moved) {
			posting.tUpdateByName("assignedBy", Fin.classifier("Assignment", origin));
			postings.add(posting);
		}
		transaction.tUpdateByName("postings", postings);

		List<TLObject> documents = new ArrayList<>(Fin.list(transaction, "attachedDocuments"));
		for (TLObject document : Fin.list(other, "attachedDocuments")) {
			if (!documents.contains(document)) {
				documents.add(document);
			}
		}
		transaction.tUpdateByName("attachedDocuments", documents);
		String notes = (String) other.tValueByName("notes");
		if (notes != null && !notes.isBlank()) {
			String own = (String) transaction.tValueByName("notes");
			transaction.tUpdateByName("notes", own == null || own.isBlank() ? notes : own + "\n" + notes);
		}
		other.tDelete();
		follow(moved, null, transaction);
	}

	/**
	 * Takes over the proposals of the given transactions, see {@link Suggestions}. A transaction
	 * without proposal, and one that is not open (any more), is left as it is.
	 *
	 * @return The balanced transactions.
	 */
	public static List<TLObject> applySuggestions(Collection<? extends TLObject> transactions) {
		// All proposals first: they must not depend on the order they are taken over in.
		Suggestions suggestions = new Suggestions();
		Map<TLObject, Suggestion> proposals = new LinkedHashMap<>();
		for (TLObject transaction : sorted(transactions)) {
			Suggestion suggestion = suggestions.of(transaction);
			if (suggestion != null) {
				proposals.put(transaction, suggestion);
			}
		}
		List<TLObject> result = new ArrayList<>();
		for (Map.Entry<TLObject, Suggestion> entry : proposals.entrySet()) {
			TLObject transaction = entry.getKey();
			Suggestion suggestion = entry.getValue();
			if (!Suggestions.open(transaction)) {
				// The other half of a transfer that was merged a moment ago.
				continue;
			}
			result.addAll(apply(transaction, suggestion, suggestion.rule() == null ? HISTORY : RULE));
		}
		return result;
	}

	private static List<TLObject> apply(TLObject transaction, Suggestion suggestion, String origin) {
		TLObject rule = suggestion.rule();
		return assign(List.of(transaction), suggestion.account(),
			rule == null ? null : (TLObject) rule.tValueByName("kind"), null, origin, rule, true);
	}

	/**
	 * Applies the automatic rules to transactions the import booked just now: a one-sided
	 * transaction whose deciding rule ({@link Suggestions#rule(TLObject)}) is automatic is balanced
	 * and marked with it. A line decided by a rule that only proposes stays open, also if an
	 * automatic rule of lower priority matches.
	 *
	 * @return The number of balanced transactions per rule, in the order of first use.
	 */
	public static Map<TLObject, Integer> applyAutomatic(Collection<? extends TLObject> transactions) {
		Map<TLObject, Integer> result = new LinkedHashMap<>();
		Suggestions suggestions = new Suggestions();
		if (suggestions.rules().stream().noneMatch(rule -> Boolean.TRUE.equals(rule.tValueByName("automatic")))) {
			return result;
		}
		for (TLObject transaction : transactions) {
			if (!Suggestions.open(transaction) || Fin.list(transaction, "postings").size() != 1) {
				continue;
			}
			TLObject rule = suggestions.rule(transaction);
			if (rule == null || !Boolean.TRUE.equals(rule.tValueByName("automatic"))) {
				continue;
			}
			apply(transaction, new Suggestion((TLObject) rule.tValueByName("counterAccount"), rule, 0), AUTOMATIC);
			result.merge(rule, Integer.valueOf(1), Integer::sum);
		}
		return result;
	}

	/**
	 * Whether the transaction has a posting an assignment put there.
	 */
	public static boolean assigned(TLObject transaction) {
		for (TLObject posting : Fin.list(transaction, "postings")) {
			if (posting.tValueByName("assignedBy") != null) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The kind of assignment that balanced the transaction: the mark of its first marked posting.
	 *
	 * @return The <code>finanzen:Assignment</code>, <code>null</code> if no posting is marked.
	 */
	public static TLObject assignment(TLObject transaction) {
		for (TLObject posting : Fin.list(transaction, "postings")) {
			Object mark = posting.tValueByName("assignedBy");
			if (mark != null) {
				return (TLObject) mark;
			}
		}
		return null;
	}

	/**
	 * Takes back what assignments did to the transactions, see {@link Assignments}. A transaction
	 * without marked posting is left as it is.
	 *
	 * @return The transactions that were changed.
	 */
	public static List<TLObject> undo(Collection<? extends TLObject> transactions) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : transactions) {
			if (transaction == null || !transaction.tValid() || !assigned(transaction)) {
				continue;
			}
			List<TLObject> kept = new ArrayList<>();
			List<TLObject> removed = new ArrayList<>();
			List<TLObject> split = new ArrayList<>();
			for (TLObject posting : Fin.list(transaction, "postings")) {
				if (posting.tValueByName("assignedBy") == null) {
					kept.add(posting);
				} else if (PostingSources.first(posting) == null) {
					removed.add(posting);
				} else {
					split.add(posting);
				}
			}
			Date day = (Date) transaction.tValueByName("executedAt");
			String description = Fin.text(transaction, "description");
			transaction.tUpdateByName("postings", kept);
			transaction.tUpdateByName("appliedRule", null);
			for (TLObject posting : removed) {
				posting.tDelete();
			}
			for (TLObject posting : split) {
				// A line of a statement stays in the books: a one-sided transaction of its own again.
				posting.tUpdateByName("assignedBy", null);
				TLObject own = Fin.create("Transaction");
				Date booked = (Date) posting.tValueByName("bookingDate");
				Date valued = (Date) posting.tValueByName("valueDate");
				own.tUpdateByName("executedAt", booked != null ? booked : valued != null ? valued : day);
				String title = title(posting);
				own.tUpdateByName("description", title != null ? title : description);
				own.tUpdateByName("postings", List.of(posting));
				// Its receipt goes with it; what the user attached to the transaction stays there.
				follow(List.of(posting), transaction, own);
				BalanceStatusRule.update(own);
				result.add(own);
			}
			BalanceStatusRule.update(transaction);
			result.add(transaction);
		}
		return result;
	}

	/**
	 * Creates the rule that repeats an assignment: the counterparty of the line as condition (for a
	 * line without counterparty its purpose, or else its booking text), no account of the line, both
	 * directions, the given counter account and kind; active, proposing only, behind all other rules.
	 * A rule with the same conditions and counter account is not created twice.
	 *
	 * @return The rule, new or existing; <code>null</code> if the line states no text a rule could
	 *         ask for.
	 */
	public static TLObject remember(TLObject transaction, TLObject account, TLObject kind) {
		TLObject line = Suggestions.line(transaction);
		if (line == null || account == null) {
			return null;
		}
		String attribute = null;
		String condition = null;
		for (String[] candidate : new String[][] { { "counterpartyContains", "counterparty" },
			{ "purposeContains", "purpose" }, { "bookingTextContains", "bookingText" } }) {
			String value = Fin.text(line, candidate[1]);
			if (value != null && !BookingTexts.normalize(value).isEmpty()) {
				attribute = candidate[0];
				condition = value.replaceAll("\\s+", " ");
				break;
			}
		}
		if (attribute == null) {
			return null;
		}
		int priority = 0;
		for (TLObject rule : Fin.all("BookingRule")) {
			if (rule.tValueByName("counterAccount") == account && rule.tValueByName("sourceAccount") == null
				&& BookingTexts.normalize(Fin.text(rule, attribute)).equals(BookingTexts.normalize(condition))
				&& conditions(rule) == 1) {
				return rule;
			}
			Number other = (Number) rule.tValueByName("priority");
			priority = Math.max(priority, other == null ? 0 : other.intValue());
		}
		TLObject rule = Fin.create("BookingRule");
		String name = condition.length() > 40 ? condition.substring(0, 40).trim() + "…" : condition;
		rule.tUpdateByName("name", name + " → " + account.tValueByName("name"));
		rule.tUpdateByName("active", Boolean.TRUE);
		rule.tUpdateByName("automatic", Boolean.FALSE);
		rule.tUpdateByName("priority", Integer.valueOf(priority + 10));
		rule.tUpdateByName(attribute, condition);
		rule.tUpdateByName("direction", Fin.classifier("RuleDirection", "Any"));
		rule.tUpdateByName("counterAccount", account);
		rule.tUpdateByName("kind", kind);
		return rule;
	}

	/** The number of conditions a rule states. */
	private static int conditions(TLObject rule) {
		int result = 0;
		for (String attribute : new String[] { "counterpartyContains", "purposeContains", "bookingTextContains" }) {
			if (!BookingTexts.normalize(Fin.text(rule, attribute)).isEmpty()) {
				result++;
			}
		}
		Object direction = rule.tValueByName("direction");
		if (direction != null && direction != Fin.classifier("RuleDirection", "Any")) {
			result++;
		}
		if (rule.tValueByName("amountFrom") != null || rule.tValueByName("amountTo") != null) {
			result++;
		}
		return result;
	}

	/** Counterparty and purpose of a posting as one line, <code>null</code> if it states neither. */
	private static String title(TLObject posting) {
		List<String> parts = new ArrayList<>();
		for (String attribute : new String[] { "counterparty", "purpose" }) {
			String text = Fin.text(posting, attribute);
			if (text != null) {
				parts.add(text.replaceAll("\\s+", " "));
			}
		}
		return parts.isEmpty() ? null : String.join(": ", parts);
	}

	/** The transactions by their day, otherwise in the given order. */
	private static List<TLObject> sorted(Collection<? extends TLObject> transactions) {
		List<TLObject> result = new ArrayList<>(transactions);
		result.sort(Comparator.comparing(transaction -> (Date) transaction.tValueByName("executedAt"),
			Comparator.nullsLast(Comparator.naturalOrder())));
		return result;
	}

	private static Set<TLObject> identitySet() {
		return Collections.newSetFromMap(new IdentityHashMap<>());
	}

	private static String describe(TLObject transaction) {
		String description = Fin.text(transaction, "description");
		if (description != null) {
			return description;
		}
		String counterparty = Transactions.counterparty(transaction);
		return counterparty == null ? String.valueOf(Fin.day((Date) transaction.tValueByName("executedAt")))
			: counterparty;
	}

	private static String label(TLObject account) {
		return "\"" + account.tValueByName("name") + "\"";
	}

	/** The text of a resource key of the application in the language of the user, with its arguments. */
	static String text(String key, String fallback, Object... arguments) {
		String result =
			Resources.getInstance().getString(ResKey.fallback(ResKey.legacy(PREFIX + key), ResKey.text(fallback)));
		for (int n = 0; n < arguments.length; n++) {
			result = result.replace("{" + n + "}", String.valueOf(arguments[n]));
		}
		return result;
	}
}
