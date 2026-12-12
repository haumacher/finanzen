/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;

/**
 * The gains of the positions of a depot, computed from the postings; nothing of it is stored and no
 * gain is ever booked. The books state the facts (shares and money per posting); whatever depends on
 * the whole history is computed here, so that a buy that is imported later changes every number
 * consistently.
 *
 * <h2>Lots</h2>
 * <p>
 * The postings on a position account (an account bound to an instrument) are taken day by day
 * ({@link PostingOrder#day(TLObject)}); within a day those that add shares come before those that
 * take shares (nobody sells what he gets later that day), each group in the order of
 * {@link PostingOrder}. They feed the {@link Lots} of the position, first in, first out:
 * </p>
 * <ul>
 * <li>A posting with a positive amount opens a lot: a buy, an opening balance (its value is the cost
 * basis), a transfer in (at the value posted). The cost of the lot is the value of the posting plus
 * the costs of its transaction.</li>
 * <li>A posting with a negative amount consumes the oldest lots. Its proceeds are what the posting
 * took from the account (minus its value) minus the costs of its transaction; the realized gain is
 * the proceeds minus the cost of what was consumed.</li>
 * <li>In a transaction of the kind <code>Transfer</code>, a negative amount is a transfer out: the
 * lots leave at their cost, without a gain (only the costs of the transfer are a loss). The value
 * posted is not looked at.</li>
 * <li>In such a transaction, an incoming posting of another security without a value takes over the
 * lots given away, with their days and their cost: an exchange or a merger of funds
 * ({@link #inherited(TLObject)}). A value entered for it wins.</li>
 * <li>In a transaction of the kind <code>Split</code>, the amount changes the quantity of the open
 * lots by one factor; their cost stays. A value posted with it changes the cost.</li>
 * <li>A posting without amount but with a value changes the cost of the open lots (a repayment of
 * capital).</li>
 * <li>A disposal of more than is held is computed with a cost of zero for what no lot covers, and
 * reported as the <b>uncovered quantity</b> of the position: the books lack an acquisition.</li>
 * </ul>
 *
 * <h2>Costs, taxes, income</h2>
 * <p>
 * What a posting on another account is for the position is decided by its account
 * ({@link #role(TLObject)}): the category key of the account or of the nearest account above it
 * (<code>fee</code>, <code>expense</code>: costs; <code>tax</code>: taxes; <code>interest</code>,
 * <code>dividend</code>, <code>distribution</code>, <code>income</code>: income), and without such a
 * key the type of the account (<code>Expense</code>: costs, <code>Income</code>: income). Postings on
 * other accounts (money) are nothing of that.
 * </p>
 * <ul>
 * <li><b>In the transaction of a trade</b> (one with a posting on a position account), the costs,
 * taxes and income belong to the security posting. If the transaction has several of them, each gets
 * its share by the size of its value; a posting naming an instrument (<code>Posting.instrument</code>)
 * is shared among the security postings of that instrument only.</li>
 * <li><b>Costs</b> of a trade are part of the cost of the lot (buy) or reduce the proceeds (sale):
 * they are contained in the realized and the unrealized gain. <b>Taxes</b> never are; they are
 * summed up separately. <b>Accrued interest</b> of a bond (category <code>interest</code>) is income
 * of the position: negative when paid with a buy, positive when received with a sale - not a part
 * of cost or proceeds.</li>
 * <li><b>Outside of a trade</b> (a dividend, a distribution, a fee for holding the security), a
 * posting belongs to a position if it names the instrument, or one that belongs to it
 * (<code>Instrument.belongsTo</code>, a rights line): to the position of that instrument in
 * the depot its document belongs to (<code>Document.account</code>); without that, to the only
 * position of the instrument there is. With several positions and no document saying which, it
 * belongs to none of them and counts for the instrument only.</li>
 * </ul>
 *
 * <h2>Unrealized gain</h2>
 * <p>
 * The market value of a position is its quantity times the value of one unit in its reference
 * snapshot ({@link Positions#referenceSnapshot(TLObject)}): the value the snapshot states for the
 * position divided by its quantity (that is EUR also for a security quoted in percent or in another
 * currency), or else the price it states. The unrealized gain is the market value minus the cost
 * basis. Without snapshot value and price, or without shares, there is none.
 * </p>
 *
 * <h2>Period and result</h2>
 * <p>
 * Realized gains, income, costs and taxes are summed for a year or for all time; a posting counts at
 * the day of {@link PostingOrder#day(TLObject)}. Cost basis, market value and unrealized gain are
 * the state of today. The <b>result</b> is the realized gain plus the income minus the costs that
 * are not part of a trade, before taxes; for all time, plus the unrealized gain (a year has no
 * unrealized gain of its own: the books know no price at its start).
 * </p>
 */
