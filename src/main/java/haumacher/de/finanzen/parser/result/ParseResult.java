/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * What a parser script extracted from a document.
 *
 * <p>
 * A result is a proposal: nothing is booked. A result with a failed check must not be booked.
 * </p>
 *
 * @param documentType
 *        The document type the document was parsed as.
 * @param parserVersion
 *        The version identifier of the script that produced the result.
 * @param fields
 *        The extracted fields by name. The values are plain data: <code>null</code>, strings,
 *        booleans, {@link java.math.BigDecimal numbers}, {@link java.time.LocalDate dates},
 *        {@link java.time.LocalDateTime date-times}, and lists and string-keyed maps of them.
 * @param transactions
 *        The proposed transactions.
 * @param snapshots
 *        The reference balances read from the document.
 * @param checks
 *        The results of the plausibility checks of the script.
 * @param account
 *        The account the document belongs to, as the document names it: the account of a statement,
 *        the depot of a settlement. <code>null</code> if the script does not say; the booking step
 *        then derives it from the accounts of the snapshots and postings.
 */
public record ParseResult(String documentType, String parserVersion, Map<String, Object> fields,
		List<ProposedTransaction> transactions, List<ProposedSnapshot> snapshots, List<CheckResult> checks,
		AccountRef account) {

	/**
	 * Creates a {@link ParseResult} that does not state the account of the document.
	 */
	public ParseResult(String documentType, String parserVersion, Map<String, Object> fields,
			List<ProposedTransaction> transactions, List<ProposedSnapshot> snapshots, List<CheckResult> checks) {
		this(documentType, parserVersion, fields, transactions, snapshots, checks, null);
	}

	/**
	 * This result with the given checks in addition to its own.
	 */
	public ParseResult withChecks(List<CheckResult> additional) {
		if (additional.isEmpty()) {
			return this;
		}
		return new ParseResult(documentType, parserVersion, fields, transactions, snapshots,
			Stream.concat(checks.stream(), additional.stream()).toList(), account);
	}

	/**
	 * Whether all {@link #checks()} passed.
	 */
	public boolean allChecksPassed() {
		return failedChecks().isEmpty();
	}

	/**
	 * The checks that failed.
	 */
	public List<CheckResult> failedChecks() {
		return checks.stream().filter(c -> !c.passed()).toList();
	}

	/**
	 * The check with the given name, <code>null</code> if the script reported none.
	 */
	public CheckResult check(String name) {
		return checks.stream().filter(c -> c.name().equals(name)).findFirst().orElse(null);
	}
}
