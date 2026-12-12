/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser.result;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Validates the value a parser script returned and converts it to a {@link ParseResult}.
 *
 * <p>
 * The reader is strict: a missing mandatory entry, an entry of a wrong type and an unknown entry are
 * all reported, so that a typo in a script cannot silently drop a value.
 * </p>
 */
public final class ParseResultReader {

	private static final String FIELDS = "fields";

	private static final String TRANSACTIONS = "transactions";

	private static final String SNAPSHOTS = "snapshots";

	private static final String CHECKS = "checks";

	private static final String ACCOUNT = "account";

	private ParseResultReader() {
		// Static functions only.
	}

	/**
	 * Converts the value of a parser script.
	 *
	 * @param documentType
	 *        The document type the script belongs to.
	 * @param parserVersion
	 *        The version identifier of the script.
	 * @param value
	 *        The value the script returned.
	 * @throws MalformedResultException
	 *         If the value has not the structure of a result.
	 */
	public static ParseResult read(String documentType, String parserVersion, Object value)
			throws MalformedResultException {
		Map<?, ?> root = map("result", value);
		checkKeys("result", root, FIELDS, TRANSACTIONS, SNAPSHOTS, CHECKS, ACCOUNT);

		Map<String, Object> fields = new LinkedHashMap<>();
		for (Map.Entry<?, ?> entry : map(FIELDS, mandatory(FIELDS, root.get(FIELDS))).entrySet()) {
			String name = key(FIELDS, entry.getKey());
			fields.put(name, data(FIELDS + "." + name, entry.getValue()));
		}

		List<ProposedTransaction> transactions = new ArrayList<>();
		int index = 0;
		for (Object entry : optionalList(TRANSACTIONS, root.get(TRANSACTIONS))) {
			transactions.add(transaction(TRANSACTIONS + "[" + index++ + "]", entry));
		}

		List<ProposedSnapshot> snapshots = new ArrayList<>();
		index = 0;
		for (Object entry : optionalList(SNAPSHOTS, root.get(SNAPSHOTS))) {
			snapshots.add(snapshot(SNAPSHOTS + "[" + index++ + "]", entry));
		}

		List<CheckResult> checks = new ArrayList<>();
		Set<String> checkNames = new HashSet<>();
		index = 0;
		for (Object entry : list(CHECKS, mandatory(CHECKS, root.get(CHECKS)))) {
			String path = CHECKS + "[" + index++ + "]";
			CheckResult check = check(path, entry);
			if (!checkNames.add(check.name())) {
				throw new MalformedResultException(path + ".name", "duplicate check name '" + check.name() + "'");
			}
			checks.add(check);
		}

		AccountRef account = root.get(ACCOUNT) == null ? null : account(ACCOUNT, root.get(ACCOUNT));
		if (account instanceof AccountRef.Category) {
			throw new MalformedResultException(ACCOUNT, "the account of a document is no category");
		}

		return new ParseResult(documentType, parserVersion, Collections.unmodifiableMap(fields),
			List.copyOf(transactions), List.copyOf(snapshots), List.copyOf(checks), account);
	}

	private static ProposedTransaction transaction(String path, Object value) throws MalformedResultException {
		Map<?, ?> map = map(path, value);
		checkKeys(path, map, "executedAt", "kind", "description", "postings", "incomplete");
		Object incomplete = map.get("incomplete");
		if (incomplete != null && !(incomplete instanceof Boolean)) {
			throw wrongType(path + ".incomplete", "boolean", incomplete);
		}

		List<ProposedPosting> postings = new ArrayList<>();
		int index = 0;
		for (Object entry : list(path + ".postings", mandatory(path + ".postings", map.get("postings")))) {
			postings.add(posting(path + ".postings[" + index++ + "]", entry));
		}
		if (postings.isEmpty()) {
			throw new MalformedResultException(path + ".postings", "a transaction needs at least one posting");
		}
		return new ProposedTransaction(
			date(path + ".executedAt", mandatory(path + ".executedAt", map.get("executedAt"))),
			string(path + ".kind", map.get("kind")),
			string(path + ".description", map.get("description")),
			List.copyOf(postings),
			Boolean.TRUE.equals(incomplete));
	}

	private static ProposedPosting posting(String path, Object value) throws MalformedResultException {
		Map<?, ?> map = map(path, value);
		List<String> known = new ArrayList<>(List.of("account", "amount", "value", "memo", "sourceLineHash", "sourceLine", "instrument"));
		known.addAll(ProposedPosting.BANK_ATTRIBUTES.keySet());
		checkKeys(path, map, known.toArray(String[]::new));

		Map<String, Object> bankAttributes = new LinkedHashMap<>();
		for (Map.Entry<String, Class<?>> attribute : ProposedPosting.BANK_ATTRIBUTES.entrySet()) {
			String name = attribute.getKey();
			Object entry = map.get(name);
			Class<?> type = attribute.getValue();
			Object converted;
			if (type == LocalDate.class) {
				converted = date(path + "." + name, entry);
			} else if (type == BigDecimal.class) {
				converted = number(path + "." + name, entry);
			} else if (type == LocalDateTime.class) {
				converted = dateTime(path + "." + name, entry);
			} else {
				// A text is taken as it is; a text of white space only is no value.
				String text = string(path + "." + name, entry);
				converted = text == null || text.isBlank() ? null : text;
			}
			bankAttributes.put(name, converted);
		}
		return new ProposedPosting(
			account(path + ".account", mandatory(path + ".account", map.get("account"))),
			number(path + ".amount", mandatory(path + ".amount", map.get("amount"))),
			number(path + ".value", mandatory(path + ".value", map.get("value"))),
			string(path + ".memo", map.get("memo")),
			map.get("sourceLineHash") == null ? null
				: nonEmpty(path + ".sourceLineHash", map.get("sourceLineHash")),
			lineNumber(path + ".sourceLine", map.get("sourceLine")),
			bankAttributes,
			security(path + ".instrument", map.get("instrument")));
	}