public final class Gains {

	/** What a posting on an account is for the position it belongs to. */
	public enum Role {
		/** A fee or another expense. */
		COST,
		/** A tax. */
		TAX,
		/** A dividend, a distribution, interest. */
		INCOME,
		/** Nothing of that: money or securities. */
		NONE
	}

	/** Category keys of accounts whose postings are costs. */
	public static final Set<String> COST_CATEGORIES = Set.of("fee", "expense");

	/** Category keys of accounts whose postings are taxes. */
	public static final Set<String> TAX_CATEGORIES = Set.of("tax");

	/** Category keys of accounts whose postings are income. */
	public static final Set<String> INCOME_CATEGORIES = Set.of("interest", "dividend", "distribution", "income");

	private static final String CATEGORY = "Category";

	private static final String DEPOT_NUMBER = "DepotNumber";

	/** Below this, an amount of money is none. */
	private static final double CENT_TOLERANCE = 0.005;

	private Gains() {
		// Static functions only.
	}

	/**
	 * An amount at a day.
	 *
	 * @param day
	 *        The day the amount counts at.
	 * @param amount
	 *        The amount in EUR.
	 */
	public record Entry(LocalDate day, double amount) {
		// Pure data.
	}

	/**
	 * Everything computed for one position, for all time.
	 */
	public static final class Position {

		private final TLObject _account;

		private final Lots _lots = new Lots();

		private final List<Entry> _income = new ArrayList<>();

		private final List<Entry> _tradeCosts = new ArrayList<>();

		private final List<Entry> _otherCosts = new ArrayList<>();

		private final List<Entry> _taxes = new ArrayList<>();

		private final Map<Object, Double> _statedGains = new IdentityHashMap<>();

		private boolean _splitWithoutHolding;

		Position(TLObject account) {
			_account = account;
		}

		/** The position account, <code>null</code> for what belongs to no position. */
		public TLObject account() {
			return _account;
		}

		/** The lots of the position and its disposals. */
		public Lots lots() {
			return _lots;
		}

		/**
		 * The gain the bank states for a sale.
		 *
		 * @param posting
		 *        The posting of the sale.
		 * @return The stated gain, <code>null</code> if the bank states none.
		 */
		public Double statedGain(Object posting) {
			return _statedGains.get(posting);
		}

		/** Whether a split was booked while the position held nothing. */
		public boolean splitWithoutHolding() {
			return _splitWithoutHolding;
		}

		/** The years in which something happened on the position. */
		public Set<Integer> years() {
			Set<Integer> years = new TreeSet<>();
			for (Lots.Lot lot : _lots.lots()) {
				add(years, lot.day());
			}
			for (Lots.Disposal disposal : _lots.disposals()) {
				add(years, disposal.day());
			}
			for (List<Entry> entries : List.of(_income, _tradeCosts, _otherCosts, _taxes)) {
				for (Entry entry : entries) {
					add(years, entry.day());
				}
			}
			return years;
		}

		private static void add(Set<Integer> years, LocalDate day) {
			if (day != null) {
				years.add(Integer.valueOf(day.getYear()));
			}
		}

