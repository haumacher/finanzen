/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.receipt;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.top_logic.basic.Logger;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.util.ResKey;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;
import com.top_logic.util.Resources;
import com.top_logic.util.error.TopLogicException;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.assign.Suggestions;
import haumacher.de.finanzen.importer.BookingStep;
import haumacher.de.finanzen.importer.FieldsJson;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.ledger.Transactions;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.CheckResult;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedTransaction;
import haumacher.de.finanzen.receipt.ReceiptMatching.Decision;
import haumacher.de.finanzen.receipt.ReceiptMatching.Payment;
import haumacher.de.finanzen.receipt.ReceiptReader.Identifier;
import haumacher.de.finanzen.receipt.ReceiptReader.KnownAccount;

/**
 * Receipts no parser script fits: the assistant reads, deterministic code proposes, the user
 * confirms, and the generic booking step books.
 *
 * <ol>
 * <li><b>Reading</b> ({@link #propose}): the {@link ReceiptReader} gets the file and the accounts a
 * receipt may belong to and answers with the {@link ReceiptFacts}. It books nothing. If it does not
 * answer, the document is <code>Failed</code> with its reason.</li>
 * <li><b>The proposal</b> is stored at the document: the facts (<code>extractedJson</code> and the
 * <code>receipt…</code> attributes, which the user may correct), the account
 * (<code>Document.account</code>), the payment it completes (<code>proposedPayment</code>) or the
 * payments that fit equally well (<code>paymentCandidates</code>). The document is
 * <code>Proposed</code>, its <code>parseError</code> states the proposal in one line for the inbox,
 * and <b>nothing is booked</b>: a free-form receipt has no balance check as a safety net.</li>
 * <li><b>Accepting</b> ({@link #accept}) books the proposal with the {@link BookingStep}, as the
 * result of a parser script: one transaction with one posting of the total on the account of the
 * document, stating the receipt as its source. If the proposal names a payment, that posting then
 * moves into the transaction of the payment ({@link Assignments#merge}), marked
 * <code>assignedBy = Receipt</code>, and the receipt is attached to it: the payment is balanced.
 * Without a payment the transaction stays as it is - one-sided on the account of the receipt, an
 * open case of the inbox with the receipt attached. When the statement brings the payment, assigning
 * the account of the receipt to it as counter account merges the two ({@link Assignments#partner}
 * knows the posting of a receipt and applies the window of a payment).</li>
 * <li><b>Rejecting</b> ({@link #reject}) books nothing; the document is <code>Rejected</code>.</li>
 * </ol>
 *
 * <p>
 * <b>The account of a receipt</b>: the account one of whose user-defined identifiers
 * (<code>IdentifierKind.Custom</code>, valid at the date of the receipt) the receipt names. If it
 * names none, the account the document already belongs to stays; else the account the assistant
 * suggested by its name, if exactly one account has that name. If the receipt names identifiers of
 * several accounts, or nothing leads to an account, the proposal has none and cannot be accepted
 * before the user chose it. An account bound to an instrument is never proposed.
 * </p>
 *
 * <p>
 * <b>The payment of a receipt</b> is looked for among the open cases only
 * ({@link Transactions#unbalanced()}), by the rules of {@link ReceiptMatching}.
 * </p>
 *
 * <p>
 * The methods that change data open their own transactions and must not be called inside another
 * one.
 * </p>
 */
public final class Receipts {

	/** The document type of a document the assistant read; no parser script has it. */
	public static final String DOCUMENT_TYPE = "Receipt:Assistant";

	/** Prefix of the row key of the posting of a receipt, followed by the content hash of its document. */
	public static final String ROW_KEY_PREFIX = "receipt:";

	/** The <code>finanzen:Assignment</code> marking the posting of a receipt that completed a payment. */
	public static final String ASSIGNED_BY = "Receipt";

	/** The identifier kind the user defines. */
	public static final String CUSTOM = "Custom";

	private static final String PREFIX = "finanzen.receipt.";

	/** How the engine reports a refused request, with the kind of the refusal. */
	private static final Pattern AI_FAILURE = Pattern.compile("AI request failed \\((\\w+)\\)");

