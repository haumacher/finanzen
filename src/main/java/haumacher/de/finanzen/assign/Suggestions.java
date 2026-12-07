/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.assign;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.BookingTexts;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.RowKeyIndex;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.ledger.Transactions;

/**
 * The proposal of a counter account for an open line. Reads the books only.
 *
 * <p>
 * An <b>open line</b> is a transaction with postings whose values do not sum up to 0. What it says
 * is read from its <b>line posting</b>: the first of its postings a document states, or else its
 * first posting. Its amount is the open amount of the transaction (the sum of the values); for a
 * one-sided statement line that is the amount of the line with its sign. Nothing depends on the
 * format the line was read from.
 * </p>
 *
 * <p>
 * The proposal comes from, in this order:
 * </p>
 * <ol>
 * <li><b>A rule</b>: the active <code>finanzen:BookingRule</code>s in the order of their priority
 * (smallest number first, then by name); the first one that matches ({@link RuleMatching}) and whose
 * counter account can be used for the line decides.</li>
 * <li><b>History</b> ("as before"): the earlier lines of the same account and direction that were
 * balanced by exactly one counter posting. Looked at are, in this order and stopping at the first
 * group that has cases:
 * <ol>
 * <li>lines with the same counterparty <em>and</em> the same purpose (normal forms equal): one case
 * is enough;</li>
 * <li>lines with the same counterparty, if the line states one: at least {@link #MIN_CASES}
 * cases;</li>
 * <li>for a line without counterparty, lines whose purpose agrees
 * ({@link BookingTexts#agree(String, String)}: equal or one contains the other): at least
 * {@link #MIN_CASES} cases;</li>
 * <li>for a line with neither, lines with the same booking text: at least {@link #MIN_CASES}
 * cases.</li>
 * </ol>
 * Within the group the counter account used most often is proposed. If two accounts were used
 * equally often, or the cases are too few, there is no proposal: an ambiguous history proposes
 * nothing.</li>
 * </ol>
 * <p>
 * A counter account <b>can be used</b> for a line, if it is not bound to an instrument (the number
 * of shares cannot be derived) and is not the account of the line itself.
 * </p>
 *
 * <p>
 * An instance reads the rules and the history of an account once and must not outlive the
 * transaction or request it was created in; {@link #shared()} is the instance of the current state
 * of the books for the computed columns of the views.
 * </p>
 */
public final class Suggestions {

	/** The number of earlier cases from which on a history without exact text match proposes. */
	public static final int MIN_CASES = 2;

	/**
	 * A proposal.
	 *
	 * @param account
	 *        The proposed counter account.
	 * @param rule
	 *        The rule proposing it, <code>null</code> for a proposal from the history.
	 * @param cases
	 *        The number of earlier lines the proposal rests on; 0 for a rule.
	 */
	public record Suggestion(TLObject account, TLObject rule, int cases) {
		// Pure data.
	}

	/** An earlier line of an account with the counter account it was balanced with. */
	private record Case(String party, String purpose, String rawPurpose, String text, int sign, TLObject account) {
		// Pure data.
	}

	private static Suggestions _shared;

	private static long _sharedRevision = -1;

	/**
	 * The earlier lines of an account by direction and counterparty ({@link #key(int, String)}): a
	 * proposal looks only at the cases of its counterparty, not at the whole history of the
	 * account for every open line.
	 */
	private record History(Map<String, List<Case>> byParty) {

		List<Case> cases(int sign, String party) {
			return byParty.getOrDefault(key(sign, party), List.of());
		}
	}

	private static String key(int sign, String party) {
		return (sign > 0 ? "+" : "-") + party;
	}