		/**
		 * The numbers of the position.
		 *
		 * @param year
		 *        The year to sum realized gains, income, costs and taxes for, <code>null</code> for
		 *        all time.
		 */
		public Summary summary(Integer year) {
			double realized = 0;
			double statedDifference = 0;
			boolean stated = false;
			for (Lots.Disposal disposal : _lots.disposals()) {
				if (!in(year, disposal.day())) {
					continue;
				}
				realized += disposal.gain();
				Double statedGain = _statedGains.get(disposal.key());
				if (statedGain != null) {
					stated = true;
					statedDifference += disposal.gain() - statedGain.doubleValue();
				}
			}
			double income = sum(_income, year);
			double tradeCosts = sum(_tradeCosts, year);
			double otherCosts = sum(_otherCosts, year);
			double taxes = sum(_taxes, year);
			double costBasis = _lots.costBasis();

			Double marketValue = _account == null ? null : marketValue(_account);
			Double unrealized = marketValue == null ? null : Double.valueOf(marketValue.doubleValue() - costBasis);
			double result = realized + income - otherCosts
				+ (year == null && unrealized != null ? unrealized.doubleValue() : 0);
			return new Summary(costBasis, marketValue, unrealized, realized, income, tradeCosts + otherCosts, taxes,
				result, stated ? Double.valueOf(statedDifference) : null, _lots.uncovered());
		}

		private static double sum(List<Entry> entries, Integer year) {
			double sum = 0;
			for (Entry entry : entries) {
				if (in(year, entry.day())) {
					sum += entry.amount();
				}
			}
			return sum;
		}
	}

	/**
	 * The numbers of a position, or the sums of several positions.
	 *
	 * @param costBasis
	 *        The cost of the open lots.
	 * @param marketValue
	 *        The value of the shares held at the price of the reference snapshot, <code>null</code>
	 *        without shares or price.
	 * @param unrealized
	 *        Market value minus cost basis, <code>null</code> without market value. In a sum: of the
	 *        positions that have one.
	 * @param realized
	 *        The gains of the disposals in the period.
	 * @param income
	 *        Dividends, distributions and interest in the period.
	 * @param costs
	 *        All costs in the period: those of trades (contained in cost basis and realized gain) and
	 *        the others.
	 * @param taxes
	 *        The taxes in the period.
	 * @param result
	 *        Realized gain plus income minus the costs outside of trades, for all time plus the
	 *        unrealized gain; before taxes.
	 * @param statedDifference
	 *        The realized gain minus the gain the bank states, summed over the sales in the period for
	 *        which it states one; <code>null</code> if it states none.
	 * @param uncovered
	 *        The quantity disposed of without a lot, over all time.
	 */
	public record Summary(double costBasis, Double marketValue, Double unrealized, double realized, double income,
			double costs, double taxes, double result, Double statedDifference, double uncovered) {

		/** The result after taxes. */
		public double resultAfterTaxes() {
			return result - taxes;
		}

		/** The sum of this and the other summary. */
		public Summary plus(Summary other) {
			return new Summary(costBasis + other.costBasis, add(marketValue, other.marketValue),
				add(unrealized, other.unrealized), realized + other.realized, income + other.income, costs + other.costs,
				taxes + other.taxes, result + other.result, add(statedDifference, other.statedDifference),
				uncovered + other.uncovered);
		}

		private static Double add(Double left, Double right) {
			if (left == null) {
				return right;
			}
			return right == null ? left : Double.valueOf(left.doubleValue() + right.doubleValue());
		}
	}

	/** The summary of nothing. */
	public static final Summary NOTHING = new Summary(0, null, null, 0, 0, 0, 0, 0, null, 0);

	private static boolean in(Integer year, LocalDate day) {
		return year == null || (day != null && day.getYear() == year.intValue());
	}

	/**
	 * What a posting on the given account is for a position, see {@link Gains}.
	 */
	public static Role role(TLObject account) {
		if (account == null || account.tValueByName("instrument") != null) {
			return Role.NONE;
		}
		Set<TLObject> seen = new LinkedHashSet<>();
		for (TLObject current = account; current != null && seen.add(current); current =
			(TLObject) current.tValueByName("parent")) {
			for (TLObject identifier : Fin.list(current, "identifiers")) {
				TLClassifier kind = (TLClassifier) identifier.tValueByName("kind");
				String value = Fin.text(identifier, "value");
				if (kind == null || value == null || !CATEGORY.equals(kind.getName())) {
					continue;
				}
				if (COST_CATEGORIES.contains(value)) {
					return Role.COST;
				} else if (TAX_CATEGORIES.contains(value)) {
					return Role.TAX;
				} else if (INCOME_CATEGORIES.contains(value)) {
					return Role.INCOME;
				}
			}
		}
		TLClassifier type = (TLClassifier) account.tValueByName("accountType");
		String name = type == null ? "" : type.getName();
		return "Expense".equals(name) ? Role.COST : "Income".equals(name) ? Role.INCOME : Role.NONE;
	}

