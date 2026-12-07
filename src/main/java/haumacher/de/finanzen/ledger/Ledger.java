/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.top_logic.knowledge.service.KnowledgeBase;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.importer.RowKeyIndex;

/**
 * The ledger of an account for a period: the postings of the period in the order of
 * {@link PostingOrder}, the balance carried forward into the period, a running balance per line and
 * the closing balance. Nothing of it is stored: every number is computed from the postings.
 *
 * <h2>Period</h2>
 * <p>
 * A period is named by a key: {@link #LAST_12_MONTHS} (from the first day of the month twelve
 * months ago, open end), a year (<code>"2026"</code>: the days of that year) or {@link #ALL}. A
 * posting belongs to the day of {@link PostingOrder#day(TLObject)}.
 * </p>
 * <ul>
 * <li>The <b>carry-forward</b> is the sum of all postings before the first day of the period (0 for
 * a period without beginning).</li>
 * <li>The <b>running balance</b> of a line is the carry-forward plus the lines of the period up to
 * and including it.</li>
 * <li>The <b>closing balance</b> is the running balance of the last line: the balance of the
 * account at the end of the period. For a period with open end it is the balance of the account,
 * the sum over all its postings ({@link Sheet#totalAmount()}).</li>
 * </ul>
 * <p>
 * The sums are added as decimal numbers, so that the closing balance is exactly the carry-forward
 * plus the lines whatever the period is. Each balance exists twice: over the amounts (in the
 * commodity of the account: EUR or shares) and over the values (EUR).
 * </p>
 *
 * <h2>Cache</h2>
 * <p>
 * Reading the day, amount and value of 50,000 postings takes 0.2 to 0.3 seconds once the
 * postings are loaded, their order within a day (source document, line) much longer. Therefore the
 * postings of an account are read once into {@link Lines} (day, amount, value, ordered by day
 * only) and kept in memory <b>as a cache</b>: per knowledge base, for the committed state of one
 * revision. Every commit drops all of it (the revision of the session changes), and a thread with
 * uncommitted changes never uses it but reads the postings as its transaction sees them. Only the
 * lines of the displayed period are put into the full order of the ledger.
 * </p>
 */
public final class Ledger {

	/** The key of the period without bounds. */
	public static final String ALL = "all";

	/** The key of the period from the first day of the month twelve months ago. */
	public static final String LAST_12_MONTHS = "last12";

	private static KnowledgeBase _cachedKb;

	private static long _cachedRevision = -1;

	private static final Map<TLObject, Lines> CACHE = new HashMap<>();

	private Ledger() {
		// Static functions only.
	}

	/**
	 * A period of days.
	 *
	 * @param key
	 *        The key the period was chosen by.
	 * @param from
	 *        The first day, <code>null</code> for no beginning.
	 * @param until
	 *        The day after the last day, <code>null</code> for an open end.
	 */
	public record Period(String key, LocalDate from, LocalDate until) {

		/** Whether a posting of the given day is after the period; one without day is after every day. */
		public boolean endsBefore(LocalDate day) {
			return until != null && (day == null || !day.isBefore(until));
		}
	}

