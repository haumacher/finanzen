/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.agent;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;

import haumacher.de.finanzen.assign.Suggestions;
import haumacher.de.finanzen.assign.Suggestions.Suggestion;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Accounts;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.ledger.Transactions;

/**
 * The objects of the books as an agent reads them in the answer of a tool: dictionaries for JSON,
 * without the entries that have no value. An object is named by its identifier
 * (<code>Type:id</code>), which every tool takes again.
 */
final class Answers {

	private Answers() {
		// Static functions only.
	}

	/** The identifier of an object, <code>null</code> for none. */
	static String id(TLObject object) {
		return object == null ? null : object.tId().asString();
	}

	/** An account with its identifier and the label the application shows. */
	static Map<String, Object> account(TLObject account) {
		if (account == null) {
			return null;
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("id", id(account));
		result.put("name", Accounts.label(account, LocalDate.now()));
		return result;
	}

	/** An open line or a booked transaction in one row. */
	static Map<String, Object> transaction(TLObject transaction) {
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("id", id(transaction));
		put(result, "date", day(transaction, "executedAt"));
		put(result, "description", Fin.text(transaction, "description"));
		put(result, "counterparty", Transactions.counterparty(transaction));
		put(result, "purpose", Transactions.purpose(transaction));
		put(result, "kind", name(transaction, "kind"));
		put(result, "balanceStatus", name(transaction, "balanceStatus"));
		put(result, "openAmount", money(Transactions.openAmount(transaction)));
		List<Object> postings = new ArrayList<>();
		for (TLObject posting : Fin.list(transaction, "postings")) {
			Map<String, Object> entry = new LinkedHashMap<>();
			put(entry, "account", account((TLObject) posting.tValueByName("account")));
			put(entry, "value", money((Number) posting.tValueByName("value")));
			put(entry, "assignedBy", name(posting, "assignedBy"));
			postings.add(entry);
		}
		result.put("postings", postings);
		return result;
	}

	/** An open line with the counter account the application proposes for it. */
	static Map<String, Object> openLine(TLObject transaction, Suggestions suggestions) {
		Map<String, Object> result = transaction(transaction);
		Suggestion suggestion = suggestions.of(transaction);
		if (suggestion != null) {
			Map<String, Object> proposal = new LinkedHashMap<>();
			proposal.put("account", account(suggestion.account()));
			if (suggestion.rule() != null) {
				proposal.put("rule", suggestion.rule().tValueByName("name"));
			} else {
				proposal.put("earlierLines", Integer.valueOf(suggestion.cases()));
			}
			result.put("suggestion", proposal);
		}
		return result;
	}

	/**
	 * A document with the outcome of its import and everything that waits for a decision.
	 */
	static Map<String, Object> document(TLObject document) {
		Map<String, Object> result = documentRow(document);
		put(result, "note", Fin.text(document, "importNote"));
		put(result, "transactions", Integer.valueOf(PostingSources.transactionsOf(document).size()));

		List<Object> missing = new ArrayList<>();
		for (TLObject identifier : Fin.list(document, "missingIdentifiers")) {
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("id", id(identifier));
			put(entry, "kind", name(identifier, "kind"));
			put(entry, "value", Fin.text(identifier, "value"));
			put(entry, "proposedName", Fin.text(identifier, "name"));
			put(entry, "proposedType", name(identifier, "accountType"));
			put(entry, "existingAccount", account((TLObject) identifier.tValueByName("existingAccount")));
			missing.add(entry);
		}
		put(result, "missingIdentifiers", missing);

		List<Object> duplicates = new ArrayList<>();
		for (TLObject duplicate : Fin.list(document, "possibleDuplicates")) {
			if (duplicate.tValueByName("decision") != null) {
				continue;
			}
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("id", id(duplicate));
			put(entry, "date", day(duplicate, "day"));
			put(entry, "amount", money((Number) duplicate.tValueByName("amount")));
			put(entry, "text", Fin.text(duplicate, "text"));
			List<Object> candidates = new ArrayList<>();
			for (TLObject posting : Fin.list(duplicate, "candidates")) {
				Map<String, Object> candidate = new LinkedHashMap<>();
				candidate.put("id", id(posting));
				put(candidate, "date", day(posting, "bookingDate"));
				put(candidate, "amount", money((Number) posting.tValueByName("amount")));
				put(candidate, "counterparty", Fin.text(posting, "counterparty"));
				put(candidate, "purpose", Fin.text(posting, "purpose"));
				candidates.add(candidate);
			}
			put(entry, "candidates", candidates);
			duplicates.add(entry);
		}
		put(result, "possibleDuplicates", duplicates);

		if ("Proposed".equals(name(document, "parseStatus"))) {
			Map<String, Object> proposal = new LinkedHashMap<>();
			put(proposal, "date", day(document, "receiptDate"));
			put(proposal, "total", money((Number) document.tValueByName("receiptTotal")));
			put(proposal, "counterparty", Fin.text(document, "receiptCounterparty"));
			put(proposal, "purpose", Fin.text(document, "receiptPurpose"));
			put(proposal, "number", Fin.text(document, "receiptNumber"));
			TLObject payment = (TLObject) document.tValueByName("proposedPayment");
			put(proposal, "payment", payment == null ? null : transaction(payment));
			List<Object> candidates = new ArrayList<>();
			for (TLObject candidate : Fin.list(document, "paymentCandidates")) {
				candidates.add(transaction(candidate));
			}
			put(proposal, "paymentCandidates", candidates);
			result.put("receiptProposal", proposal);
		}
		return result;
	}

	/** A document in one row of a list. */
	static Map<String, Object> documentRow(TLObject document) {
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("id", id(document));
		put(result, "file", Fin.text(document, "fileName"));
		put(result, "type", Fin.text(document, "documentType"));
		put(result, "status", name(document, "parseStatus"));
		put(result, "reason", Fin.text(document, "parseError"));
		put(result, "account", account((TLObject) document.tValueByName("account")));
		return result;
	}

	/** Puts an entry, unless it has no value. */
	static void put(Map<String, Object> result, String key, Object value) {
		if (value == null || value instanceof Collection<?> list && list.isEmpty()) {
			return;
		}
		result.put(key, value);
	}

	/** The name of the classifier an attribute holds, <code>null</code> for none. */
	static String name(TLObject object, String attribute) {
		return object.tValueByName(attribute) instanceof TLClassifier classifier ? classifier.getName() : null;
	}

	/** The day an attribute holds as <code>yyyy-MM-dd</code>, <code>null</code> for none. */
	static String day(TLObject object, String attribute) {
		return object.tValueByName(attribute) instanceof Date date ? Fin.day(date).toString() : null;
	}

	/** An amount in EUR, without the noise of binary fractions. */
	static Double money(Number amount) {
		return round(amount, 2);
	}

	/** A number of shares or an amount in the commodity of an account. */
	static Double quantity(Number amount) {
		return round(amount, 8);
	}

	private static Double round(Number amount, int decimals) {
		if (amount == null) {
			return null;
		}
		return Double.valueOf(
			new BigDecimal(amount.toString()).setScale(decimals, RoundingMode.HALF_UP).doubleValue());
	}
}