	/**
	 * Whether the account is the position of a security: bound to an instrument.
	 */
	public static boolean isPosition(TLObject account) {
		return account != null && account.tValueByName("instrument") != null;
	}

	/**
	 * The postings on a position account in the order the lots are computed in, see {@link Gains}.
	 */
	public static List<TLObject> ordered(TLObject position) {
		List<TLObject> postings = new ArrayList<>();
		for (TLObject posting : Fin.referers(position, "Posting", "account")) {
			if (posting.tValid() && posting.tContainer() != null) {
				postings.add(posting);
			}
		}
		List<TLObject> result = PostingOrder.sorted(postings);
		// Stable: within a day and a direction, the order of the ledger stays.
		result.sort(Comparator.comparing(PostingOrder::day, Comparator.nullsLast(Comparator.naturalOrder()))
			.thenComparing(posting -> Integer.valueOf(number(posting, "amount") < 0 ? 1 : 0)));
		return result;
	}

	/**
	 * Computes the lots, disposals, income, costs and taxes of a position.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 */
	public static Position of(TLObject position) {
		Position result = trades(position, null, null, identitySet());
		TLObject instrument = (TLObject) position.tValueByName("instrument");
		if (instrument == null) {
			return result;
		}
		for (TLObject posting : named(instrument)) {
			if (position(posting) == position) {
				addNamed(result, posting);
			}
		}
		return result;
	}

	/**
	 * The lots of a position as they were at the end of a day.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 */
	public static Lots lotsAt(TLObject position, LocalDate day) {
		return trades(position, day, null, identitySet()).lots();
	}

	/**
	 * What the shares of a posting take over from the shares given away for them: in a transaction of
	 * the kind <code>Transfer</code>, an incoming posting without a value whose counterpart is an
	 * outgoing posting of another security (an exchange, a merger of funds). A value the user entered
	 * wins.
	 *
	 * @return What was given away, empty if the posting is none of that or the books know no lot of
	 *         the other security.
	 */
	public static List<Lots.Slice> inherited(TLObject posting) {
		return inherited(posting, identitySet());
	}

	private static List<Lots.Slice> inherited(TLObject posting, Set<TLObject> visited) {
		TLObject transaction = posting.tContainer();
		if (transaction == null || !"Transfer".equals(kind(transaction)) || number(posting, "amount") <= 0
			|| Math.abs(number(posting, "value")) >= CENT_TOLERANCE) {
			return List.of();
		}
		List<TLObject> given = new ArrayList<>();
		for (TLObject other : securityPostings(transaction, null)) {
			if (other == posting) {
				continue;
			}
			if (number(other, "amount") > 0) {
				// Two securities came in: nobody says which part of the cost is whose.
				return List.of();
			}
			given.add(other);
		}
		List<Lots.Slice> result = new ArrayList<>();
		for (TLObject other : given) {
			if (visited.add(other)) {
				TLObject account = (TLObject) other.tValueByName("account");
				result.addAll(trades(account, null, other, visited).lots().slices(other));
			}
		}
		return result;
	}

	private static Set<TLObject> identitySet() {
		return Collections.newSetFromMap(new IdentityHashMap<>());
	}