	private static ProposedPosting.Security security(String path, Object value) throws MalformedResultException {
		if (value == null) {
			return null;
		}
		Map<?, ?> map = map(path, value);
		checkKeys(path, map, "isin", "wkn", "name");
		return new ProposedPosting.Security(
			nonEmpty(path + ".isin", map.get("isin")),
			string(path + ".wkn", map.get("wkn")),
			string(path + ".name", map.get("name")));
	}

	private static AccountRef account(String path, Object value) throws MalformedResultException {
		Map<?, ?> map = map(path, value);
		if (map.containsKey("iban")) {
			checkKeys(path, map, "iban");
			return new AccountRef.Iban(nonEmpty(path + ".iban", map.get("iban")));
		}
		if (map.containsKey("depot")) {
			if (map.containsKey("isin")) {
				checkKeys(path, map, "depot", "isin", "wkn", "name");
				return new AccountRef.DepotPosition(
					nonEmpty(path + ".depot", map.get("depot")),
					nonEmpty(path + ".isin", map.get("isin")),
					string(path + ".wkn", map.get("wkn")),
					string(path + ".name", map.get("name")));
			}
			checkKeys(path, map, "depot");
			return new AccountRef.Depot(nonEmpty(path + ".depot", map.get("depot")));
		}
		if (map.containsKey("category")) {
			checkKeys(path, map, "category", "label", "accountType");
			String accountType = string(path + ".accountType", map.get("accountType"));
			if (accountType != null && !AccountRef.Category.ACCOUNT_TYPES.contains(accountType)) {
				throw new MalformedResultException(path + ".accountType", "one of "
					+ new TreeSet<>(AccountRef.Category.ACCOUNT_TYPES) + " expected, found '" + accountType + "'");
			}
			return new AccountRef.Category(
				nonEmpty(path + ".category", map.get("category")),
				string(path + ".label", map.get("label")),
				accountType);
		}
		if (map.containsKey("document")) {
			checkKeys(path, map, "document");
			if (!Boolean.TRUE.equals(map.get("document"))) {
				throw new MalformedResultException(path + ".document",
					"true expected (the account of the document), found " + describe(map.get("document")));
			}
			return new AccountRef.DocumentAccount();
		}
		throw new MalformedResultException(path,
			"an account reference needs one of the entries 'iban', 'depot', 'category' or 'document', found "
				+ map.keySet());
	}

	private static ProposedSnapshot snapshot(String path, Object value) throws MalformedResultException {
		Map<?, ?> map = map(path, value);
		checkKeys(path, map, "account", "snapshotDate", "totalValue", "positions");

		List<ProposedSnapshotPosition> positions = new ArrayList<>();
		int index = 0;
		for (Object entry : optionalList(path + ".positions", map.get("positions"))) {
			String positionPath = path + ".positions[" + index++ + "]";
			Map<?, ?> position = map(positionPath, entry);
			checkKeys(positionPath, position, "isin", "wkn", "name", "quantity", "price", "value", "costValue");
			positions.add(new ProposedSnapshotPosition(
				nonEmpty(positionPath + ".isin", position.get("isin")),
				string(positionPath + ".wkn", position.get("wkn")),
				string(positionPath + ".name", position.get("name")),
				number(positionPath + ".quantity", mandatory(positionPath + ".quantity", position.get("quantity"))),
				number(positionPath + ".price", position.get("price")),
				number(positionPath + ".value", position.get("value")),
				number(positionPath + ".costValue", position.get("costValue"))));
		}
		return new ProposedSnapshot(
			account(path + ".account", mandatory(path + ".account", map.get("account"))),
			date(path + ".snapshotDate", mandatory(path + ".snapshotDate", map.get("snapshotDate"))),
			number(path + ".totalValue", map.get("totalValue")),
			List.copyOf(positions));
	}

	private static CheckResult check(String path, Object value) throws MalformedResultException {
		Map<?, ?> map = map(path, value);
		checkKeys(path, map, "name", "passed", "message");
		Object passed = mandatory(path + ".passed", map.get("passed"));
		if (!(passed instanceof Boolean)) {
			throw wrongType(path + ".passed", "boolean", passed);
		}
		String message = string(path + ".message", map.get("message"));
		return new CheckResult(nonEmpty(path + ".name", map.get("name")), ((Boolean) passed).booleanValue(),
			message == null ? "" : message);
	}