	/** The conditions of a rule, read once. */
	private record Rule(TLObject rule, TLObject source, String counterparty, String purpose, String bookingText,
			String direction, Double amountFrom, Double amountTo) {

		static Rule read(TLObject rule) {
			TLClassifier direction = (TLClassifier) rule.tValueByName("direction");
			return new Rule(rule, (TLObject) rule.tValueByName("sourceAccount"),
				Fin.text(rule, "counterpartyContains"), Fin.text(rule, "purposeContains"),
				Fin.text(rule, "bookingTextContains"), direction == null ? null : direction.getName(),
				(Double) rule.tValueByName("amountFrom"), (Double) rule.tValueByName("amountTo"));
		}

		boolean matches(TLObject line, double amount) {
			RuleMatching.Conditions conditions = new RuleMatching.Conditions(source != null,
				source != null && source == line.tValueByName("account"), counterparty, purpose, bookingText,
				direction, amountFrom, amountTo);
			return RuleMatching.matches(conditions, new RuleMatching.Line(Fin.text(line, "counterparty"),
				Fin.text(line, "purpose"), Fin.text(line, "bookingText"), amount));
		}
	}

	private List<TLObject> _rules;

	private List<Rule> _conditions;

	private final Map<TLObject, History> _history = new HashMap<>();

	/** Whether an account can be a counter account at all: valid and not bound to an instrument. */
	private final Map<TLObject, Boolean> _usable = new HashMap<>();

	/**
	 * The instance for reading the committed books: kept until the next commit, so that the cells
	 * of a table with many open lines read the history of an account once.
	 */
	public static synchronized Suggestions shared() {
		long revision = PersistencyLayer.getKnowledgeBase().getHistoryManager().getSessionRevision();
		if (_shared == null || _sharedRevision != revision) {
			_shared = new Suggestions();
			_sharedRevision = revision;
		}
		return _shared;
	}

	/**
	 * Whether the transaction is an open line, see {@link Suggestions}.
	 */
	public static boolean open(TLObject transaction) {
		return transaction != null && transaction.tValid() && !Fin.list(transaction, "postings").isEmpty()
			&& !BalanceStatusRule.balanced(transaction) && Transactions.openAmount(transaction) != null;
	}