	private final ReceiptReader _reader;

	/**
	 * Creates the {@link Receipts} of the application: the language model reads.
	 */
	public Receipts() {
		this(new AiReceiptReader());
	}

	/**
	 * Creates a {@link Receipts}.
	 *
	 * @param reader
	 *        Who reads a receipt.
	 */
	public Receipts(ReceiptReader reader) {
		_reader = reader;
	}

	/** Whether the user marked the document as a receipt: no parser script is tried on it. */
	public static boolean marked(TLObject document) {
		return document.tValueByName("category") == Fin.classifier("DocumentCategory", "Receipt");
	}

	/** Whether the assistant read the document (its last import was no parser script). */
	public static boolean read(TLObject document) {
		return DOCUMENT_TYPE.equals(Fin.text(document, "documentType"));
	}

	/** Whether the document has a proposal the user has not decided yet. */
	public static boolean proposed(TLObject document) {
		return document.tValueByName("parseStatus") == Fin.classifier("ParseStatus", "Proposed");
	}

	/** Whether the proposal for the document was accepted and booked. */
	public static boolean booked(TLObject document) {
		return read(document) && document.tValueByName("parseStatus") == Fin.classifier("ParseStatus", "Parsed");
	}

	// Reading and proposing.

	/**
	 * Lets the assistant read the document and stores the proposal, see {@link Receipts}. Nothing is
	 * booked. An earlier proposal of the document is replaced.
	 *
	 * @param document
	 *        The <code>finanzen:Document</code>.
	 * @param noParser
	 *        Why no parser script took the document, as the first lines of the reason if the
	 *        assistant does not read it either; <code>null</code> for a document marked as receipt.
	 */
	public void propose(TLObject document, String noParser) {
		String lead = noParser == null ? "" : noParser + "\n";
		BinaryData file = (BinaryData) document.tValueByName("originalFile");
		if (file == null) {
			fail(document, lead + "The document has no file.");
			return;
		}
		ReceiptReader.Reading reading;
		ReceiptFacts facts;
		try {
			reading = _reader.read(file, knownAccounts());
			facts = ReceiptFacts.parse(reading.answer());
			if (facts.problem() != null && facts.total() == null) {
				throw new ReceiptReadException(facts.problem());
			}
		} catch (ReceiptReadException ex) {
			fail(document, lead + notRead(ex.getMessage()));
			return;
		} catch (RuntimeException ex) {
			Logger.error("Reading the receipt '" + document.tValueByName("fileName") + "' failed.", ex, Receipts.class);
			fail(document, lead + notRead(text("ai.internal", "An internal error occurred, see the log of the application.")));
			return;
		}

		// Decided on the committed books, before this transaction changes anything.
		Proposal proposal = decide(document, facts);
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document.tUpdateByName("documentType", DOCUMENT_TYPE);
			document.tUpdateByName("parserVersion", reading.reader());
			document.tUpdateByName("extractedJson", FieldsJson.toJson(facts.fields()));
			document.tUpdateByName("receiptDate", Fin.date(facts.date()));
			document.tUpdateByName("receiptTotal", proposal.total());
			document.tUpdateByName("receiptCounterparty", facts.counterparty());
			document.tUpdateByName("receiptPurpose", facts.purpose());
			document.tUpdateByName("receiptNumber", facts.invoiceNumber());
			document.tUpdateByName("account", proposal.account());
			document.tUpdateByName("proposedPayment", proposal.payment());
			document.tUpdateByName("paymentCandidates", proposal.candidates());
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Proposed"));
			document.tUpdateByName("parseError", summary(document));
			document.tUpdateByName("importNote", proposal.notes().isEmpty() ? null : String.join("\n", proposal.notes()));
			tx.commit();
		}
	}

	/**
	 * Why the assistant did not read a document, as the user reads it: a technical answer of the AI
	 * provider is replaced by what it means (the answer itself is in the log), any other reason is
	 * shown as it is.
	 */
	static String notRead(String reason) {
		Matcher failure = AI_FAILURE.matcher(reason);
		String cause = reason;
		if (failure.find()) {
			cause = switch (failure.group(1)) {
				case "INVALID_REQUEST" -> text("ai.refused",
					"The AI service did not take the file; the configured model probably reads no PDF files or pictures.");
				case "AUTHENTICATION" -> text("ai.authentication", "The access to the AI service is not set up.");
				default -> text("ai.failed", "The AI service did not answer. Try again later.");
			};
		}
		return text("notRead", "The assistant could not read it either: {0}").replace("{0}", cause);
	}

	/** What is proposed for a receipt. */
	private record Proposal(Double total, TLObject account, TLObject payment, List<TLObject> candidates,
			List<String> notes) {
		// Pure data.
	}

	private static Proposal decide(TLObject document, ReceiptFacts facts) {
		List<String> notes = new ArrayList<>();
		Double total = null;
		if (facts.total() != null) {
			if (facts.currency() == null || "EUR".equals(facts.currency())) {
				total = Double.valueOf(facts.total().setScale(2, RoundingMode.HALF_UP).doubleValue());
			} else {
				notes.add("The receipt states its total in " + facts.currency() + " (" + facts.total().toPlainString()
					+ "): enter the amount in EUR as receipt total before accepting.");
			}
		}
		TLObject account = account(document, facts, notes);

		TLObject payment = null;
		List<TLObject> candidates = new ArrayList<>();
		if (total != null && facts.date() != null) {
			List<TLObject> open = openPayments(account);
			List<Payment> payments = new ArrayList<>();
			for (TLObject transaction : open) {
				payments.add(payment(transaction));
			}
			Decision decision = ReceiptMatching.payment(facts.date(), total.doubleValue(), facts.counterparty(),
				facts.invoiceNumber(), payments);
			if (decision.matched()) {
				payment = open.get(decision.match());
				if (!decision.byText()) {
					notes.add("The proposed payment fits by amount and date only: its texts do not name the issuer or the"
						+ " number of the receipt.");
				}
			} else if (decision.ambiguous()) {
				for (Integer index : decision.candidates()) {
					candidates.add(open.get(index.intValue()));
				}
				notes.add(candidates.size() + " open payments fit the receipt equally well, so none is proposed: "
					+ String.join("; ", candidates.stream().map(Receipts::describePayment).toList())
					+ ". Choose the payment in the tab \"Receipt proposal\", or accept the proposal as a new booking.");
			} else {
				notes.add("No open payment over " + money(-total.doubleValue()) + " within " + ReceiptMatching.DAYS_BEFORE
					+ " days before and " + ReceiptMatching.DAYS_AFTER + " days after " + facts.date()
					+ " was found: accepting books a new one-sided transaction.");
			}
		}
		return new Proposal(total, account, payment, candidates, notes);
	}

	/** The account of a receipt, see {@link Receipts}; with the notes saying how it was found. */
	private static TLObject account(TLObject document, ReceiptFacts facts, List<String> notes) {
		List<TLObject> accounts = new ArrayList<>();
		List<List<String>> identifiers = new ArrayList<>();
		for (TLObject account : Fin.all("Account")) {
			if (account.tValueByName("instrument") != null) {
				continue;
			}
			List<String> values = new ArrayList<>();
			for (TLObject identifier : custom(account)) {
				if (valid(identifier, facts.date())) {
					values.add(Fin.text(identifier, "value"));
				}
			}
			accounts.add(account);
			identifiers.add(values);
		}
		TLObject current = (TLObject) document.tValueByName("account");
		List<Integer> named = ReceiptMatching.accounts(facts.identifiers(), identifiers);
		if (named.size() == 1) {
			TLObject account = accounts.get(named.get(0).intValue());
			notes.add("The receipt names an identifier of the account " + label(account) + " ("
				+ String.join(", ", describe(custom(account))) + ").");
			if (current != null && current != account) {
				notes.add("The document belonged to the account " + label(current) + " before; the identifier decides.");
			}
			return account;
		}
		if (named.size() > 1) {
			List<String> labels = new ArrayList<>();
			for (Integer index : named) {
				labels.add(label(accounts.get(index.intValue())));
			}
			notes.add("The receipt names identifiers of " + named.size() + " accounts (" + String.join(", ", labels)
				+ "): choose the account of the document before accepting.");
			return current;
		}
		if (current != null) {
			notes.add("The receipt names no identifier of an account; the account " + label(current)
				+ " the document belongs to was kept.");
			return current;
		}
		if (facts.suggestedAccount() != null) {
			List<TLObject> byName = new ArrayList<>();
			for (TLObject account : accounts) {
				String name = Fin.text(account, "name");
				if (name != null && name.equalsIgnoreCase(facts.suggestedAccount())) {
					byName.add(account);
				}
			}
			if (byName.size() == 1) {
				notes.add("The receipt names no identifier of an account; the account " + label(byName.get(0))
					+ " is a suggestion of the assistant. Check it before accepting.");
				return byName.get(0);
			}
		}
		notes.add("The receipt names no identifier of an account and no account could be proposed: choose the account"
			+ " of the document before accepting.");
		return null;
	}

	/** The identifiers of an account of a kind the user defined. */
	private static List<TLObject> custom(TLObject account) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject identifier : Fin.list(account, "identifiers")) {
			TLClassifier kind = (TLClassifier) identifier.tValueByName("kind");
			if (kind != null && CUSTOM.equals(kind.getName()) && Fin.text(identifier, "value") != null) {
				result.add(identifier);
			}
		}
		return result;
	}

	private static boolean valid(TLObject identifier, LocalDate day) {
		if (day == null) {
			return true;
		}
		LocalDate from = Fin.day((Date) identifier.tValueByName("validFrom"));
		LocalDate until = Fin.day((Date) identifier.tValueByName("validUntil"));
		return (from == null || !day.isBefore(from)) && (until == null || !day.isAfter(until));
	}

	private static List<String> describe(List<TLObject> identifiers) {
		List<String> result = new ArrayList<>();
		for (TLObject identifier : identifiers) {
			String kind = Fin.text(identifier, "kindName");
			result.add((kind == null ? "" : kind + " ") + Fin.text(identifier, "value"));
		}
		return result;
	}

	/**
	 * The accounts the reader is told about: the accounts of income and expense, and every other
	 * account with an identifier the user defined; never the position of a security. Identifiers
	 * a bank assigned (IBAN, account and depot numbers) are not handed out: they do not say what a
	 * receipt is for.
	 */
	static List<KnownAccount> knownAccounts() {
		List<KnownAccount> result = new ArrayList<>();
		for (TLObject account : Fin.all("Account")) {
			String name = Fin.text(account, "name");
			TLClassifier type = (TLClassifier) account.tValueByName("accountType");
			if (account.tValueByName("instrument") != null || name == null || type == null) {
				continue;
			}
			List<Identifier> identifiers = new ArrayList<>();
			for (TLObject identifier : custom(account)) {
				identifiers.add(new Identifier(Fin.text(identifier, "kindName"), Fin.text(identifier, "value")));
			}
			boolean category = "Expense".equals(type.getName()) || "Income".equals(type.getName());
			if (category || !identifiers.isEmpty()) {
				result.add(new KnownAccount(name, type.getName(), identifiers));
			}
		}
		result.sort(Comparator.comparing(KnownAccount::name));
		return result;
	}

	/**
	 * The open one-sided transactions that can be the payment of a receipt on the given account:
	 * the open cases whose line is on another account and is no receipt itself, by their day.
	 */
	private static List<TLObject> openPayments(TLObject account) {
		List<TLObject> result = new ArrayList<>();
		for (TLObject transaction : Transactions.unbalanced()) {
			if (!Suggestions.open(transaction)) {
				continue;
			}
			TLObject line = Suggestions.line(transaction);
			if (line == null || line.tValueByName("account") == account || receiptLine(line)) {
				continue;
			}
			result.add(transaction);
		}
		result.sort(Comparator.comparing(transaction -> (Date) transaction.tValueByName("executedAt"),
			Comparator.nullsLast(Comparator.naturalOrder())));
		return result;
	}

	private static boolean receiptLine(TLObject posting) {
		for (String key : PostingSources.keys(posting)) {
			if (key.startsWith(ROW_KEY_PREFIX)) {
				return true;
			}
		}
		return false;
	}

	private static Payment payment(TLObject transaction) {
		Double open = Transactions.openAmount(transaction);
		String purpose = Transactions.purpose(transaction);
		String description = Fin.text(transaction, "description");
		String text = purpose == null ? description : description == null ? purpose : purpose + " " + description;
		return new Payment(Assignments.days(transaction), open == null ? 0 : open.doubleValue(),
			Transactions.counterparty(transaction), text);
	}

	/** The proposal of a document in one line, for the inbox. */
	private static String summary(TLObject document) {
		LocalDate date = Fin.day((Date) document.tValueByName("receiptDate"));
		Double total = (Double) document.tValueByName("receiptTotal");
		TLObject account = (TLObject) document.tValueByName("account");
		TLObject payment = (TLObject) document.tValueByName("proposedPayment");
		int candidates = Fin.list(document, "paymentCandidates").size();
		String issuer = Fin.text(document, "receiptCounterparty");
		String purpose = Fin.text(document, "receiptPurpose");

		StringBuilder text = new StringBuilder("Proposal of the assistant, nothing is booked yet: ");
		text.append(total == null ? "no total in EUR" : money(total.doubleValue()));
		text.append(date == null ? ", no date" : " of " + date);
		if (issuer != null) {
			text.append(" from \"").append(issuer).append('"');
		}
		if (purpose != null) {
			text.append(" (").append(purpose).append(')');
		}
		text.append(account == null ? "; no account yet" : " on the account " + label(account));
		if (payment != null) {
			text.append("; completes the open payment ").append(describePayment(payment));
		} else if (candidates > 0) {
			text.append("; ").append(candidates).append(" open payments fit equally well, none is proposed");
		} else {
			text.append("; as a new one-sided transaction, no open payment fits");
		}
		text.append(". Accept or reject it on the page of the document.");
		return text.toString();
	}

	private static String describePayment(TLObject transaction) {
		TLObject line = Suggestions.line(transaction);
		TLObject account = line == null ? null : (TLObject) line.tValueByName("account");
		String counterparty = Transactions.counterparty(transaction);
		return "of " + Fin.day((Date) transaction.tValueByName("executedAt"))
			+ (account == null ? "" : " on " + label(account)) + (counterparty == null ? "" : " (\"" + counterparty + "\")");
	}

	// Deciding.

	/**
	 * Why the proposal of the document cannot be accepted.
	 *
	 * @param payment
	 *        The payment to complete, <code>null</code> for the proposed one.
	 * @param asNew
	 *        Whether to book a new transaction whatever payments fit.
	 * @return The reason in the language of the user, <code>null</code> if nothing speaks against
	 *         accepting.
	 */
	public static String refusal(TLObject document, TLObject payment, boolean asNew) {
		if (document == null || !proposed(document) || !read(document)) {
			return text("noProposal", "The document has no open proposal: nothing was booked.");
		}
		TLObject account = (TLObject) document.tValueByName("account");
		if (account == null) {
			return text("noAccount",
				"The proposal names no account. Choose the account the receipt belongs to in the field \"Account\" of the document, then accept. Nothing was booked.");
		}
		if (account.tValueByName("instrument") != null) {
			return text("position",
				"{0} is the position of a security; a receipt cannot be booked there. Choose another account. Nothing was booked.",
				label(account));
		}
		if (document.tValueByName("receiptDate") == null) {
			return text("noDate", "The proposal states no date. Enter the receipt date, then accept. Nothing was booked.");
		}
		Double total = (Double) document.tValueByName("receiptTotal");
		if (total == null || Math.abs(total.doubleValue()) < ReceiptMatching.TOLERANCE) {
			return text("noTotal",
				"The proposal states no total in EUR. Enter the receipt total, then accept. Nothing was booked.");
		}
		if (asNew) {
			return null;
		}
		TLObject target = payment != null ? payment : (TLObject) document.tValueByName("proposedPayment");
		if (target == null) {
			if (!Fin.list(document, "paymentCandidates").isEmpty()) {
				return text("chooseOne",
					"Several open payments fit the receipt equally well. Choose the payment in the tab \"Receipt proposal\", or accept the proposal as a new booking. Nothing was booked.");
			}
			return null;
		}
		if (!Suggestions.open(target)) {
			return text("notOpen",
				"The payment is not open any more. Let the assistant read the document again, or accept the proposal as a new booking. Nothing was booked.");
		}
		Double open = Transactions.openAmount(target);
		if (open == null || Math.abs(open.doubleValue() + total.doubleValue()) >= ReceiptMatching.TOLERANCE) {
			return text("otherAmount",
				"The open amount of the payment ({0}) is not the total of the receipt ({1}). Nothing was booked.",
				open == null ? "0.00" : money(open.doubleValue()), money(total.doubleValue()));
		}
		TLObject line = Suggestions.line(target);
		if (line != null && line.tValueByName("account") == account) {
			return text("sameAccount",
				"The payment is on the account {0} itself; a posting on the same account balances nothing. Nothing was booked.",
				label(account));
		}
		return null;
	}

	/**
	 * Accepts the proposal of the document and books it, see {@link Receipts}.
	 *
	 * @param payment
	 *        The open transaction to complete, <code>null</code> for the proposed one.
	 * @param asNew
	 *        Whether to book a new transaction whatever payments fit.
	 * @throws TopLogicException
	 *         With the reason of {@link #refusal}, if the proposal cannot be accepted; nothing is
	 *         booked then and the proposal stays.
	 */
	public static void accept(TLObject document, TLObject payment, boolean asNew) {
		String refusal = refusal(document, payment, asNew);
		if (refusal != null) {
			throw new TopLogicException(ResKey.text(refusal));
		}
		TLObject target = asNew ? null : payment != null ? payment : (TLObject) document.tValueByName("proposedPayment");
		TLObject account = (TLObject) document.tValueByName("account");
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			// The facts the assistant read stay the audit trail; the step would store the fields of
			// its result instead.
			Object extracted = document.tValueByName("extractedJson");
			new BookingStep(document, result(document)).withoutRules().run();
			document.tUpdateByName("extractedJson", extracted);
			if (document.tValueByName("parseStatus") != Fin.classifier("ParseStatus", "Parsed")) {
				throw new TopLogicException(ResKey.text(text("notBooked",
					"The proposal could not be booked, nothing was booked: {0}", Fin.text(document, "parseError"))));
			}
			List<TLObject> booked = PostingSources.transactionsOf(document);
			if (booked.size() != 1) {
				throw new TopLogicException(ResKey.text(text("notBooked",
					"The proposal could not be booked, nothing was booked: {0}", booked.size() + " transactions")));
			}
			TLObject receipt = booked.get(0);
			receipt.tUpdateByName("attachedDocuments", new ArrayList<>(List.of(document)));
			String note;
			if (target != null) {
				String described = describePayment(target);
				Assignments.merge(target, receipt, ASSIGNED_BY);
				BalanceStatusRule.update(target);
				if (!BalanceStatusRule.balanced(target)) {
					throw new TopLogicException(ResKey.text(text("notBalanced",
						"The payment could not be balanced with the receipt. Nothing was booked.")));
				}
				note = "The accepted proposal completed the payment " + described + " with a posting on " + label(account)
					+ " and attached the receipt. \"Undo assignment\" in the journal separates the two again.";
			} else {
				note = "The accepted proposal was booked as a new one-sided transaction on " + label(account)
					+ " with the receipt attached. It stays an open case until its payment is booked: choose "
					+ label(account) + " as counter account of the payment then, and the two are merged (a payment of up to "
					+ ReceiptMatching.DAYS_BEFORE + " days before and " + ReceiptMatching.DAYS_AFTER
					+ " days after the receipt date).";
			}
			document.tUpdateByName("proposedPayment", target);
			document.tUpdateByName("paymentCandidates", new ArrayList<>());
			document.tUpdateByName("importNote", note);
			tx.commit();
		}
	}

	/**
	 * Rejects the proposal of the document: nothing is booked, the document is
	 * <code>Rejected</code>.
	 *
	 * @throws TopLogicException
	 *         If the document has no open proposal.
	 */
	public static void reject(TLObject document) {
		if (document == null || !proposed(document)) {
			throw new TopLogicException(
				ResKey.text(text("noProposal", "The document has no open proposal: nothing was booked.")));
		}
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Rejected"));
			document.tUpdateByName("parseError", null);
			document.tUpdateByName("proposedPayment", null);
			document.tUpdateByName("paymentCandidates", new ArrayList<>());
			document.tUpdateByName("importNote", "The proposal of the assistant was rejected: nothing was booked."
				+ " \"Import / re-parse\" lets the assistant read the document again.");
			tx.commit();
		}
	}

	/**
	 * Forgets the proposal of a document a parser script fits by now.
	 */
	public static void clear(TLObject document) {
		for (String attribute : new String[] { "receiptDate", "receiptTotal", "receiptCounterparty", "receiptPurpose",
			"receiptNumber", "proposedPayment" }) {
			document.tUpdateByName(attribute, null);
		}
		document.tUpdateByName("paymentCandidates", new ArrayList<>());
	}

	/**
	 * The proposal of a document in the fixed result structure of a parser script: one transaction,
	 * one-sided by design, with the total on the account of the document.
	 */
	static ParseResult result(TLObject document) {
		LocalDate date = Fin.day((Date) document.tValueByName("receiptDate"));
		Double total = (Double) document.tValueByName("receiptTotal");
		boolean stated = total != null && Math.abs(total.doubleValue()) >= ReceiptMatching.TOLERANCE;
		List<CheckResult> checks = List.of(
			new CheckResult("receipt-date", date != null, "The proposal states no date."),
			new CheckResult("receipt-total", stated, "The proposal states no total in EUR."));

		List<ProposedTransaction> transactions = new ArrayList<>();
		if (date != null && stated) {
			BigDecimal amount = BigDecimal.valueOf(total.doubleValue()).setScale(2, RoundingMode.HALF_UP);
			String issuer = Fin.text(document, "receiptCounterparty");
			String purpose = Fin.text(document, "receiptPurpose");
			Map<String, Object> stating = new LinkedHashMap<>();
			put(stating, "counterparty", issuer);
			put(stating, "purpose", purpose);
			put(stating, "invoiceNumber", Fin.text(document, "receiptNumber"));
			ProposedPosting posting = new ProposedPosting(new AccountRef.DocumentAccount(), amount, amount, null,
				ROW_KEY_PREFIX + document.tValueByName("contentHash"), Integer.valueOf(1), stating);
			String title = issuer == null ? purpose : purpose == null ? issuer : issuer + ": " + purpose;
			transactions.add(new ProposedTransaction(date, null, title, List.of(posting), true));
		}
		return new ParseResult(DOCUMENT_TYPE, Fin.text(document, "parserVersion"), Map.of(), transactions, List.of(),
			checks);
	}

	private static void put(Map<String, Object> map, String key, Object value) {
		if (value != null) {
			map.put(key, value);
		}
	}

	private static void fail(TLObject document, String reason) {
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Failed"));
			document.tUpdateByName("parseError", reason);
			document.tUpdateByName("importNote", null);
			tx.commit();
		}
	}

	private static String label(TLObject account) {
		return "\"" + account.tValueByName("name") + "\"";
	}

	private static String money(double amount) {
		return BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP).toPlainString() + " EUR";
	}

	/** The text of a resource key of the application in the language of the user, with its arguments. */
	private static String text(String key, String fallback, Object... arguments) {
		String result =
			Resources.getInstance().getString(ResKey.fallback(ResKey.legacy(PREFIX + key), ResKey.text(fallback)));
		for (int n = 0; n < arguments.length; n++) {
			result = result.replace("{" + n + "}", String.valueOf(arguments[n]));
		}
		return result;
	}
}
