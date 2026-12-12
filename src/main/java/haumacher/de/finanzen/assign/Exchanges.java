/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.assign;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Accounts;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.PostingOrder;
import haumacher.de.finanzen.ledger.PostingSources;

/**
 * The two sides of an exchange of securities (a merger of funds): the bank sends one notice for the
 * shares leaving and one for the shares coming in, each a one-sided transaction of the kind
 * <code>Transfer</code> without a value. In one transaction, the incoming shares take over the cost
 * of the ones given away ({@link Gains#inherited(TLObject)}).
 *
 * <p>
 * Two sides belong together, if they are in the same depot within {@link #WINDOW_DAYS} days, the
 * reason of one of them names the other security (its WKN or ISIN), and the quantities fit the ratio,
 * if one is stated. Only a single fitting partner is merged. "Undo assignment" separates them.
 * </p>
 */
public final class Exchanges {

	/** The two sides may be booked some days apart. */
	public static final int WINDOW_DAYS = 10;

	private static final Pattern RATIO =
		Pattern.compile("(?i)verh(?:\\.|ältnis|aeltnis)?\\s*:?\\s*(\\d+(?:,\\d+)?)\\s*:\\s*(\\d+(?:,\\d+)?)");

	private static final Pattern WKN = Pattern.compile("\\bWKN\\s*:?\\s*([A-Z0-9]{6})\\b");

	private static final double QUANTITY = 0.000005;

	private Exchanges() {
		// Static functions only.
	}

	/** Whether the posting is one side of an exchange that may lack the other one. */
	private static boolean isSide(TLObject posting) {
		TLObject transaction = posting.tValid() ? posting.tContainer() : null;
		return transaction != null && Gains.isPosition((TLObject) posting.tValueByName("account"))
			&& Fin.classifier("TransactionKind", "Transfer") == transaction.tValueByName("kind")
			&& Fin.list(transaction, "postings").size() == 1 && Math.abs(number(posting, "amount")) >= QUANTITY
			&& Math.abs(number(posting, "value")) < BalanceStatusRule.TOLERANCE;
	}

	/**
	 * The other side of the exchange the posting is one side of.
	 *
	 * @return The posting, <code>null</code> if there is none or several fit.
	 */
	public static TLObject partner(TLObject posting) {
		if (!isSide(posting)) {
			return null;
		}
		TLObject account = (TLObject) posting.tValueByName("account");
		TLObject depot = Accounts.parent(account);
		if (depot == null) {
			return null;
		}
		TLObject found = null;
		for (TLObject position : Fin.referers(depot, "Account", "parent")) {
			if (!position.tValid() || position == account || !Gains.isPosition(position)) {
				continue;
			}
			for (TLObject other : Fin.referers(position, "Posting", "account")) {
				if (isSide(other) && number(other, "amount") * number(posting, "amount") < 0 && fits(posting, other)) {
					if (found != null) {
						return null;
					}
					found = other;
				}
			}
		}
		return found;
	}

	private static boolean fits(TLObject posting, TLObject other) {
		if (Assignments.distance(Assignments.days(posting.tContainer()), Assignments.days(other.tContainer())) > WINDOW_DAYS) {
			return false;
		}
		TLObject out = number(posting, "amount") < 0 ? posting : other;
		TLObject in = out == posting ? other : posting;
		if (!names(out, in) && !names(in, out)) {
			return false;
		}
		Double factor = factor(Fin.text(out, "purpose"));
		if (factor == null) {
			return true;
		}
		double expected = -number(out, "amount") * factor.doubleValue();
		return Math.abs(expected - number(in, "amount")) <= tolerance(expected);
	}

	/** Fractions are rounded, and the printed ratio is, too. */
	private static double tolerance(double quantity) {
		return Math.max(0.01, quantity * 0.001);
	}