	/**
	 * Computes what the postings on the position account say.
	 *
	 * @param until
	 *        The last day to look at, <code>null</code> for all.
	 * @param last
	 *        The last posting to look at, <code>null</code> for all.
	 * @param visited
	 *        The outgoing postings whose lots are being computed, against a circle.
	 */
	private static Position trades(TLObject position, LocalDate until, TLObject last, Set<TLObject> visited) {
		Position result = new Position(position);
		if (position.tValueByName("instrument") == null) {
			return result;
		}
		for (TLObject posting : ordered(position)) {
			TLObject transaction = posting.tContainer();
			LocalDate day = PostingOrder.day(posting);
			if (until != null && day != null && day.isAfter(until)) {
				break;
			}
			double amount = number(posting, "amount");
			double value = number(posting, "value");
			double costs = share(transaction, posting, Role.COST);
			double taxes = share(transaction, posting, Role.TAX);
			double income = -share(transaction, posting, Role.INCOME);
			String kind = kind(transaction);

			boolean trade = true;
			if (Math.abs(amount) < Positions.QUANTITY_TOLERANCE) {
				if (Math.abs(value) >= CENT_TOLERANCE) {
					result._lots.adjust(posting, day, value + costs);
				} else {
					trade = false;
				}
			} else if ("Split".equals(kind)) {
				if (!result._lots.split(posting, day, amount)) {
					result._splitWithoutHolding = true;
				}
				if (Math.abs(value + costs) >= CENT_TOLERANCE) {
					result._lots.adjust(posting, day, value + costs);
				}
			} else if (amount > 0) {
				List<Lots.Slice> inherited = inherited(posting, visited);
				if (inherited.isEmpty()) {
					result._lots.open(posting, day, amount, value + costs);
				} else {
					result._lots.inherit(posting, amount, inherited, costs);
				}
			} else if ("Transfer".equals(kind)) {
				result._lots.transferOut(posting, day, -amount, costs);
			} else {
				result._lots.sell(posting, day, -amount, -value - costs);
				Number stated = (Number) posting.tValueByName("statedGain");
				if (stated != null) {
					result._statedGains.put(posting, Double.valueOf(stated.doubleValue()));
				}
			}
			add(trade ? result._tradeCosts : result._otherCosts, day, costs);
			add(result._taxes, day, taxes);
			add(result._income, day, income);
			if (posting == last) {
				break;
			}
		}
		return result;
	}

	/**
	 * The security something is counted for: the one the given one belongs to
	 * (<code>Instrument.belongsTo</code>, e.g. the share of a rights line), or else itself.
	 */
	public static TLObject main(TLObject instrument) {
		Set<TLObject> seen = identitySet();
		TLObject current = instrument;
		while (current != null && seen.add(current) && current.tValueByName("belongsTo") != null) {
			current = (TLObject) current.tValueByName("belongsTo");
		}
		return current;
	}

	/** The instrument and those that belong to it. */
	private static List<TLObject> family(TLObject instrument) {
		List<TLObject> result = new ArrayList<>(List.of(instrument));
		for (int n = 0; n < result.size(); n++) {
			for (TLObject other : Fin.referers(result.get(n), "Instrument", "belongsTo")) {
				if (other.tValid() && !result.contains(other)) {
					result.add(other);
				}
			}
		}
		return result;
	}

	/**
	 * What names the instrument without belonging to one of its positions: income, costs and taxes
	 * of postings outside of a trade for which the books do not say which position they are for.
	 *
	 * @param instrument
	 *        A <code>finanzen:Instrument</code>.
	 */
	public static Position unattributed(TLObject instrument) {
		Position result = new Position(null);
		for (TLObject posting : named(instrument)) {
			if (position(posting) == null) {
				addNamed(result, posting);
			}
		}
		return result;
	}

	private static void addNamed(Position result, TLObject posting) {
		LocalDate day = PostingOrder.day(posting);
		double value = number(posting, "value");
		switch (role((TLObject) posting.tValueByName("account"))) {
			case COST -> add(result._otherCosts, day, value);
			case TAX -> add(result._taxes, day, value);
			case INCOME -> add(result._income, day, -value);
			default -> {
				// Money: the other side of the income.
			}
		}
	}

	private static void add(List<Entry> entries, LocalDate day, double amount) {
		if (amount != 0) {
			entries.add(new Entry(day, amount));
		}
	}

