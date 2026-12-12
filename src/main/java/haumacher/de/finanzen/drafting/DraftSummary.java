/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.top_logic.layout.provider.MetaLabelProvider;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.parser.DocumentChecks;
import haumacher.de.finanzen.parser.DocumentText;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedSnapshotPosition;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * What a drafted parser read, as text the user compares with the document before approving it.
 *
 * <p>
 * The numbers are checked by the application; names, days and account numbers are hardly. So these
 * come first and completely, and the amounts of the document nothing uses are named.
 * </p>
 */
final class DraftSummary {

	private static final int MAX_LINES = 40;

	private static final int MAX_UNUSED = 15;

	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

	private DraftSummary() {
		// Static functions only.
	}

	static String of(DocumentText document, ParseResult result) {
		StringBuilder text = new StringBuilder();
		int lines = 0;
		for (ProposedTransaction transaction : result.transactions()) {
			if (lines++ == MAX_LINES) {
				text.append(Texts.text("more", "… and {0} more transactions",
					Integer.valueOf(result.transactions().size() - MAX_LINES))).append('\n');
				break;
			}
			text.append(day(transaction.executedAt())).append("  ").append(kind(transaction.kind()));
			if (transaction.description() != null) {
				text.append(": ").append(transaction.description());
			}
			text.append('\n');
			for (ProposedPosting posting : transaction.postings()) {
				posting(text, posting);
			}
		}
		for (ProposedSnapshot snapshot : result.snapshots()) {
			text.append(Texts.text("snapshot", "Balance at {0}", day(snapshot.snapshotDate()))).append(", ")
				.append(account(snapshot.account()));
			if (snapshot.totalValue() != null) {
				text.append(": ").append(number(snapshot.totalValue(), 2)).append(" EUR");
			}
			text.append('\n');
			for (ProposedSnapshotPosition position : snapshot.positions()) {
				text.append("    ").append(number(position.quantity(), 0)).append(" × ")
					.append(position.name() == null ? "" : position.name() + " ").append('(').append(position.isin())
					.append(')');
				if (position.price() != null) {
					text.append(", ").append(Texts.text("price", "price {0}", number(position.price(), 2)));
				}
				if (position.value() != null) {
					text.append(" = ").append(number(position.value(), 2)).append(" EUR");
				}
				text.append('\n');
			}
		}

		text.append('\n').append(Texts.text("fields", "Other fields:")).append('\n');
		for (Map.Entry<String, Object> field : result.fields().entrySet()) {
			if (field.getValue() != null && !(field.getValue() instanceof Map) && !(field.getValue() instanceof List)) {
				text.append("    ").append(field.getKey()).append(" = ").append(value(field.getValue())).append('\n');
			}
		}

		List<String> unused = DocumentChecks.unusedAmounts(document, result);
		if (!unused.isEmpty()) {
			text.append('\n').append(Texts.text("unused", "Amounts of the document the parser does not use: {0}",
				String.join("; ", unused.subList(0, Math.min(MAX_UNUSED, unused.size())))
					+ (unused.size() > MAX_UNUSED ? " …" : "")))
				.append('\n');
		}
		return text.toString();
	}

	private static void posting(StringBuilder text, ProposedPosting posting) {
		text.append("    ").append(account(posting.account())).append(": ");
		if (posting.account() instanceof AccountRef.DepotPosition) {
			text.append(number(posting.amount(), 0)).append(" × = ");
		}
		text.append(number(posting.value(), 2)).append(" EUR");
		for (Map.Entry<String, Object> attribute : posting.bankAttributes().entrySet()) {
			text.append("\n        ").append(attribute.getKey()).append(" = ")
				.append(value(attribute.getValue()).replace("\n", " / "));
		}
		text.append('\n');
	}

	private static String kind(String kind) {
		return kind == null ? Texts.text("noKind", "Transaction")
			: MetaLabelProvider.INSTANCE.getLabel(Fin.classifier("TransactionKind", kind));
	}

	private static String account(AccountRef account) {
		if (account instanceof AccountRef.DepotPosition position) {
			return Texts.text("depot", "Depot {0}", position.depot()) + ", "
				+ (position.name() == null ? "" : position.name().replace('\n', ' ') + " ") + "(" + position.isin() + ")";
		}
		if (account instanceof AccountRef.Depot depot) {
			return Texts.text("depot", "Depot {0}", depot.depot());
		}
		if (account instanceof AccountRef.Iban iban) {
			return "IBAN " + iban.iban();
		}
		if (account instanceof AccountRef.Category category) {
			return category.label() == null ? category.category() : category.label() + " (" + category.category() + ")";
		}
		return Texts.text("ownAccount", "Account of the document");
	}

	private static String value(Object value) {
		return value instanceof LocalDate date ? day(date)
			: value instanceof BigDecimal number ? number(number, 0) : String.valueOf(value);
	}

	private static String day(LocalDate day) {
		return day == null ? "" : DAY.format(day);
	}

	private static String number(BigDecimal number, int decimals) {
		DecimalFormat format = new DecimalFormat("#,##0." + "0".repeat(decimals) + "#".repeat(8 - decimals),
			DecimalFormatSymbols.getInstance(Locale.GERMANY));
		return format.format(number);
	}
}