	/** Whether the reason of a posting names the security of the other one. */
	private static boolean names(TLObject posting, TLObject other) {
		String purpose = Fin.text(posting, "purpose");
		TLObject instrument = (TLObject) ((TLObject) other.tValueByName("account")).tValueByName("instrument");
		return purpose != null
			&& (contains(purpose, Fin.text(instrument, "wkn")) || contains(purpose, Fin.text(instrument, "isin")));
	}

	private static boolean contains(String purpose, String identifier) {
		return identifier != null && !identifier.isBlank() && Pattern
			.compile("(?<![A-Z0-9])" + Pattern.quote(identifier.toUpperCase(Locale.ROOT)) + "(?![A-Z0-9])")
			.matcher(purpose.toUpperCase(Locale.ROOT)).find();
	}

	/** How many new shares there are for one old one, <code>null</code> if the reason does not say. */
	static Double factor(String purpose) {
		Matcher matcher = RATIO.matcher(purpose == null ? "" : purpose);
		if (!matcher.find()) {
			return null;
		}
		double old = Double.parseDouble(matcher.group(1).replace(',', '.'));
		double given = Double.parseDouble(matcher.group(2).replace(',', '.'));
		return old == 0 || given == 0 ? null : Double.valueOf(given / old);
	}

	/**
	 * Puts the two sides of an exchange into one transaction, the one of the shares leaving. Must be
	 * called in a transaction.
	 *
	 * @param posting
	 *        One side.
	 * @param partner
	 *        The other side, see {@link #partner(TLObject)}.
	 */
	public static void merge(TLObject posting, TLObject partner) {
		TLObject out = number(posting, "amount") < 0 ? posting : partner;
		TLObject in = out == posting ? partner : posting;
		Assignments.merge(out.tContainer(), in.tContainer(), Assignments.AUTOMATIC);
		BalanceStatusRule.update(out.tContainer());
	}

	/** The side that is missing in the books. */
	private record Missing(TLObject posting, TLObject instrument, double quantity, String refusal) {
		// Pure data.
	}

	private static Missing missing(TLObject transaction) {
		List<TLObject> postings = transaction == null ? List.of() : new ArrayList<>(Fin.list(transaction, "postings"));
		if (postings.size() != 1 || !isSide(postings.get(0)) || number(postings.get(0), "amount") > 0) {
			return refused("exchange.none", "This is no transaction of shares leaving in an exchange.");
		}
		TLObject posting = postings.get(0);
		String purpose = Fin.text(posting, "purpose");
		Double factor = factor(purpose);
		Matcher wkn = WKN.matcher(purpose == null ? "" : purpose);
		if (factor == null || !wkn.find()) {
			return refused("exchange.noRatio", "The document does not state the ratio and the WKN of the new security.");
		}
		TLObject instrument = null;
		for (TLObject candidate : Fin.all("Instrument")) {
			if (wkn.group(1).equals(Fin.text(candidate, "wkn"))) {
				instrument = candidate;
			}
		}
		if (instrument == null) {
			return refused("exchange.unknown",
				"The security with the WKN {0} is not known yet. Create it, or import a document that lists it.", wkn.group(1));
		}
		double quantity = -number(posting, "amount") * factor.doubleValue();
		return new Missing(posting, instrument, stated(posting, instrument, quantity), null);
	}

	/**
	 * Whether the transaction has only the shares leaving in an exchange: the reason names a ratio and
	 * the new security.
	 */
	public static boolean isExchange(TLObject transaction) {
		List<TLObject> postings = transaction == null ? List.of() : new ArrayList<>(Fin.list(transaction, "postings"));
		if (postings.size() != 1 || !isSide(postings.get(0)) || number(postings.get(0), "amount") > 0) {
			return false;
		}
		String purpose = Fin.text(postings.get(0), "purpose");
		return purpose != null && factor(purpose) != null && WKN.matcher(purpose).find();
	}

	private static Missing refused(String key, String fallback, Object... arguments) {
		return new Missing(null, null, 0, Assignments.text(key, fallback, arguments));
	}

