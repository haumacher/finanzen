/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import haumacher.de.finanzen.parser.result.CheckResult;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * What a drafted script must fulfill beside passing its checks: it reads the next document of this
 * kind, too, not only the one it was written for. Pure functions.
 */
public final class ScriptReview {

	/** A position in points instead of one computed from what is printed. */
	private static final Pattern FIXED_EDGE =
		Pattern.compile("\\b(?:left|right|top|bottom)\\s*:\\s*\\d+(?:\\.\\d+)?\\s*[,)}]");

	/** The edges of the columns of finTable. */
	private static final Pattern FIXED_COLUMN =
		Pattern.compile("finTable\\(\\s*\\{[^}]*:\\s*\\d+(?:\\.\\d+)?\\s*[,}]");

	private static final Pattern TEXT = Pattern.compile("\"([^\"\\n]*)\"|'([^'\\n]*)'");

	/** What identifies a document or its owner: long numbers, also in groups, ISIN, IBAN, days. */
	private static final Pattern VALUE = Pattern
		.compile("[A-Z]{2}[A-Z0-9]{9}\\d|\\d{2}\\.\\d{2}\\.\\d{4}|\\d{1,3}(?:\\.\\d{3})*,\\d{2}|\\d(?:[ ]?\\d){5,}");

	private ScriptReview() {
		// Static functions only.
	}

	/**
	 * Why the script is tied to the document it was written for.
	 *
	 * @param script
	 *        The text of the script.
	 * @param document
	 *        The text of the document.
	 * @return The problems as instructions for the author, empty if there are none.
	 */
	static List<String> tied(String script, String document) {
		List<String> problems = new ArrayList<>();
		String code = script.replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)^\\s*//.*$", " ");
		if (FIXED_EDGE.matcher(code).find() || FIXED_COLUMN.matcher(code).find()) {
			problems.add("The script uses fixed positions in points. Compute every position from a label or a header"
				+ " ($label.finRight() + 2), and read a table with finRoleTable.");
		}
		Set<String> values = new LinkedHashSet<>();
		Matcher texts = TEXT.matcher(script);
		while (texts.find()) {
			Matcher value = VALUE.matcher(texts.group(1) != null ? texts.group(1) : texts.group(2));
			while (value.find()) {
				if (document.contains(value.group())) {
					values.add(value.group());
				}
			}
		}
		if (!values.isEmpty()) {
			problems.add("The script contains values of this document as texts: " + String.join(", ", values)
				+ ". Read them from the document.");
		}
		return problems;
	}

	/**
	 * Why the result is no reading of the document, beside the failed checks.
	 */
	static List<String> incomplete(ParseResult result) {
		List<String> problems = new ArrayList<>();
		if (result.transactions().isEmpty() && result.snapshots().isEmpty()) {
			problems.add("The result has neither transactions nor snapshots: return what the document states.");
		}
		if (result.checks().isEmpty()) {
			problems.add("The result has no checks: compare the totals the document states with their parts.");
		}
		for (CheckResult check : result.failedChecks()) {
			problems.add("Failed check '" + check.name() + "': " + check.message());
		}
		for (ProposedSnapshot snapshot : result.snapshots()) {
			if (!snapshot.positions().isEmpty() && snapshot.totalValue() == null) {
				problems.add("The snapshot has positions but no totalValue: read the total the document states.");
			}
		}
		problems.addAll(balances(result));
		return problems;
	}

	/**
	 * Two balances of an account must differ by what is booked between them: a line that was not read
	 * shows here, whatever the script checks.
	 */
	private static List<String> balances(ParseResult result) {
		List<String> problems = new ArrayList<>();
		List<ProposedSnapshot> snapshots = result.snapshots().stream()
			.filter(snapshot -> snapshot.positions().isEmpty() && snapshot.totalValue() != null)
			.sorted(Comparator.comparing(ProposedSnapshot::snapshotDate)).toList();
		for (int n = 1; n < snapshots.size(); n++) {
			ProposedSnapshot before = snapshots.get(n - 1);
			ProposedSnapshot after = snapshots.get(n);
			if (!before.account().equals(after.account())) {
				continue;
			}
			BigDecimal sum = before.totalValue();
			for (ProposedTransaction transaction : result.transactions()) {
				if (transaction.executedAt().isAfter(before.snapshotDate())
					&& !transaction.executedAt().isAfter(after.snapshotDate())) {
					for (ProposedPosting posting : transaction.postings()) {
						if (posting.account().equals(after.account())) {
							sum = sum.add(posting.amount());
						}
					}
				}
			}
			if (sum.subtract(after.totalValue()).abs().compareTo(new BigDecimal("0.005")) > 0) {
				problems.add("The balance of " + before.snapshotDate() + " and the bookings after that day until "
					+ after.snapshotDate() + " give " + sum.toPlainString() + ", not " + after.totalValue().toPlainString()
					+ ". A snapshot contains all bookings of its day: the opening balance is the one of the day before the"
					+ " period. Or lines are missing.");
			}
		}
		return problems;
	}
}
