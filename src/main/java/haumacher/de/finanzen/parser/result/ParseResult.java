/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.util.List;
import java.util.Map;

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
 */
public record ParseResult(String documentType, String parserVersion, Map<String, Object> fields,
		List<ProposedTransaction> transactions, List<ProposedSnapshot> snapshots, List<CheckResult> checks) {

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
