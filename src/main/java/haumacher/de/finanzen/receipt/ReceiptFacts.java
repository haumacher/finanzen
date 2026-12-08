/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.receipt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.top_logic.basic.json.JSON;
import com.top_logic.basic.json.JSON.ParseException;

/**
 * What the assistant read from a receipt: the facts, nothing decided. Which account and which
 * payment they mean is decided by deterministic code ({@link ReceiptMatching}, {@link Receipts}).
 *
 * <p>
 * The answer of the assistant is one JSON object with the properties of {@link #schema()}. It is
 * read liberally (a number as text with a decimal comma, a German date, a code fence around the
 * object) and checked strictly: an answer that is no such object is a
 * {@link ReceiptReadException}, and a receipt without date or total gets a failed check when it is
 * booked.
 * </p>
 *
 * @param date
 *        The date of the receipt, <code>null</code> if it states none.
 * @param total
 *        The total to pay in the currency of the receipt, negative for a credit note;
 *        <code>null</code> if it states none.
 * @param currency
 *        The ISO code of the currency, <code>null</code> if not stated.
 * @param counterparty
 *        Who issued the receipt, <code>null</code> if not stated.
 * @param purpose
 *        What the receipt is for, in a few words; <code>null</code> if not stated.
 * @param invoiceNumber
 *        The number of the invoice or receipt, <code>null</code> if not stated.
 * @param identifiers
 *        The identifiers of accounts the receipt names, as written in the receipt.
 * @param suggestedAccount
 *        The name of the account the assistant suggests, <code>null</code> for none.
 * @param problem
 *        Why the assistant can state no facts (the file is no receipt, it is unreadable),
 *        <code>null</code> if it read the receipt.
 */
public record ReceiptFacts(LocalDate date, BigDecimal total, String currency, String counterparty, String purpose,
		String invoiceNumber, List<String> identifiers, String suggestedAccount, String problem) {

	private static final DateTimeFormatter GERMAN = DateTimeFormatter.ofPattern("d.M.uuuu");

	/**
	 * The JSON schema of the answer, in the closed form a provider checking its own output needs:
	 * every property is required, a missing value is <code>null</code>.
	 */
	public static Map<String, Object> schema() {
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("date", nullable("string",
			"The date of the receipt (invoice date) as yyyy-MM-dd. null if the document states none."));
		properties.put("total", nullable("number",
			"The total amount to pay including taxes, as a number with a decimal point. Negative for a credit note or refund. null if the document states none."));
		properties.put("currency", nullable("string", "The ISO 4217 code of the currency of the total, e.g. EUR."));
		properties.put("counterparty",
			nullable("string", "The name of the company or person that issued the receipt, as printed."));
		properties.put("purpose", nullable("string", "What the receipt is for, in at most ten words."));
		properties.put("invoiceNumber", nullable("string", "The invoice or receipt number as printed."));
		Map<String, Object> identifiers = new LinkedHashMap<>();
		identifiers.put("type", "array");
		identifiers.put("items", Map.of("type", "string"));
		identifiers.put("description",
			"Every identifier value of the given list of accounts that the document names (also in another spacing or case), written as in the given list. Empty if it names none.");
		properties.put("identifiers", identifiers);
		properties.put("suggestedAccount", nullable("string",
			"The name of the one account of the given list the receipt most likely belongs to, exactly as given. null if none fits clearly."));
		properties.put("problem", nullable("string",
			"null if the facts could be read. Otherwise one sentence saying why not: the file is not a receipt or invoice, it is unreadable, or it cannot be processed."));

		Map<String, Object> schema = new LinkedHashMap<>();
		schema.put("type", "object");
		schema.put("properties", properties);
		schema.put("required", new ArrayList<>(properties.keySet()));
		schema.put("additionalProperties", Boolean.FALSE);
		return schema;
	}

	private static Map<String, Object> nullable(String type, String description) {
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("type", List.of(type, "null"));
		result.put("description", description);
		return result;
	}

	/**
	 * Reads the answer of the assistant.
	 *
	 * @param answer
	 *        The text of the answer.
	 * @throws ReceiptReadException
	 *         If the answer is no JSON object with the properties of {@link #schema()}. The message
	 *         never quotes the answer: it may carry content of the receipt.
	 */
	public static ReceiptFacts parse(String answer) throws ReceiptReadException {
		Object json;
		try {
			json = JSON.fromString(object(answer));
		} catch (ParseException | RuntimeException ex) {
			throw new ReceiptReadException("The answer of the assistant is no JSON object.");
		}
		if (!(json instanceof Map<?, ?> map)) {
			throw new ReceiptReadException("The answer of the assistant is no JSON object.");
		}
		List<String> identifiers = new ArrayList<>();
		if (map.get("identifiers") instanceof List<?> list) {
			for (Object entry : list) {
				String identifier = text(entry);
				if (identifier != null) {
					identifiers.add(identifier);
				}
			}
		}
		String currency = text(map.get("currency"));
		return new ReceiptFacts(date(map.get("date")), number(map.get("total")),
			currency == null ? null : currency.toUpperCase(), text(map.get("counterparty")), text(map.get("purpose")),
			text(map.get("invoiceNumber")), List.copyOf(identifiers), text(map.get("suggestedAccount")),
			text(map.get("problem")));
	}

	/** The JSON object in an answer: without the code fence or the words a model puts around it. */
	private static String object(String answer) throws ReceiptReadException {
		if (answer == null) {
			throw new ReceiptReadException("The assistant gave no answer.");
		}
		int start = answer.indexOf('{');
		int end = answer.lastIndexOf('}');
		if (start < 0 || end < start) {
			throw new ReceiptReadException("The answer of the assistant is no JSON object.");
		}
		return answer.substring(start, end + 1);
	}

	private static String text(Object value) {
		if (value == null) {
			return null;
		}
		String text = value.toString().trim();
		return text.isEmpty() || "null".equalsIgnoreCase(text) ? null : text;
	}

	private static LocalDate date(Object value) throws ReceiptReadException {
		String text = text(value);
		if (text == null) {
			return null;
		}
		try {
			return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
		} catch (DateTimeParseException ex) {
			try {
				return LocalDate.parse(text, GERMAN);
			} catch (DateTimeParseException other) {
				throw new ReceiptReadException("The answer of the assistant states a date that is none.");
			}
		}
	}

	private static BigDecimal number(Object value) throws ReceiptReadException {
		if (value == null) {
			return null;
		}
		if (value instanceof Number number) {
			return new BigDecimal(number.toString());
		}
		String text = text(value);
		if (text == null) {
			return null;
		}
		String digits = text.replaceAll("[^0-9,.\\-]", "");
		if (digits.contains(",")) {
			// A decimal comma: the points before it group thousands.
			digits = digits.replace(".", "").replace(',', '.');
		}
		try {
			return new BigDecimal(digits);
		} catch (NumberFormatException ex) {
			throw new ReceiptReadException("The answer of the assistant states a total that is no number.");
		}
	}

	/**
	 * The facts as the fields kept in <code>Document.extractedJson</code>.
	 */
	public Map<String, Object> fields() {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("date", date);
		fields.put("total", total);
		fields.put("currency", currency);
		fields.put("counterparty", counterparty);
		fields.put("purpose", purpose);
		fields.put("invoiceNumber", invoiceNumber);
		fields.put("identifiers", identifiers);
		fields.put("suggestedAccount", suggestedAccount);
		fields.put("problem", problem);
		return fields;
	}
}
