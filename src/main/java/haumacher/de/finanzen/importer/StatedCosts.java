/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.top_logic.basic.util.ResKey;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;
import com.top_logic.util.Resources;

import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Lots;
import haumacher.de.finanzen.ledger.PostingSources;

/**
 * What a position cost according to the bank (<code>SnapshotPosition.costValue</code>, e.g. of a depot
 * valuation) compared with the cost basis of the books on that day, and taking it over.
 *
 * <p>
 * The user chooses the positions: a cost in the books may be better than the one of the bank. Taking
 * it over books the difference against the equity account of the opening balances, so a second call
 * finds none:
 * </p>
 * <ul>
 * <li>If the position has exactly one lot without cost (shares that came in with a notice stating
 * none), that lot gets the cost: as value of its posting, exactly where the user would enter it. The
 * document of the notice is imported again and is complete then.</li>
 * <li>Otherwise the cost of all shares held that day is adjusted by a transaction of the kind
 * <code>Adjustment</code> without quantity on the day of the snapshot.</li>
 * </ul>
 * <p>
 * A position whose quantity differs is refused: its cost would be compared with another number of
 * shares.
 * </p>
 */
public final class StatedCosts {

	private static final double CENT_TOLERANCE = 0.005;

	private StatedCosts() {
		// Static functions only.
	}

	/** The account of the position a snapshot position is about, <code>null</code> if there is none. */
	private static TLObject account(TLObject position) {
		TLObject account = (TLObject) position.tContainer().tValueByName("account");
		TLObject instrument = (TLObject) position.tValueByName("instrument");
		if (account.tValueByName("instrument") == instrument) {
			return account;
		}
		for (TLObject child : Fin.referers(account, "Account", "parent")) {
			if (child.tValid() && child.tValueByName("instrument") == instrument) {
				return child;
			}
		}
		return null;
	}

	private static LocalDate day(TLObject position) {
		return Fin.day((Date) position.tContainer().tValueByName("snapshotDate"));
	}

	private static Lots lots(TLObject position) {
		TLObject account = account(position);
		return account == null ? new Lots() : Gains.lotsAt(account, day(position));
	}

	/** The cost basis of the books for a snapshot position at the end of its day. */
	public static double booked(TLObject position) {
		return Gains.cents(lots(position).costBasis());
	}

	/** The stated cost minus the booked one, <code>null</code> if the bank states none. */
	public static Double difference(TLObject position) {
		Number stated = (Number) position.tValueByName("costValue");
		return stated == null ? null : Double.valueOf(Gains.cents(stated.doubleValue() - booked(position)));
	}

	/** Why the stated cost cannot be taken over, <code>null</code> if it can. */
	public static String refusal(TLObject position) {
		Double difference = difference(position);
		if (difference == null) {
			return text("none", "The bank states no cost.");
		}
		if (account(position) == null) {
			return text("noPosition", "The position is not in the books.");
		}
		double quantity = ((Number) position.tValueByName("quantity")).doubleValue();
		double held = lots(position).quantity();
		if (Math.abs(held - quantity) > BookingStep.QUANTITY_TOLERANCE) {
			return text("quantity", "The books have another quantity on that day ({0}).",
				String.valueOf(Math.round(held * 100000) / 100000.0).replace('.', ','));
		}
		if (Math.abs(difference.doubleValue()) < CENT_TOLERANCE) {
			return text("same", "The books agree.");
		}
		return null;
	}