	/**
	 * The postings naming the instrument (<code>Posting.instrument</code>) outside of a trade of it:
	 * in a transaction without a posting on a position of that instrument.
	 */
	private static List<TLObject> named(TLObject instrument) {
		List<TLObject> result = new ArrayList<>();
		if (main(instrument) != instrument) {
			// Counted for the security it belongs to.
			return result;
		}
		for (TLObject named : family(instrument)) {
			for (TLObject posting : Fin.referers(named, "Posting", "instrument")) {
				TLObject transaction = posting.tValid() ? posting.tContainer() : null;
				if (transaction == null || isPosition((TLObject) posting.tValueByName("account"))) {
					continue;
				}
				if (securityPostings(transaction, named).isEmpty()) {
					result.add(posting);
				}
			}
		}
		return result;
	}

	/**
	 * The position a posting naming an instrument outside of a trade belongs to, see {@link Gains}.
	 *
	 * @return The position account, <code>null</code> if the books do not say which one it is.
	 */
	public static TLObject position(TLObject posting) {
		TLObject instrument = main((TLObject) posting.tValueByName("instrument"));
		if (instrument == null) {
			return null;
		}
		List<TLObject> positions = new ArrayList<>();
		for (TLObject account : Fin.referers(instrument, "Account", "instrument")) {
			if (account.tValid()) {
				positions.add(account);
			}
		}
		// The depot of the document that states the posting, or another posting of its transaction.
		List<TLObject> stated = new ArrayList<>();
		stated.add(posting);
		stated.addAll(Fin.list(posting.tContainer(), "postings"));
		for (TLObject other : stated) {
			TLObject document = PostingSources.firstDocument(other);
			TLObject account = document == null ? null : (TLObject) document.tValueByName("account");
			if (account == null) {
				continue;
			}
			TLObject depot = isPosition(account) ? Accounts.parent(account) : account;
			for (TLObject candidate : positions) {
				if (candidate == account || Accounts.parent(candidate) == depot) {
					return candidate;
				}
			}
			if (depot != null && Accounts.hasIdentifier(depot, DEPOT_NUMBER)) {
				// The document belongs to a depot without a position of the instrument.
				return null;
			}
		}
		return positions.size() == 1 ? positions.get(0) : null;
	}

	/**
	 * The part of the postings of the given role in a transaction that belongs to one of its security
	 * postings: the sum of their values, each shared among the security postings it belongs to by
	 * the size of their values.
	 */
	private static double share(TLObject transaction, TLObject security, Role role) {
		double sum = 0;
		List<TLObject> all = null;
		for (TLObject posting : Fin.list(transaction, "postings")) {
			if (posting == security || role((TLObject) posting.tValueByName("account")) != role) {
				continue;
			}
			TLObject named = (TLObject) posting.tValueByName("instrument");
			List<TLObject> among;
			if (named == null) {
				if (all == null) {
					all = securityPostings(transaction, null);
				}
				among = all;
			} else {
				among = securityPostings(transaction, named);
			}
			if (!among.contains(security)) {
				continue;
			}
			double total = 0;
			for (TLObject other : among) {
				total += Math.abs(number(other, "value"));
			}
			double part = total < CENT_TOLERANCE ? 1.0 / among.size() : Math.abs(number(security, "value")) / total;
			sum += number(posting, "value") * part;
		}
		return sum;
	}

