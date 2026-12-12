/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.top_logic.basic.thread.ThreadContext;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;

/**
 * What is displayed of an account beyond its stored attributes: its institution, its main
 * identifier and its label, and the labels of the objects naming an account. Nothing of it is
 * stored.
 *
 * <p>
 * The <b>institution</b> of an account is its own, otherwise the one of the nearest account above
 * it that has one: the position accounts of a depot need no entry of their own.
 * </p>
 *
 * <p>
 * The <b>main identifier</b> of an account is one of its own identifiers that are valid today: an
 * IBAN before an account number before a depot number, the first of a kind in the order of the
 * list. An identifier is valid at a day from its <code>validFrom</code> to its
 * <code>validUntil</code>, both days included; a missing bound is open. An account none of whose
 * identifiers is valid today (a closed account) shows the one with the latest
 * <code>validUntil</code>, the kinds in the same order, so that it can still be told apart. A
 * category key is never a main identifier.
 * </p>
 *
 * <p>
 * The <b>label</b> of an account is its name, followed in parentheses by the name of its
 * institution and its main identifier, where it has them:
 * <code>Girokonto (ING, …1234)</code>. An identifier of more than {@value #VISIBLE_CHARACTERS}
 * characters is cut to its last {@value #VISIBLE_CHARACTERS}. An account without identifier of its
 * own is labelled with the one of the nearest account above it that has one, as with the
 * institution: two positions of the same instrument in two depots are told apart by their depots.
 * </p>
 */
public final class Accounts {

	/** The number of characters of an identifier a label shows. */
	public static final int VISIBLE_CHARACTERS = 4;

	/** The kinds of identifier that can be a main identifier, the preferred one first. */
	private static final List<String> KINDS = List.of("IBAN", "AccountNumber", "DepotNumber");

	private Accounts() {
		// No instances.
	}

	/**
	 * The institution of an account: its own, otherwise the one of the nearest account above it.
	 *
	 * @return The <code>finanzen:Institution</code>, <code>null</code> if neither the account nor an
	 *         account above it has one.
	 */
	public static TLObject institution(TLObject account) {
		Set<TLObject> seen = new HashSet<>();
		for (TLObject current = account; current != null && seen.add(current); current = parent(current)) {
			TLObject institution = (TLObject) current.tValueByName("institution");
			if (institution != null) {
				return institution;
			}
		}
		return null;
	}

	/**
	 * The holders of an account: its own, otherwise those of the nearest account above it that has
	 * some.
	 *
	 * @return The <code>tl.accounts:Person</code>s, empty if neither the account nor an account above
	 *         it has holders.
	 */
	public static List<TLObject> holders(TLObject account) {
		Set<TLObject> seen = new HashSet<>();
		for (TLObject current = account; current != null && seen.add(current); current = parent(current)) {
			Collection<? extends TLObject> holders = Fin.list(current, "holders");
			if (!holders.isEmpty()) {
				return new ArrayList<>(holders);
			}
		}
		return List.of();
	}

	/**
	 * The main identifier of an account at the given day, see {@link Accounts}.
	 *
	 * @return The value of the identifier, <code>null</code> if the account has none.
	 */
	public static String mainIdentifier(TLObject account, LocalDate today) {
		List<TLObject> identifiers = new ArrayList<>(Fin.list(account, "identifiers"));
		for (String kind : KINDS) {
			for (TLObject identifier : identifiers) {
				if (kind.equals(kind(identifier)) && isValid(identifier, today)) {
					return Fin.text(identifier, "value");
				}
			}
		}
		for (String kind : KINDS) {
			TLObject latest = null;
			for (TLObject identifier : identifiers) {
				if (kind.equals(kind(identifier)) && (latest == null || until(identifier).isAfter(until(latest)))) {
					latest = identifier;
				}
			}
			if (latest != null) {
				return Fin.text(latest, "value");
			}
		}
		return null;
	}

	/**
	 * The value of the first identifier of the given kind that is valid at the given day, otherwise
	 * of the first identifier of that kind.
	 *
	 * @return The value, <code>null</code> if the account has no identifier of the kind.
	 */
	public static String identifier(TLObject account, String kind, LocalDate today) {
		String first = null;
		for (TLObject identifier : Fin.list(account, "identifiers")) {
			if (!kind.equals(kind(identifier))) {
				continue;
			}
			if (isValid(identifier, today)) {
				return Fin.text(identifier, "value");
			}
			if (first == null) {
				first = Fin.text(identifier, "value");
			}
		}
		return first;
	}