	/**
	 * Converts a field value to plain data.
	 */
	private static Object data(String path, Object value) throws MalformedResultException {
		if (value == null || value instanceof String || value instanceof Boolean || value instanceof LocalDate
			|| value instanceof LocalDateTime) {
			return value;
		}
		if (value instanceof Number) {
			return number(path, value);
		}
		if (value instanceof Map<?, ?> map) {
			Map<String, Object> result = new LinkedHashMap<>();
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				String name = key(path, entry.getKey());
				result.put(name, data(path + "." + name, entry.getValue()));
			}
			return Collections.unmodifiableMap(result);
		}
		if (value instanceof Collection<?> collection) {
			List<Object> result = new ArrayList<>();
			int index = 0;
			for (Object entry : collection) {
				result.add(data(path + "[" + index++ + "]", entry));
			}
			return Collections.unmodifiableList(result);
		}
		throw wrongType(path, "plain data (text, number, boolean, date, list or dictionary)", value);
	}

	private static Object mandatory(String path, Object value) throws MalformedResultException {
		if (value == null) {
			throw new MalformedResultException(path, "missing");
		}
		return value;
	}

	private static Map<?, ?> map(String path, Object value) throws MalformedResultException {
		if (value instanceof Map<?, ?> map) {
			return map;
		}
		throw wrongType(path, "dictionary", value);
	}

	private static Collection<?> list(String path, Object value) throws MalformedResultException {
		if (value instanceof Collection<?> collection) {
			return collection;
		}
		throw wrongType(path, "list", value);
	}

	private static Collection<?> optionalList(String path, Object value) throws MalformedResultException {
		return value == null ? List.of() : list(path, value);
	}

	private static String key(String path, Object key) throws MalformedResultException {
		if (key instanceof String string) {
			return string;
		}
		throw new MalformedResultException(path, "text expected as key, found " + describe(key));
	}

	private static void checkKeys(String path, Map<?, ?> map, String... allowed) throws MalformedResultException {
		List<String> known = List.of(allowed);
		for (Object key : map.keySet()) {
			if (!known.contains(key)) {
				throw new MalformedResultException(path, "unknown entry '" + key + "', expected one of " + known);
			}
		}
	}

	private static String string(String path, Object value) throws MalformedResultException {
		if (value == null || value instanceof String) {
			return (String) value;
		}
		throw wrongType(path, "text", value);
	}

	private static String nonEmpty(String path, Object value) throws MalformedResultException {
		String result = string(path, mandatory(path, value));
		if (result.isBlank()) {
			throw new MalformedResultException(path, "must not be empty");
		}
		return result;
	}

	private static LocalDate date(String path, Object value) throws MalformedResultException {
		if (value == null || value instanceof LocalDate) {
			return (LocalDate) value;
		}
		throw wrongType(path, "date (as finDate() returns it)", value);
	}

	private static Integer lineNumber(String path, Object value) throws MalformedResultException {
		BigDecimal number = number(path, value);
		if (number == null) {
			return null;
		}
		if (number.stripTrailingZeros().scale() > 0 || number.signum() <= 0
			|| number.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
			throw new MalformedResultException(path, "a line number is a whole number from 1 on, found " + number);
		}
		return Integer.valueOf(number.intValueExact());
	}

	private static LocalDateTime dateTime(String path, Object value) throws MalformedResultException {
		if (value == null || value instanceof LocalDateTime) {
			return (LocalDateTime) value;
		}
		throw wrongType(path, "date with time (as finFindDateTime() returns it)", value);
	}

	/**
	 * Converts a number of the script to a decimal number. TL-Script computes with
	 * <code>double</code>; the shortest decimal text that identifies the <code>double</code> is taken,
	 * so that a value read from a document keeps the digits printed there.
	 */
	private static BigDecimal number(String path, Object value) throws MalformedResultException {
		if (value == null) {
			return null;
		}
		if (value instanceof BigDecimal decimal) {
			return decimal;
		}
		if (value instanceof Double || value instanceof Float) {
			double number = ((Number) value).doubleValue();
			if (Double.isNaN(number) || Double.isInfinite(number)) {
				throw new MalformedResultException(path, "not a finite number: " + number);
			}
			return BigDecimal.valueOf(number);
		}
		if (value instanceof Number number) {
			return new BigDecimal(number.toString());
		}
		throw wrongType(path, "number", value);
	}

	private static MalformedResultException wrongType(String path, String expected, Object value) {
		return new MalformedResultException(path, expected + " expected, found " + describe(value));
	}

	private static String describe(Object value) {
		if (value == null) {
			return "nothing";
		}
		String type;
		if (value instanceof Map) {
			type = "dictionary";
		} else if (value instanceof Collection) {
			type = "list";
		} else if (value instanceof String) {
			type = "text";
		} else if (value instanceof Number) {
			type = "number";
		} else if (value instanceof Boolean) {
			type = "boolean";
		} else {
			type = value.getClass().getSimpleName();
		}
		return type;
	}
}
