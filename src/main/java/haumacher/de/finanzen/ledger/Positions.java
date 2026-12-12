/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;

/**
 * The positions of a depot, computed from the postings and the snapshots; nothing of it is stored.
 *
 * <p>
 * A <b>depot</b> is an account carrying an identifier of kind <code>DepotNumber</code>. Its
 * <b>positions</b> are its direct sub-accounts bound to an instrument. The <b>quantity</b> of a
 * position is the sum of the amounts of the postings on its account, its <b>booked value</b> the sum
 * of their values (what was paid and received for it, not a market value).
 * </p>
 *
 * <p>
 * The <b>reference snapshot</b> of a position is the newest of
 * </p>
 * <ul>
 * <li>the snapshots of its depot that list positions (the whole depot at that day; a snapshot of the
 * depot without positions states a value only and says nothing about a position), and</li>
 * <li>the snapshots of the position account itself.</li>
 * </ul>
 * <p>
 * At the same day, the snapshot of the position account wins. The <b>snapshot quantity</b> is the
 * sum of the quantities of the snapshot positions of the instrument in that snapshot. A snapshot of
 * the whole depot that does not list the instrument states the quantity 0; a snapshot of the
 * position account that does not list it states no quantity. The <b>difference</b> is the quantity
 * booked up to and including the day of the snapshot minus the snapshot quantity: 0 means the books
 * explain the snapshot. As in the import, a posting counts at the day its transaction was executed.
 * </p>
 */
public final class Positions {

	/** The number of decimals a quantity of shares is computed and displayed with. */
	public static final int QUANTITY_DECIMALS = 5;

	/** Below this, a quantity is none: half a unit of the last decimal of a quantity. */
	public static final double QUANTITY_TOLERANCE = 0.000005;

	private static final String DEPOT_NUMBER = "DepotNumber";

	private Positions() {
		// No instances.
	}

	/**
	 * All depots: the accounts carrying a depot number, ordered by name.
	 */
	public static List<TLObject> depots() {
		List<TLObject> depots = new ArrayList<>();
		for (TLObject account : Fin.all("Account")) {
			if (Accounts.hasIdentifier(account, DEPOT_NUMBER)) {
				depots.add(account);
			}
		}
		depots.sort(BY_NAME);
		return depots;
	}

	/**
	 * The depot number of an account.
	 *
	 * @return The number, <code>null</code> if the account is no depot.
	 */
	public static String depotNumber(TLObject account) {
		return Accounts.identifier(account, DEPOT_NUMBER, LocalDate.now());
	}

	/**
	 * The positions of a depot: its sub-accounts bound to an instrument, ordered by name.
	 *
	 * @param all
	 *        Whether to include the positions that are not {@link #isHeld(TLObject) held}.
	 */
	public static List<TLObject> positions(TLObject depot, boolean all) {
		List<TLObject> positions = new ArrayList<>();
		for (TLObject account : Fin.referers(depot, "Account", "parent")) {
			if (instrument(account) != null && (all || isHeld(account))) {
				positions.add(account);
			}
		}
		positions.sort(BY_NAME);
		return positions;
	}

	/**
	 * Whether a position holds shares or its reference snapshot lists it. Everything else is a
	 * position of the past nobody asks about: sold completely and not named by the snapshot.
	 */
	public static boolean isHeld(TLObject position) {
		if (Math.abs(quantity(position)) >= QUANTITY_TOLERANCE) {
			return true;
		}
		TLObject snapshot = referenceSnapshot(position);
		return snapshot != null && !rows(snapshot, instrument(position)).isEmpty();
	}

	/**
	 * The sum of the amounts of all postings on the account: shares on a position account.
	 */
	public static double quantity(TLObject account) {
		return round(booked(account, "amount", null), QUANTITY_DECIMALS);
	}

	/**
	 * The sum of the values (EUR) of all postings on the account.
	 */
	public static double bookedValue(TLObject account) {
		return round(booked(account, "value", null), 2);
	}

	/**
	 * The sum of the values booked on an account and on all accounts below it, in EUR.
	 */
	public static double totalValue(TLObject account) {
		return totalValue(account, new HashSet<>());
	}

	private static double totalValue(TLObject account, Set<TLObject> seen) {
		if (!seen.add(account)) {
			return 0;
		}
		double sum = bookedValue(account);
		for (TLObject child : Fin.referers(account, "Account", "parent")) {
			if (child.tValid()) {
				sum += totalValue(child, seen);
			}
		}
		return sum;
	}

	/**
	 * The sum of the booked values of all positions of a depot.
	 */
	public static double depotBookedValue(TLObject depot) {
		double sum = 0;
		for (TLObject position : positions(depot, true)) {
			sum += booked(position, "value", null);
		}
		return round(sum, 2);
	}

	/**
	 * The newest snapshot of the account itself.
	 *
	 * @return The <code>finanzen:Snapshot</code>, <code>null</code> if there is none.
	 */
	public static TLObject newestSnapshot(TLObject account) {
		return newest(account, false);
	}

