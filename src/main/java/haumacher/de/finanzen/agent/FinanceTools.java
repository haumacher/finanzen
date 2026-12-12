/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.agent;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.top_logic.ai.core.agent.ToolContext;
import com.top_logic.ai.tool.api.P;
import com.top_logic.ai.tool.api.ToolGroups;
import com.top_logic.ai.tool.api.ToolMethod;
import com.top_logic.ai.tool.api.ToolMode;
import com.top_logic.ai.tool.api.ToolResult;
import com.top_logic.basic.json.JSON;
import com.top_logic.knowledge.wrap.person.Person;
import com.top_logic.model.TLClass;
import com.top_logic.model.TLObject;
import com.top_logic.model.util.TLModelUtil;
import com.top_logic.util.TLContext;
import com.top_logic.util.error.TopLogicException;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.assign.Suggestions;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Accounts;
import haumacher.de.finanzen.ledger.Ledger;
import haumacher.de.finanzen.ledger.Positions;
import haumacher.de.finanzen.ledger.Transactions;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * What an external agent does with the books, published by the MCP endpoint: reading the inbox, the
 * accounts and a ledger, importing documents, categorizing open lines and deciding what the import
 * left open.
 *
 * <p>
 * Every tool calls the code of the command in the views; a refusal of that code is the answer. The
 * Java code of the application checks no access rights (the views do), so each changing tool checks
 * <code>Write</code> on the objects it is given.
 * </p>
 *
 * <p>
 * The assignments ({@link ToolMode#DATA_WRITE}) run in the transaction of the call, all or nothing.
 * What imports a document commits by itself in several steps and must not run inside another
 * transaction ({@link DocumentImporter}); such a tool has the mode {@link ToolMode#EXTERNAL}, the
 * one of a change the call's transaction does not cover.
 * </p>
 */
public class FinanceTools {

	/** The rows of a list without <code>limit</code>. */
	static final int DEFAULT_LIMIT = 50;

	/** The rows a list answers at most. */
	static final int MAX_LIMIT = 200;

	private static final String PAGE = " The list is cut off at 'limit'; 'total' counts all, 'offset' reads on.";

	private static final String OUTCOME = " Answers the document with its status: Parsed (booked, every check passed),"
		+ " Inconsistent (a check or balance does not fit; 'reason' says which), Failed (nothing booked), Proposed (a"
		+ " receipt waiting for accept_receipt or reject_receipt), and what it leaves open to decide"
		+ " (missingIdentifiers, possibleDuplicates).";

	// Reading.

	/** The inbox. */
	@ToolMethod(description = "The inbox: what needs attention. 'documents' are those not imported cleanly, with the"
		+ " reason; 'openLines' the transactions that are not balanced yet, newest first, usually a bank line without"
		+ " counter account, with the counter account the application suggests (by a rule or by earlier lines of the"
		+ " same counterparty). Start here." + PAGE,
		mode = ToolMode.READ, group = ToolGroups.DATA_READ)
	public ToolResult inbox(
			@P(value = "Only open lines with a posting on this account.", required = false) TLObject account,
			@P(value = "Only open lines whose counterparty, purpose or description contains this text.",
				required = false) String text,
			@P(value = "The number of open lines to skip, default 0", required = false) Integer offset,
			@P(value = "The number of open lines to answer, default 50, at most 200", required = false) Integer limit) {
		if (account != null && !isA(account, "Account")) {
			return wrongType(account, "Account");
		}
		List<TLObject> lines = new ArrayList<>();
		for (TLObject line : Suggestions.openLines()) {
			if ((account == null || Transactions.accounts(line).contains(account)) && contains(line, text)) {
				lines.add(line);
			}
		}
		lines.sort(Comparator.comparing((TLObject line) -> (Date) line.tValueByName("executedAt"),
			Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(Answers::id));
		Suggestions suggestions = Suggestions.shared();

		Map<String, Object> result = new LinkedHashMap<>();
		List<Object> documents = new ArrayList<>();
		for (TLObject document : Transactions.documentsToCheck()) {
			documents.add(Answers.documentRow(document));
		}
		result.put("documents", documents);
		List<Object> rows = new ArrayList<>();
		for (TLObject line : page(lines, offset, limit)) {
			rows.add(Answers.openLine(line, suggestions));
		}
		result.put("total", Integer.valueOf(lines.size()));
		result.put("openLines", rows);
		return answer(result);
	}

	/** The accounts. */
	@ToolMethod(description = "All accounts - bank accounts, depots, security positions and the categories (Income,"
		+ " Expense, Equity) used as counter accounts - with type, parent, booked balance in EUR ('value'), the balance"
		+ " including sub-accounts ('totalValue') and for a security position the number of shares ('quantity')."
		+ " Income has a negative balance, expenses a positive one.",
		mode = ToolMode.READ, group = ToolGroups.DATA_READ)
	public ToolResult accounts(
			@P(value = "Only accounts of this type: Asset, Liability, Income, Expense or Equity", required = false) String type) {
		if (type != null && Fin.classifier("AccountType", type) == null) {
			return failure("'" + type + "' is no account type. Use Asset, Liability, Income, Expense or Equity.");
		}
		List<TLObject> accounts = new ArrayList<>(Fin.all("Account"));
		accounts.removeIf(account -> type != null && !type.equals(Answers.name(account, "accountType")));
		accounts.sort(Comparator.comparing((TLObject account) -> String.valueOf(Fin.text(account, "name")))
			.thenComparing(Answers::id));
		List<Object> rows = new ArrayList<>();
		for (TLObject account : accounts) {
			Map<String, Object> row = Answers.account(account);
			Answers.put(row, "type", Answers.name(account, "accountType"));
			Answers.put(row, "parent", Answers.id(Accounts.parent(account)));
			Answers.put(row, "closedAt", Answers.day(account, "closedAt"));
			if (account.tValueByName("instrument") != null) {
				row.put("quantity", Answers.quantity(Double.valueOf(Positions.quantity(account))));
			}
			row.put("value", Answers.money(Double.valueOf(Positions.bookedValue(account))));
			row.put("totalValue", Answers.money(Double.valueOf(Positions.totalValue(account))));
			rows.add(row);
		}
		return answer(Map.of("accounts", rows));
	}

	/** The ledger of an account. */
	@ToolMethod(description = "The ledger of one account for a period, in the order of booking: each posting with day,"
		+ " counterparty, purpose, amount (EUR or shares), value (EUR) and the balance after it, its transaction and the"
		+ " other accounts of the transaction; the balance carried forward into the period and the closing balance."
		+ PAGE,
		mode = ToolMode.READ, group = ToolGroups.DATA_READ)
	public ToolResult ledger(
			@P("The account.") TLObject account,
			@P(value = "'last12' (the last twelve months, the default), a year such as '2026', or 'all'",
				required = false) String period,
			@P(value = "The number of postings to skip, default 0", required = false) Integer offset,
			@P(value = "The number of postings to answer, default 50, at most 200", required = false) Integer limit) {
		if (!isA(account, "Account")) {
			return wrongType(account, "Account");
		}
		String key = period == null ? Ledger.LAST_12_MONTHS : period;
		if (!key.equals(Ledger.LAST_12_MONTHS) && !key.equals(Ledger.ALL) && !key.matches("\\d{4}")) {
			return failure("'" + period + "' is no period. Use 'last12', a year such as '2026', or 'all'.");
		}
		Ledger.Sheet sheet = Ledger.sheet(account, key, LocalDate.now());
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("account", Answers.account(account));
		result.put("period", key);
		result.put("carryAmount", Answers.quantity(sheet.carryAmount()));
		result.put("carryValue", Answers.money(sheet.carryValue()));
		result.put("closingAmount", Answers.quantity(sheet.closingAmount()));
		result.put("closingValue", Answers.money(sheet.closingValue()));
		result.put("total", Integer.valueOf(sheet.rows().size()));
		List<Object> rows = new ArrayList<>();
		for (TLObject posting : page(sheet.rows(), offset, limit)) {
			TLObject transaction = posting.tContainer();
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("posting", Answers.id(posting));
			Answers.put(row, "transaction", Answers.id(transaction));
			String day = Answers.day(posting, "bookingDate");
			Answers.put(row, "date", day != null || transaction == null ? day : Answers.day(transaction, "executedAt"));
			Answers.put(row, "counterparty", Fin.text(posting, "counterparty"));
			Answers.put(row, "purpose", Fin.text(posting, "purpose"));
			Answers.put(row, "description", transaction == null ? null : Fin.text(transaction, "description"));
			Answers.put(row, "amount", Answers.quantity((Number) posting.tValueByName("amount")));
			Answers.put(row, "value", Answers.money((Number) posting.tValueByName("value")));
			row.put("balance", Answers.quantity(sheet.runningAmount(posting)));
			List<Object> others = new ArrayList<>();
			if (transaction != null) {
				for (TLObject other : Transactions.accounts(transaction)) {
					if (other != account) {
						others.add(Answers.account(other));
					}
				}
			}
			Answers.put(row, "otherAccounts", others);
			rows.add(row);
		}
		result.put("postings", rows);
		return answer(result);
	}

	/** A document. */
	@ToolMethod(description = "One document in detail: what its import did and what waits for a decision - identifiers"
		+ " without account, possible duplicates with their candidates, the proposal read from a receipt.",
		mode = ToolMode.READ, group = ToolGroups.DATA_READ)
	public ToolResult document(@P("The document.") TLObject document) {
		return isA(document, "Document") ? answer(Answers.document(document)) : wrongType(document, "Document");
	}

	// Importing.

	/** An address for a file. */
	@ToolMethod(description = "Prepares the upload of ONE file from the user's computer: a bank statement or settlement"
		+ " (PDF), an export (CSV), or a receipt (PDF, image). Answers an address that takes the file once within 15"
		+ " minutes; send the file as request body, e.g. with the command in 'command'. The application imports it at"
		+ " once and answers the document and its status in the response. A file it already knows is not imported"
		+ " twice. The address is a secret: do not repeat it to anybody.",
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult prepareUpload(ToolContext context,
			@P("The name of the file with its extension, without folder.") String fileName,
			@P(value = "The account the document belongs to. Leave it out if the document names its account (IBAN, depot"
				+ " number).", required = false) TLObject account,
			@P(value = "True for an invoice or voucher: it is read by the language model of the application, and its"
				+ " content is a proposal to accept. Default false.", required = false) Boolean receipt) {
		Person person = TLContext.currentUser();
		if (person == null) {
			return failure("This call runs without a user account. Nothing was prepared.");
		}
		TLClass type = (TLClass) TLModelUtil.findType(Fin.MODULE, "Document");
		if (!context.modelSecurity().canCreate(type, null)) {
			return failure("Permission denied: your account may not create documents.");
		}
		if (account != null && !isA(account, "Account")) {
			return wrongType(account, "Account");
		}
		String name = fileName == null ? "" : fileName.replaceAll(".*[/\\\\]", "").trim();
		if (name.isEmpty()) {
			return failure("The file needs a name with its extension, such as 'statement.pdf'.");
		}
		String secret = UploadTickets.INSTANCE.issue(person, name, account, Boolean.TRUE.equals(receipt), Instant.now());
		String url = AgentAddressFilter.address().url(UploadServlet.PATH + "/" + secret);
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("url", url);
		result.put("method", "PUT");
		result.put("command", "curl -sS -T <path of the file> '" + url + "'");
		result.put("validMinutes", Long.valueOf(UploadTickets.VALIDITY.toMinutes()));
		if (!url.startsWith("http")) {
			result.put("hint", "The address is a path on the host and port of this MCP server.");
		}
		return answer(result);
	}

	/** Imports again. */
	@ToolMethod(description = "Imports documents again, the oldest statement first, e.g. after an account was created or"
		+ " corrected. Safe to repeat: a booked line is not booked twice. Receipts are left out." + OUTCOME,
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult importAgain(ToolContext context, @P("The documents.") List<TLObject> documents) {
		ToolResult denied = denied(context, documents, "Document");
		if (denied != null) {
			return denied;
		}
		return refusable(() -> {
			List<Object> rows = new ArrayList<>();
			for (TLObject document : importer().importDocuments(documents)) {
				rows.add(Answers.document(document));
			}
			return answer(Map.of("documents", rows));
		});
	}

	/** Assigns the account of a document. */
	@ToolMethod(description = "Says which account a document belongs to and imports it again; for a receipt it only"
		+ " corrects the account of the proposal." + OUTCOME,
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult assignDocumentAccount(ToolContext context, @P("The document.") TLObject document,
			@P("The account it belongs to.") TLObject account) {
		if (!isA(account, "Account")) {
			return wrongType(account, "Account");
		}
		return onDocument(context, document, () -> importer().assignAccount(document, account));
	}

	/** Creates the accounts a document misses. */
	@ToolMethod(description = "Creates the accounts for the identifiers (IBAN, depot number) a document names and no"
		+ " account has - its 'missingIdentifiers' - with the proposed name and type, and imports the document again. To"
		+ " give an identifier to an account that exists, or to use another name, first set existingAccount or name of"
		+ " the missing identifier with update_object." + OUTCOME,
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult createDocumentAccounts(ToolContext context, @P("The document.") TLObject document) {
		return onDocument(context, document, () -> importer().createAccounts(document));
	}

	/** Decides a possible duplicate. */
	@ToolMethod(description = "Decides one of the 'possibleDuplicates' of a document - a line that was not booked"
		+ " because another document may have booked it already - and imports the document again." + OUTCOME,
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult decideDuplicate(ToolContext context, @P("The possible duplicate.") TLObject duplicate,
			@P(value = "The candidate posting that is the same booking. Leave it out if the line is a booking of its"
				+ " own.", required = false) TLObject sameAs) {
		if (!isA(duplicate, "PossibleDuplicate")) {
			return wrongType(duplicate, "PossibleDuplicate");
		}
		if (sameAs != null && !Fin.list(duplicate, "candidates").contains(sameAs)) {
			return failure("'" + Answers.id(sameAs) + "' is no candidate of this duplicate. Nothing was changed.");
		}
		return onDocument(context, duplicate.tContainer(), () -> importer().decide(duplicate, sameAs));
	}

	/** Takes snapshots over as opening balances. */
	@ToolMethod(description = "Takes the balances a document states over as opening balances: books what the books lack"
		+ " to them against the equity account. Only for the first document of an account whose earlier history is not"
		+ " imported; on a later one it would hide missing bookings. Ask the user first." + OUTCOME,
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult takeOpeningBalances(ToolContext context, @P("The document.") TLObject document) {
		return onDocument(context, document, () -> importer().openingBalances(document));
	}

	/** Accepts the proposal of a receipt. */
	@ToolMethod(description = "Accepts the proposal read from a receipt (status Proposed) and books it: it completes the"
		+ " payment, or books a new transaction if there is none. Only when the user asked for it." + OUTCOME,
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult acceptReceipt(ToolContext context, @P("The receipt's document.") TLObject document,
			@P(value = "The open transaction that paid it, instead of the proposed one.", required = false) TLObject payment,
			@P(value = "True to book a new transaction even though a payment fits. Default false.",
				required = false) Boolean asNew) {
		if (payment != null && !isA(payment, "Transaction")) {
			return wrongType(payment, "Transaction");
		}
		boolean separate = Boolean.TRUE.equals(asNew);
		if (separate && payment != null) {
			return failure("Name a payment or 'asNew', not both. Nothing was booked.");
		}
		return onDocument(context, document, () -> Receipts.accept(document, payment, separate));
	}

	/** Rejects the proposal of a receipt. */
	@ToolMethod(description = "Rejects the proposal read from a receipt (status Proposed): nothing is booked.",
		mode = ToolMode.EXTERNAL, group = ToolGroups.DATA_WRITE)
	public ToolResult rejectReceipt(ToolContext context, @P("The receipt's document.") TLObject document) {
		return onDocument(context, document, () -> Receipts.reject(document));
	}

	// Categorizing.

	/** Assigns a counter account. */
	@ToolMethod(description = "Categorizes open lines: balances each of the transactions with a counter posting on the"
		+ " account, e.g. an expense category. If the account is another own account holding the other half of a"
		+ " transfer, the two are merged instead. All or nothing. undo_assignment takes it back.",
		mode = ToolMode.DATA_WRITE, group = ToolGroups.DATA_WRITE)
	public ToolResult assignCounterAccount(ToolContext context,
			@P("The open transactions.") List<TLObject> transactions,
			@P("The counter account.") TLObject account,
			@P(value = "The kind the transactions get, a classifier of finanzen:TransactionKind such as Salary, Fee or"
				+ " Transfer. Leave it out to keep theirs.", required = false) String kind,
			@P(value = "A memo for the counter postings.", required = false) String memo,
			@P(value = "True to also create a rule that suggests this account for the counterparty of the first line from"
				+ " now on. Default false.", required = false) Boolean remember) {
		ToolResult denied = denied(context, transactions, "Transaction");
		if (denied != null) {
			return denied;
		}
		if (!isA(account, "Account")) {
			return wrongType(account, "Account");
		}
		TLObject kindClassifier = kind == null ? null : Fin.classifier("TransactionKind", kind);
		if (kind != null && kindClassifier == null) {
			return failure("'" + kind + "' is no classifier of finanzen:TransactionKind. Nothing was assigned.");
		}
		boolean rule = Boolean.TRUE.equals(remember);
		if (rule && !context.modelSecurity().canCreate(Fin.type("BookingRule"), null)) {
			return failure("Permission denied: your account may not create rules. Nothing was assigned.");
		}
		String refusal = Assignments.refusal(transactions, account, true);
		if (refusal != null) {
			return failure(refusal);
		}
		// Before the assignment: merging a transfer deletes the other transaction.
		TLObject created = rule ? Assignments.remember(transactions.get(0), account, kindClassifier) : null;
		Map<String, Object> result =
			rows(Assignments.assign(transactions, account, kindClassifier, memo, Assignments.MANUAL, null, true));
		if (created != null) {
			result.put("rule", created.tValueByName("name"));
		}
		return answer(result);
	}

	/** Takes over suggestions. */
	@ToolMethod(description = "Takes over the suggested counter accounts of the given open transactions as the inbox"
		+ " shows them; one without suggestion stays open. undo_assignment takes it back.",
		mode = ToolMode.DATA_WRITE, group = ToolGroups.DATA_WRITE)
	public ToolResult applySuggestions(ToolContext context, @P("The open transactions.") List<TLObject> transactions) {
		ToolResult denied = denied(context, transactions, "Transaction");
		return denied != null ? denied : answer(rows(Assignments.applySuggestions(transactions)));
	}

	/** Undoes assignments. */
	@ToolMethod(description = "Takes back what categorizing did to the transactions: counter postings of an assignment"
		+ " are removed, merged transfers are separated. Postings from documents or entered by hand stay.",
		mode = ToolMode.DATA_WRITE, group = ToolGroups.DATA_WRITE)
	public ToolResult undoAssignment(ToolContext context, @P("The transactions.") List<TLObject> transactions) {
		ToolResult denied = denied(context, transactions, "Transaction");
		return denied != null ? denied : answer(rows(Assignments.undo(transactions)));
	}

	// Common.

	/** The importer of the application; a test replaces it. */
	protected DocumentImporter importer() {
		return new DocumentImporter();
	}

	private static ToolResult onDocument(ToolContext context, TLObject document, Runnable change) {
		ToolResult denied = denied(context, document == null ? List.of() : List.of(document), "Document");
		return denied != null ? denied : refusable(() -> {
			change.run();
			return answer(Answers.document(document));
		});
	}

	/** A refusal of the application is the answer of a call that has no transaction to roll back. */
	private static ToolResult refusable(Supplier<ToolResult> change) {
		try {
			return change.get();
		} catch (TopLogicException ex) {
			return failure(ex.getMessage());
		}
	}

	/** Why the objects cannot be changed, <code>null</code> if they can. */
	private static ToolResult denied(ToolContext context, List<TLObject> objects, String type) {
		if (objects == null || objects.isEmpty()) {
			return failure("No object was named. Nothing was changed.");
		}
		for (TLObject object : objects) {
			if (!isA(object, type)) {
				return wrongType(object, type);
			}
			if (!context.modelSecurity().canWrite(object)) {
				return failure("Permission denied: your account may not change '" + Answers.id(object)
					+ "'. Nothing was changed.");
			}
		}
		return null;
	}

	private static Map<String, Object> rows(List<TLObject> transactions) {
		List<Object> rows = new ArrayList<>();
		for (TLObject transaction : transactions) {
			rows.add(Answers.transaction(transaction));
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("changed", Integer.valueOf(rows.size()));
		result.put("transactions", rows);
		return result;
	}

	private static boolean contains(TLObject line, String text) {
		if (text == null || text.isBlank()) {
			return true;
		}
		String all = Transactions.counterparty(line) + "\n" + Transactions.purpose(line) + "\n"
			+ Fin.text(line, "description");
		return all.toLowerCase().contains(text.trim().toLowerCase());
	}

	private static List<TLObject> page(List<TLObject> all, Integer offset, Integer limit) {
		int from = Math.min(all.size(), offset == null ? 0 : Math.max(0, offset.intValue()));
		int size = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, limit.intValue()));
		return all.subList(from, Math.min(all.size(), from + size));
	}

	private static boolean isA(TLObject object, String type) {
		return object != null && TLModelUtil.isCompatibleInstance(Fin.type(type), object);
	}

	private static ToolResult wrongType(TLObject object, String type) {
		return failure("'" + Answers.id(object) + "' is no " + Fin.MODULE + ":" + type + ". Nothing was changed.");
	}

	private static ToolResult answer(Map<String, Object> result) {
		return ToolResult.of(JSON.toString(result));
	}

	private static ToolResult failure(String message) {
		return ToolResult.failure(message);
	}
}