	/**
	 * Takes over the stated cost of the given snapshot positions; those that are refused are left out.
	 * Opens its own transactions.
	 *
	 * @param importer
	 *        Imports the documents again whose shares got their cost.
	 * @return The number of positions whose cost was changed.
	 */
	public static int take(Collection<? extends TLObject> positions, DocumentImporter importer) {
		Set<TLObject> documents = new LinkedHashSet<>();
		int count = 0;
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			for (TLObject position : positions) {
				if (refusal(position) == null) {
					take(position, documents);
					count++;
				}
			}
			tx.commit();
		}
		for (TLObject document : documents) {
			importer.importDocument(document);
		}
		return count;
	}

	private static void take(TLObject position, Set<TLObject> documents) {
		double difference = difference(position).doubleValue();
		TLObject equity = equity();
		Lots.Lot free = withoutCost(position);
		if (free != null && difference > 0) {
			// What is held of the lot carries the difference; what was sold meanwhile had the same cost.
			TLObject posting = (TLObject) free.key();
			double cost = Gains.cents(difference * free.quantity() / free.remaining());
			TLObject transaction = posting.tContainer();
			posting.tUpdateByName("value", Double.valueOf(cost));
			List<TLObject> postings = new ArrayList<>(Fin.list(transaction, "postings"));
			postings.add(posting(equity, -cost, -cost));
			transaction.tUpdateByName("postings", postings);
			BalanceStatusRule.update(transaction);
			documents.addAll(PostingSources.of(posting).stream().map(source -> (TLObject) source.tValueByName("document"))
				.filter(document -> document != null).toList());
			return;
		}
		TLObject snapshot = position.tContainer();
		TLObject document = (TLObject) snapshot.tValueByName("sourceDocument");
		TLObject transaction = Fin.create("Transaction");
		transaction.tUpdateByName("executedAt", snapshot.tValueByName("snapshotDate"));
		transaction.tUpdateByName("kind", Fin.classifier("TransactionKind", "Adjustment"));
		transaction.tUpdateByName("description", text("description", "Cost stated by the bank: {0}",
			String.valueOf(((TLObject) position.tValueByName("instrument")).tValueByName("name"))));
		transaction.tUpdateByName("notes",
			text("notes", "Taken over from the document \"{0}\".", String.valueOf(document.tValueByName("fileName"))));
		transaction.tUpdateByName("postings",
			new ArrayList<>(List.of(posting(account(position), 0, difference), posting(equity, -difference, -difference))));
		BalanceStatusRule.update(transaction);
	}

	/** The only open lot that has no cost and came in by a notice, <code>null</code> if there is none or several. */
	private static Lots.Lot withoutCost(TLObject position) {
		Lots.Lot found = null;
		for (Lots.Lot lot : lots(position).lots()) {
			if (!lot.isOpen() || Math.abs(lot.cost()) >= CENT_TOLERANCE) {
				continue;
			}
			TLObject posting = (TLObject) lot.key();
			TLClassifier kind = (TLClassifier) posting.tContainer().tValueByName("kind");
			if (found != null || kind == null || !"Transfer".equals(kind.getName())
				|| Fin.list(posting.tContainer(), "postings").size() != 1) {
				return null;
			}
			found = lot;
		}
		return found;
	}

	private static TLObject posting(TLObject account, double amount, double value) {
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(amount));
		posting.tUpdateByName("value", Double.valueOf(value));
		return posting;
	}

	/** The equity account of the opening balances, created if it is missing. */
	private static TLObject equity() {
		for (TLObject identifier : Fin.all("AccountIdentifier")) {
			TLClassifier kind = (TLClassifier) identifier.tValueByName("kind");
			TLObject account = identifier.tContainer();
			if (account != null && kind != null && "Category".equals(kind.getName())
				&& OpeningBalances.CATEGORY.equals(identifier.tValueByName("value"))) {
				return account;
			}
		}
		TLObject account = Fin.create("Account");
		account.tUpdateByName("name", BookingStep.categoryName(OpeningBalances.CATEGORY));
		account.tUpdateByName("accountType", Fin.classifier("AccountType", "Equity"));
		BookingStep.addIdentifier(account, "Category", OpeningBalances.CATEGORY);
		return account;
	}

	private static String text(String key, String fallback, String... arguments) {
		String result = Resources.getInstance()
			.getString(ResKey.fallback(ResKey.legacy("finanzen.cost." + key), ResKey.text(fallback)));
		for (int n = 0; n < arguments.length; n++) {
			result = result.replace("{" + n + "}", arguments[n]);
		}
		return result;
	}
}