	/**
	 * The reference snapshot of a position, see {@link Positions}.
	 *
	 * @return The <code>finanzen:Snapshot</code>, <code>null</code> if no snapshot covers the
	 *         position.
	 */
	public static TLObject referenceSnapshot(TLObject position) {
		if (instrument(position) == null) {
			return null;
		}
		TLObject own = newest(position, false);
		TLObject depot = Accounts.parent(position);
		TLObject whole = depot == null ? null : newest(depot, true);
		if (own == null) {
			return whole;
		}
		if (whole == null) {
			return own;
		}
		return day(whole).isAfter(day(own)) ? whole : own;
	}

	/**
	 * The quantity the reference snapshot of a position states for it.
	 *
	 * @return The quantity; <code>null</code> if there is no reference snapshot, or if it is one of
	 *         the position account not listing the instrument.
	 */
	public static Double snapshotQuantity(TLObject position) {
		TLObject snapshot = referenceSnapshot(position);
		if (snapshot == null) {
			return null;
		}
		List<TLObject> rows = rows(snapshot, instrument(position));
		if (rows.isEmpty()) {
			return snapshot.tValueByName("account") == position ? null : Double.valueOf(0);
		}
		return sum(rows, "quantity", QUANTITY_DECIMALS);
	}

	/**
	 * The price per share the reference snapshot of a position states.
	 *
	 * @return The price of the first snapshot position of the instrument, <code>null</code> if
	 *         there is none.
	 */
	public static Double snapshotPrice(TLObject position) {
		TLObject snapshot = referenceSnapshot(position);
		if (snapshot == null) {
			return null;
		}
		for (TLObject row : rows(snapshot, instrument(position))) {
			Number price = (Number) row.tValueByName("price");
			if (price != null) {
				return Double.valueOf(price.doubleValue());
			}
		}
		return null;
	}

	/**
	 * The value the reference snapshot of a position states for it.
	 *
	 * @return The sum of the values of the snapshot positions of the instrument, <code>null</code>
	 *         if none states a value.
	 */
	public static Double snapshotValue(TLObject position) {
		TLObject snapshot = referenceSnapshot(position);
		return snapshot == null ? null : sum(rows(snapshot, instrument(position)), "value", 2);
	}

	/**
	 * The quantity booked on a position up to and including the day of its reference snapshot minus
	 * the quantity of that snapshot.
	 *
	 * @return The difference, <code>null</code> if there is no snapshot quantity.
	 */
	public static Double difference(TLObject position) {
		Double expected = snapshotQuantity(position);
		if (expected == null) {
			return null;
		}
		double booked = booked(position, "amount", day(referenceSnapshot(position)));
		double difference = round(booked - expected.doubleValue(), QUANTITY_DECIMALS);
		// No negative zero.
		return Double.valueOf(difference == 0 ? 0 : difference);
	}

	private static final Comparator<TLObject> BY_NAME =
		Comparator.comparing(account -> String.valueOf(account.tValueByName("name")), String.CASE_INSENSITIVE_ORDER);

	private static TLObject instrument(TLObject account) {
		return (TLObject) account.tValueByName("instrument");
	}

	private static LocalDate day(TLObject snapshot) {
		return Fin.day((Date) snapshot.tValueByName("snapshotDate"));
	}

	private static TLObject newest(TLObject account, boolean withPositionsOnly) {
		TLObject newest = null;
		for (TLObject snapshot : Fin.referers(account, "Snapshot", "account")) {
			if (day(snapshot) == null || (withPositionsOnly && Fin.list(snapshot, "positions").isEmpty())) {
				continue;
			}
			if (newest == null || day(snapshot).isAfter(day(newest))) {
				newest = snapshot;
			}
		}
		return newest;
	}

	private static List<TLObject> rows(TLObject snapshot, TLObject instrument) {
		List<TLObject> rows = new ArrayList<>();
		for (TLObject row : Fin.list(snapshot, "positions")) {
			if (row.tValueByName("instrument") == instrument) {
				rows.add(row);
			}
		}
		return rows;
	}

	private static Double sum(List<TLObject> rows, String attribute, int decimals) {
		double sum = 0;
		boolean found = false;
		for (TLObject row : rows) {
			Number value = (Number) row.tValueByName(attribute);
			if (value != null) {
				sum += value.doubleValue();
				found = true;
			}
		}
		return found ? Double.valueOf(round(sum, decimals)) : null;
	}

	/**
	 * The sum of an attribute of the postings on the account whose transaction was executed up to
	 * and including the given day; of all postings for no day.
	 */
	private static double booked(TLObject account, String attribute, LocalDate day) {
		double sum = 0;
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			TLObject transaction = posting.tValid() ? posting.tContainer() : null;
			if (transaction == null) {
				continue;
			}
			if (day != null) {
				LocalDate executedAt = Fin.day((Date) transaction.tValueByName("executedAt"));
				if (executedAt != null && executedAt.isAfter(day)) {
					continue;
				}
			}
			Number value = (Number) posting.tValueByName(attribute);
			if (value != null) {
				sum += value.doubleValue();
			}
		}
		return sum;
	}

	private static double round(double value, int decimals) {
		double factor = Math.pow(10, decimals);
		return Math.round(value * factor) / factor;
	}
}