	/**
	 * The period with the given key at the given day.
	 *
	 * @param key
	 *        {@link #LAST_12_MONTHS}, a year, or anything else (also <code>null</code>) for
	 *        {@link #ALL}.
	 */
	public static Period period(String key, LocalDate today) {
		if (LAST_12_MONTHS.equals(key)) {
			return new Period(key, today.withDayOfMonth(1).minusMonths(12), null);
		}
		if (key != null && key.matches("\\d{4}")) {
			int year = Integer.parseInt(key);
			return new Period(key, LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1));
		}
		return new Period(ALL, null, null);
	}

	/**
	 * The postings of an account with what the sums need, ordered by day; postings without day
	 * last. Within a day the order is the one the knowledge base delivered the postings in.
	 */
	public static final class Lines {

		final TLObject[] _postings;

		final LocalDate[] _days;

		final BigDecimal[] _amounts;

		final BigDecimal[] _values;

		Lines(TLObject[] postings, LocalDate[] days, BigDecimal[] amounts, BigDecimal[] values) {
			_postings = postings;
			_days = days;
			_amounts = amounts;
			_values = values;
		}

		/** The number of postings. */
		public int size() {
			return _postings.length;
		}

		/** The index of the first posting that is not before the given day. */
		int firstFrom(LocalDate day) {
			int low = 0;
			int high = _days.length;
			while (low < high) {
				int middle = (low + high) >>> 1;
				if (_days[middle] != null && _days[middle].isBefore(day)) {
					low = middle + 1;
				} else {
					high = middle;
				}
			}
			return low;
		}
	}

	/**
	 * The postings of the account, see {@link Lines}: from the cache if the current thread sees
	 * the committed state, see {@link Ledger}.
	 */
	public static Lines lines(TLObject account) {
		if (RowKeyIndex.hasUncommittedChanges()) {
			return read(account);
		}
		KnowledgeBase kb = PersistencyLayer.getKnowledgeBase();
		long revision = kb.getHistoryManager().getSessionRevision();
		synchronized (CACHE) {
			if (_cachedKb != kb || _cachedRevision != revision) {
				CACHE.clear();
				_cachedKb = kb;
				_cachedRevision = revision;
			}
			Lines lines = CACHE.get(account);
			if (lines == null) {
				lines = read(account);
				CACHE.put(account, lines);
			}
			return lines;
		}
	}

	/** Reads the postings of the account as the current thread sees them. */
	static Lines read(TLObject account) {
		List<TLObject> postings = new ArrayList<>();
		List<LocalDate> days = new ArrayList<>();
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			if (!posting.tValid()) {
				continue;
			}
			postings.add(posting);
			days.add(PostingOrder.day(posting));
		}
		Integer[] order = new Integer[postings.size()];
		for (int n = 0; n < order.length; n++) {
			order[n] = Integer.valueOf(n);
		}
		// Stable: postings of one day keep the order they were delivered in.
		Arrays.sort(order,
			Comparator.comparing((Integer n) -> days.get(n.intValue()), Comparator.nullsLast(Comparator.naturalOrder())));
		int size = order.length;
		Lines lines = new Lines(new TLObject[size], new LocalDate[size], new BigDecimal[size], new BigDecimal[size]);
		for (int n = 0; n < size; n++) {
			TLObject posting = postings.get(order[n].intValue());
			lines._postings[n] = posting;
			lines._days[n] = days.get(order[n].intValue());
			lines._amounts[n] = decimal(posting.tValueByName("amount"));
			lines._values[n] = decimal(posting.tValueByName("value"));
		}
		return lines;
	}

	private static BigDecimal decimal(Object value) {
		return value instanceof Number number ? BigDecimal.valueOf(number.doubleValue()) : BigDecimal.ZERO;
	}

	/**
	 * The keys of the periods offered for an account: {@link #LAST_12_MONTHS}, the years with
	 * postings from the newest to the oldest, and {@link #ALL}.
	 */
	public static List<String> periods(TLObject account) {
		List<String> result = new ArrayList<>();
		result.add(LAST_12_MONTHS);
		if (account != null) {
			TreeSet<Integer> years = new TreeSet<>(Comparator.reverseOrder());
			for (LocalDate day : lines(account)._days) {
				if (day != null) {
					years.add(Integer.valueOf(day.getYear()));
				}
			}
			for (Integer year : years) {
				result.add(year.toString());
			}
		}
		result.add(ALL);
		return result;
	}

	/**
	 * The period an account is shown with at first: {@link #LAST_12_MONTHS} if it has a posting in
	 * it, otherwise the newest year with postings (an account that is no longer used), and
	 * {@link #ALL} for an account without postings.
	 */
	public static String defaultPeriod(TLObject account, LocalDate today) {
		if (account == null) {
			return LAST_12_MONTHS;
		}
		Lines lines = lines(account);
		Period recent = period(LAST_12_MONTHS, today);
		LocalDate newest = null;
		for (int n = lines.firstFrom(recent.from()); n < lines.size(); n++) {
			if (lines._days[n] != null) {
				return LAST_12_MONTHS;
			}
		}
		for (int n = lines.size() - 1; n >= 0 && newest == null; n--) {
			newest = lines._days[n];
		}
		return newest == null ? ALL : String.valueOf(newest.getYear());
	}

	/**
	 * The ledger of an account for a period, see {@link Ledger}.
	 */
	public static final class Sheet {

		private final Period _period;

		private final BigDecimal _carryAmount;

		private final BigDecimal _carryValue;

		private final List<TLObject> _rows;

		private final Map<TLObject, BigDecimal[]> _running = new IdentityHashMap<>();

		private final BigDecimal _closingAmount;

		private final BigDecimal _closingValue;

		private final BigDecimal _totalAmount;

		private final BigDecimal _totalValue;

		Sheet(Lines lines, Period period) {
			_period = period;
			BigDecimal amount = BigDecimal.ZERO;
			BigDecimal value = BigDecimal.ZERO;
			int first = period.from() == null ? 0 : lines.firstFrom(period.from());
			for (int n = 0; n < first; n++) {
				amount = amount.add(lines._amounts[n]);
				value = value.add(lines._values[n]);
			}
			_carryAmount = amount;
			_carryValue = value;

			int end = first;
			while (end < lines.size() && !period.endsBefore(lines._days[end])) {
				end++;
			}
			Map<TLObject, Integer> index = new IdentityHashMap<>();
			List<TLObject> inPeriod = new ArrayList<>(end - first);
			for (int n = first; n < end; n++) {
				inPeriod.add(lines._postings[n]);
				index.put(lines._postings[n], Integer.valueOf(n));
			}
			_rows = PostingOrder.sorted(inPeriod);
			for (TLObject posting : _rows) {
				int n = index.get(posting).intValue();
				amount = amount.add(lines._amounts[n]);
				value = value.add(lines._values[n]);
				_running.put(posting, new BigDecimal[] { amount, value });
			}
			_closingAmount = amount;
			_closingValue = value;
			for (int n = end; n < lines.size(); n++) {
				amount = amount.add(lines._amounts[n]);
				value = value.add(lines._values[n]);
			}
			_totalAmount = amount;
			_totalValue = value;
		}

		/** The period. */
		public Period period() {
			return _period;
		}

		/** The postings of the period in the order of {@link PostingOrder}. */
		public List<TLObject> rows() {
			return _rows;
		}

		/** The sum of the amounts of the postings before the period. */
		public BigDecimal carryAmount() {
			return _carryAmount;
		}

		/** The sum of the values of the postings before the period. */
		public BigDecimal carryValue() {
			return _carryValue;
		}

		/**
		 * The carry-forward plus the amounts of the lines up to and including the given one.
		 *
		 * @return The balance, <code>null</code> for a posting that is no line of the period.
		 */
		public BigDecimal runningAmount(TLObject posting) {
			BigDecimal[] running = _running.get(posting);
			return running == null ? null : running[0];
		}

		/** Like {@link #runningAmount(TLObject)} over the values. */
		public BigDecimal runningValue(TLObject posting) {
			BigDecimal[] running = _running.get(posting);
			return running == null ? null : running[1];
		}

		/** The carry-forward plus the amounts of all lines of the period. */
		public BigDecimal closingAmount() {
			return _closingAmount;
		}

		/** The carry-forward plus the values of all lines of the period. */
		public BigDecimal closingValue() {
			return _closingValue;
		}

		/** The sum of the amounts of all postings of the account. */
		public BigDecimal totalAmount() {
			return _totalAmount;
		}

		/** The sum of the values of all postings of the account. */
		public BigDecimal totalValue() {
			return _totalValue;
		}
	}

	/**
	 * The ledger of the account for the period with the given key at the given day.
	 */
	public static Sheet sheet(TLObject account, String period, LocalDate today) {
		return new Sheet(lines(account), period(period, today));
	}

	/**
	 * The first day of a period as the value of a date attribute.
	 *
	 * @return The day, <code>null</code> for a period without beginning.
	 */
	public static Date firstDay(Period period) {
		return Fin.date(period.from());
	}
}