	/**
	 * All open lines. Read from the transactions whose stored status is not balanced
	 * ({@link Transactions#unbalanced()}), not from all transactions; within a transaction with
	 * changes, where the stored status may be behind, from all of them.
	 */
	public static List<TLObject> openLines() {
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : RowKeyIndex.hasUncommittedChanges() ? Fin.all("Transaction")
			: Transactions.unbalanced()) {
			if (open(transaction)) {
				result.add(transaction);
			}
		}
		return result;
	}

	/**
	 * The line posting of a transaction, see {@link Suggestions}.
	 *
	 * @return The posting, <code>null</code> for a transaction without postings.
	 */
	public static TLObject line(TLObject transaction) {
		TLObject first = null;
		for (TLObject posting : Fin.list(transaction, "postings")) {
			if (first == null) {
				first = posting;
			}
			if (PostingSources.first(posting) != null) {
				return posting;
			}
		}
		return first;
	}

	/**
	 * Whether a counter posting on the account can balance the transaction, see {@link Suggestions}.
	 */
	public static boolean usable(TLObject account, TLObject transaction) {
		if (account == null || !account.tValid() || account.tValueByName("instrument") != null) {
			return false;
		}
		TLObject line = line(transaction);
		return line == null || line.tValueByName("account") != account;
	}

	/**
	 * The proposal for an open line.
	 *
	 * @return The proposal, <code>null</code> if there is none or the transaction is no open line.
	 */
	public Suggestion of(TLObject transaction) {
		if (!open(transaction)) {
			return null;
		}
		TLObject rule = rule(transaction);
		if (rule != null) {
			return new Suggestion((TLObject) rule.tValueByName("counterAccount"), rule, 0);
		}
		return history(transaction);
	}

	/**
	 * The active rules in the order they are asked.
	 */
	public List<TLObject> rules() {
		if (_rules == null) {
			List<TLObject> rules = new ArrayList<>();
			for (TLObject rule : Fin.all("BookingRule")) {
				if (Boolean.TRUE.equals(rule.tValueByName("active"))) {
					rules.add(rule);
				}
			}
			rules.sort(Comparator.<TLObject, Integer> comparing(Suggestions::priority)
				.thenComparing(rule -> String.valueOf(rule.tValueByName("name"))));
			_rules = rules;
		}
		return _rules;
	}

	/** The priority of a rule; a rule without one comes last. */
	static Integer priority(TLObject rule) {
		Number priority = (Number) rule.tValueByName("priority");
		return Integer.valueOf(priority == null ? Integer.MAX_VALUE : priority.intValue());
	}

	/**
	 * The rule deciding an open line: the first active rule that matches and whose counter account
	 * can be used.
	 *
	 * @return The rule, <code>null</code> if no rule decides.
	 */
	public TLObject rule(TLObject transaction) {
		TLObject line = line(transaction);
		Double amount = Transactions.openAmount(transaction);
		if (line == null || amount == null) {
			return null;
		}
		if (_conditions == null) {
			List<Rule> conditions = new ArrayList<>();
			for (TLObject rule : rules()) {
				conditions.add(Rule.read(rule));
			}
			_conditions = conditions;
		}
		for (Rule rule : _conditions) {
			if (rule.rule().tValid() && rule.matches(line, amount.doubleValue())
				&& usable((TLObject) rule.rule().tValueByName("counterAccount"), transaction)) {
				return rule.rule();
			}
		}
		return null;
	}

	/**
	 * Whether the conditions of a rule hold for the line of the transaction, whether the rule is
	 * active or not.
	 */
	public static boolean matches(TLObject rule, TLObject transaction) {
		TLObject line = line(transaction);
		Double amount = Transactions.openAmount(transaction);
		if (line == null || amount == null) {
			return false;
		}
		TLObject source = (TLObject) rule.tValueByName("sourceAccount");
		TLClassifier direction = (TLClassifier) rule.tValueByName("direction");
		RuleMatching.Conditions conditions = new RuleMatching.Conditions(source != null,
			source != null && source == line.tValueByName("account"), Fin.text(rule, "counterpartyContains"),
			Fin.text(rule, "purposeContains"), Fin.text(rule, "bookingTextContains"),
			direction == null ? null : direction.getName(), (Double) rule.tValueByName("amountFrom"),
			(Double) rule.tValueByName("amountTo"));
		return RuleMatching.matches(conditions, new RuleMatching.Line(Fin.text(line, "counterparty"),
			Fin.text(line, "purpose"), Fin.text(line, "bookingText"), amount.doubleValue()));
	}

	/**
	 * The open lines the conditions of a rule hold for, whether the rule is active or not and
	 * whichever rule would decide them.
	 */
	public static List<TLObject> openMatches(TLObject rule) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : openLines()) {
			if (matches(rule, transaction)) {
				result.add(transaction);
			}
		}
		return result;
	}

	/**
	 * The proposal from the earlier lines of the account, see {@link Suggestions}.
	 *
	 * @return The proposal, <code>null</code> if the history has none.
	 */
	public Suggestion history(TLObject transaction) {
		TLObject line = line(transaction);
		Double amount = Transactions.openAmount(transaction);
		TLObject account = line == null ? null : (TLObject) line.tValueByName("account");
		if (account == null || amount == null) {
			return null;
		}
		String party = BookingTexts.normalize(Fin.text(line, "counterparty"));
		String purpose = BookingTexts.normalize(Fin.text(line, "purpose"));
		String rawPurpose = Fin.text(line, "purpose");
		String text = BookingTexts.normalize(Fin.text(line, "bookingText"));
		int sign = amount.doubleValue() > 0 ? 1 : -1;

		// The cases of the direction of the line whose counter account can be used for it.
		History history = earlier(account);
		if (!party.isEmpty()) {
			List<Case> sameParty = usable(history.cases(sign, party), account);
			List<Case> exact = sameParty.stream().filter(c -> c.purpose().equals(purpose)).toList();
			if (!exact.isEmpty()) {
				return decide(exact, 1);
			}
			return decide(sameParty, MIN_CASES);
		}
		List<Case> noParty = usable(history.cases(sign, ""), account);
		if (!purpose.isEmpty()) {
			List<Case> exact = noParty.stream().filter(c -> c.purpose().equals(purpose)).toList();
			if (!exact.isEmpty()) {
				return decide(exact, 1);
			}
			return decide(noParty.stream().filter(c -> BookingTexts.agree(rawPurpose, c.rawPurpose())).toList(),
				MIN_CASES);
		}
		if (!text.isEmpty()) {
			return decide(noParty.stream().filter(c -> c.purpose().isEmpty() && c.text().equals(text)).toList(),
				MIN_CASES);
		}
		return null;
	}

	/**
	 * Those of the cases whose counter account can balance a line on the given account, see
	 * {@link #usable(TLObject, TLObject)}.
	 */
	private List<Case> usable(List<Case> cases, TLObject lineAccount) {
		List<Case> result = new ArrayList<>();
		for (Case earlier : cases) {
			TLObject counter = earlier.account();
			if (counter != lineAccount && _usable
				.computeIfAbsent(counter, x -> Boolean.valueOf(x.tValid() && x.tValueByName("instrument") == null))
				.booleanValue()) {
				result.add(earlier);
			}
		}
		return result;
	}

	/** The account most of the cases used, if it is the only such one and has enough cases. */
	private static Suggestion decide(Collection<Case> cases, int minimum) {
		Map<TLObject, Integer> counts = new LinkedHashMap<>();
		for (Case earlier : cases) {
			counts.merge(earlier.account(), Integer.valueOf(1), Integer::sum);
		}
		TLObject best = null;
		int bestCount = 0;
		boolean tie = false;
		for (Map.Entry<TLObject, Integer> entry : counts.entrySet()) {
			int count = entry.getValue().intValue();
			if (count > bestCount) {
				best = entry.getKey();
				bestCount = count;
				tie = false;
			} else if (count == bestCount) {
				tie = true;
			}
		}
		if (best == null || tie || bestCount < minimum) {
			return null;
		}
		return new Suggestion(best, null, bestCount);
	}

	/**
	 * The earlier lines of an account: its postings stated by a document whose transaction is
	 * balanced and has exactly one further posting, on another account.
	 */
	private History earlier(TLObject account) {
		History history = _history.get(account);
		if (history == null) {
			Map<String, List<Case>> cases = new HashMap<>();
			for (TLObject posting : Fin.referers(account, "Posting", "account")) {
				TLObject transaction = posting.tValid() ? posting.tContainer() : null;
				if (transaction == null) {
					continue;
				}
				// The cheapest condition first: most lines of a long history are looked at no further.
				Collection<? extends TLObject> postings = Fin.list(transaction, "postings");
				if (postings.size() != 2 || PostingSources.first(posting) == null
					|| !BalanceStatusRule.balanced(transaction)) {
					continue;
				}
				TLObject counter = null;
				for (TLObject other : postings) {
					if (other != posting) {
						counter = other;
					}
				}
				TLObject counterAccount = counter == null ? null : (TLObject) counter.tValueByName("account");
				Object value = posting.tValueByName("value");
				if (counterAccount == null || counterAccount == account || !(value instanceof Number number)
					|| number.doubleValue() == 0) {
					continue;
				}
				String rawPurpose = Fin.text(posting, "purpose");
				Case earlier = new Case(BookingTexts.normalize(Fin.text(posting, "counterparty")),
					BookingTexts.normalize(rawPurpose), rawPurpose,
					BookingTexts.normalize(Fin.text(posting, "bookingText")), number.doubleValue() > 0 ? 1 : -1,
					counterAccount);
				cases.computeIfAbsent(key(earlier.sign(), earlier.party()), x -> new ArrayList<>()).add(earlier);
			}
			history = new History(cases);
			_history.put(account, history);
		}
		return history;
	}
}