	/**
	 * Whether the account carries an identifier of the given kind, valid or not.
	 */
	public static boolean hasIdentifier(TLObject account, String kind) {
		for (TLObject identifier : Fin.list(account, "identifiers")) {
			if (kind.equals(kind(identifier))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The label of an account at the given day, see {@link Accounts}.
	 */
	public static String label(TLObject account, LocalDate today) {
		String name = name(account);
		List<String> details = new ArrayList<>();
		TLObject institution = institution(account);
		if (institution != null && Fin.text(institution, "name") != null) {
			details.add(Fin.text(institution, "name"));
		}
		String identifier = null;
		Set<TLObject> seen = new HashSet<>();
		for (TLObject current = account; identifier == null && current != null
			&& seen.add(current); current = parent(current)) {
			identifier = mainIdentifier(current, today);
		}
		if (identifier != null) {
			details.add(mask(identifier));
		}
		return details.isEmpty() ? name : name + " (" + String.join(", ", details) + ")";
	}

	/**
	 * An identifier as a label shows it: its last {@value #VISIBLE_CHARACTERS} characters after an
	 * ellipsis, blanks not counted; a shorter one as it is.
	 */
	public static String mask(String identifier) {
		String compact = identifier.replaceAll("\\s+", "");
		if (compact.length() <= VISIBLE_CHARACTERS) {
			return compact;
		}
		return "…" + compact.substring(compact.length() - VISIBLE_CHARACTERS);
	}

	/**
	 * The label of a transaction: its day of execution and its description.
	 */
	public static String transactionLabel(TLObject transaction, Locale locale) {
		String day = day((Date) transaction.tValueByName("executedAt"), locale);
		String description = Fin.text(transaction, "description");
		return description == null ? day : day.isEmpty() ? description : day + " " + description;
	}

	/**
	 * The label of a snapshot: the name of its account and its day.
	 */
	public static String snapshotLabel(TLObject snapshot, Locale locale) {
		TLObject account = (TLObject) snapshot.tValueByName("account");
		String day = day((Date) snapshot.tValueByName("snapshotDate"), locale);
		return account == null ? day : day.isEmpty() ? name(account) : name(account) + ", " + day;
	}

	/**
	 * The label of a posting: the name of its account and its amount - shares with the decimals
	 * they have on an account holding an instrument, two decimals otherwise.
	 */
	public static String postingLabel(TLObject posting, Locale locale) {
		TLObject account = (TLObject) posting.tValueByName("account");
		Number amount = (Number) posting.tValueByName("amount");
		String text = "";
		if (amount != null) {
			boolean shares = account != null && account.tValueByName("instrument") != null;
			NumberFormat format = NumberFormat.getNumberInstance(locale);
			format.setMinimumFractionDigits(shares ? 0 : 2);
			format.setMaximumFractionDigits(shares ? Positions.QUANTITY_DECIMALS : 2);
			text = format.format(amount.doubleValue());
		}
		return account == null ? text : text.isEmpty() ? name(account) : name(account) + ": " + text;
	}

	/** The locale of the user the current thread works for. */
	static Locale locale() {
		Locale locale = ThreadContext.getLocale();
		return locale == null ? Locale.getDefault() : locale;
	}

	public static TLObject parent(TLObject account) {
		return (TLObject) account.tValueByName("parent");
	}

	private static String name(TLObject account) {
		String name = Fin.text(account, "name");
		return name == null ? "" : name;
	}

	private static String day(Date date, Locale locale) {
		LocalDate day = Fin.day(date);
		return day == null ? "" : DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(day);
	}

	private static String kind(TLObject identifier) {
		TLClassifier kind = (TLClassifier) identifier.tValueByName("kind");
		return kind == null ? null : kind.getName();
	}

	private static boolean isValid(TLObject identifier, LocalDate today) {
		LocalDate from = Fin.day((Date) identifier.tValueByName("validFrom"));
		LocalDate until = Fin.day((Date) identifier.tValueByName("validUntil"));
		return (from == null || !from.isAfter(today)) && (until == null || !until.isBefore(today));
	}

	private static LocalDate until(TLObject identifier) {
		LocalDate until = Fin.day((Date) identifier.tValueByName("validUntil"));
		return until == null ? LocalDate.MAX : until;
	}
}