	/** The exact quantity of the next snapshot that states nearly the computed one, else the computed one. */
	private static double stated(TLObject posting, TLObject instrument, double quantity) {
		TLObject depot = Accounts.parent((TLObject) posting.tValueByName("account"));
		LocalDate day = PostingOrder.day(posting);
		List<TLObject> snapshots = new ArrayList<>(Fin.referers(depot, "Snapshot", "account"));
		snapshots.sort(Comparator.comparing(snapshot -> (Date) snapshot.tValueByName("snapshotDate")));
		for (TLObject snapshot : snapshots) {
			if (day == null || Fin.day((Date) snapshot.tValueByName("snapshotDate")).isBefore(day)) {
				continue;
			}
			for (TLObject position : Fin.list(snapshot, "positions")) {
				if (position.tValueByName("instrument") == instrument
					&& Math.abs(number(position, "quantity") - quantity) <= tolerance(quantity)) {
					return number(position, "quantity");
				}
			}
		}
		return Math.round(quantity * 10000) / 10000.0;
	}

	/**
	 * Why the incoming side of an exchange cannot be added to the transaction, <code>null</code> if it
	 * can.
	 *
	 * @param transaction
	 *        The transaction of the shares leaving.
	 */
	public static String refusal(TLObject transaction) {
		return missing(transaction).refusal();
	}

	/**
	 * Adds the incoming side of an exchange whose notice is not there: the security the reason names,
	 * the quantity by the stated ratio. The posting is marked as assigned and has no source, so the
	 * notice is recognized if it is imported later, and the undo removes it. Must be called in a
	 * transaction.
	 *
	 * @param transaction
	 *        The transaction of the shares leaving.
	 * @return The new posting.
	 */
	public static TLObject complete(TLObject transaction) {
		Missing missing = missing(transaction);
		if (missing.refusal() != null) {
			throw new IllegalArgumentException(missing.refusal());
		}
		TLObject depot = Accounts.parent((TLObject) missing.posting().tValueByName("account"));
		TLObject account = null;
		for (TLObject position : Fin.referers(depot, "Account", "parent")) {
			if (position.tValid() && position.tValueByName("instrument") == missing.instrument()) {
				account = position;
			}
		}
		if (account == null) {
			account = Fin.create("Account");
			account.tUpdateByName("name", missing.instrument().tValueByName("name"));
			account.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
			account.tUpdateByName("parent", depot);
			account.tUpdateByName("instrument", missing.instrument());
		}
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(missing.quantity()));
		posting.tUpdateByName("value", Double.valueOf(0));
		posting.tUpdateByName("assignedBy", Fin.classifier("Assignment", Assignments.MANUAL));
		List<TLObject> postings = new ArrayList<>(Fin.list(transaction, "postings"));
		postings.add(posting);
		transaction.tUpdateByName("postings", postings);
		BalanceStatusRule.update(transaction);
		return posting;
	}

	/**
	 * The incoming side {@link #complete(TLObject)} added that a notice with the given quantity
	 * states now.
	 *
	 * @return The posting, <code>null</code> if there is none or several fit.
	 */
	public static TLObject expected(TLObject account, double quantity, Set<LocalDate> days) {
		TLObject found = null;
		if (!Gains.isPosition(account) || quantity <= 0) {
			return null;
		}
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			TLObject transaction = posting.tValid() ? posting.tContainer() : null;
			TLClassifier kind = transaction == null ? null : (TLClassifier) transaction.tValueByName("kind");
			if (kind == null || !"Transfer".equals(kind.getName()) || posting.tValueByName("assignedBy") == null
				|| PostingSources.first(posting) != null
				|| Math.abs(number(posting, "amount") - quantity) > tolerance(quantity)
				|| Assignments.distance(days, Assignments.days(transaction)) > WINDOW_DAYS) {
				continue;
			}
			if (found != null) {
				return null;
			}
			found = posting;
		}
		return found;
	}

	private static double number(TLObject object, String attribute) {
		return object.tValueByName(attribute) instanceof Number number ? number.doubleValue() : 0;
	}
}