	/** The postings of a transaction on position accounts; of the given instrument, if one is given. */
	private static List<TLObject> securityPostings(TLObject transaction, TLObject instrument) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject posting : Fin.list(transaction, "postings")) {
			TLObject account = (TLObject) posting.tValueByName("account");
			TLObject bound = account == null ? null : (TLObject) account.tValueByName("instrument");
			if (bound != null && (instrument == null || bound == instrument)) {
				result.add(posting);
			}
		}
		return result;
	}

	/**
	 * The value of the shares a position holds at the price of its reference snapshot.
	 *
	 * @return The value in EUR, <code>null</code> without shares, or without a snapshot stating a
	 *         value or a price for the position.
	 */
	public static Double marketValue(TLObject position) {
		double quantity = Positions.quantity(position);
		if (Math.abs(quantity) < Positions.QUANTITY_TOLERANCE) {
			return null;
		}
		Double unit = unitValue(position);
		return unit == null ? null : Double.valueOf(quantity * unit.doubleValue());
	}

	/**
	 * The value of one unit of a position in EUR by its reference snapshot: its value divided by its
	 * quantity, or else its price.
	 *
	 * @return The value, <code>null</code> if the snapshot states neither.
	 */
	public static Double unitValue(TLObject position) {
		Double value = Positions.snapshotValue(position);
		Double quantity = Positions.snapshotQuantity(position);
		if (value != null && quantity != null && Math.abs(quantity.doubleValue()) >= Positions.QUANTITY_TOLERANCE) {
			return Double.valueOf(value.doubleValue() / quantity.doubleValue());
		}
		return Positions.snapshotPrice(position);
	}

	/**
	 * The day of the price the unrealized gain of a position is computed with.
	 *
	 * @return The day of the reference snapshot, <code>null</code> if there is no market value.
	 */
	public static LocalDate priceDay(TLObject position) {
		if (!isPosition(position) || marketValue(position) == null) {
			return null;
		}
		TLObject snapshot = Positions.referenceSnapshot(position);
		return snapshot == null ? null : Fin.day((Date) snapshot.tValueByName("snapshotDate"));
	}

	/**
	 * The positions a scope stands for: a position account itself, the positions of a depot (also
	 * those holding nothing), the position accounts of an instrument.
	 *
	 * @param scope
	 *        A <code>finanzen:Account</code> or a <code>finanzen:Instrument</code>.
	 */
	public static List<TLObject> positions(TLObject scope) {
		if (scope == null) {
			return List.of();
		}
		if ("Instrument".equals(scope.tType().getName())) {
			List<TLObject> result = new ArrayList<>();
			for (TLObject account : Fin.referers(scope, "Account", "instrument")) {
				if (account.tValid()) {
					result.add(account);
				}
			}
			return result;
		}
		return isPosition(scope) ? List.of(scope) : Positions.positions(scope, true);
	}

	/**
	 * Everything computed for a scope: one entry per position, and for an instrument what belongs
	 * to none of its positions.
	 *
	 * @param scope
	 *        A <code>finanzen:Account</code> (position or depot) or a <code>finanzen:Instrument</code>.
	 */
	public static List<Position> all(TLObject scope) {
		List<Position> result = new ArrayList<>();
		for (TLObject position : positions(scope)) {
			result.add(of(position));
		}
		if (scope != null && "Instrument".equals(scope.tType().getName())) {
			result.add(unattributed(scope));
		}
		return result;
	}

	/**
	 * The numbers of a position, a depot (the sum of its positions, also those holding nothing) or an
	 * instrument (the sum of its positions in all depots and of what belongs to none of them).
	 *
	 * @param scope
	 *        A <code>finanzen:Account</code> or a <code>finanzen:Instrument</code>.
	 * @param year
	 *        The year to sum for, <code>null</code> for all time.
	 */
	public static Summary summary(TLObject scope, Integer year) {
		Summary sum = NOTHING;
		for (Position position : all(scope)) {
			sum = sum.plus(position.summary(year));
		}
		return sum;
	}

	/**
	 * The years in which something happened in the scope, the newest first.
	 */
	public static List<Integer> years(TLObject scope) {
		TreeSet<Integer> years = new TreeSet<>();
		for (Position position : all(scope)) {
			years.addAll(position.years());
		}
		return new ArrayList<>(years.descendingSet());
	}

	private static String kind(TLObject transaction) {
		TLClassifier kind = (TLClassifier) transaction.tValueByName("kind");
		return kind == null ? null : kind.getName();
	}

	private static double number(TLObject object, String attribute) {
		Number value = (Number) object.tValueByName(attribute);
		return value == null ? 0 : value.doubleValue();
	}

	/** An amount of money rounded to cents, without a negative zero. */
	public static double cents(double amount) {
		double rounded = Math.round(amount * 100) / 100.0;
		return rounded == 0 ? 0 : rounded;
	}
}
