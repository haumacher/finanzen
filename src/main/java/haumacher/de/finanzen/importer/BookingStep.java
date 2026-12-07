/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import com.top_logic.basic.util.ResKey;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;
import com.top_logic.util.Resources;

import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.parser.result.AccountRef;
import haumacher.de.finanzen.parser.result.CheckResult;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedPosting;
import haumacher.de.finanzen.parser.result.ProposedSnapshot;
import haumacher.de.finanzen.parser.result.ProposedSnapshotPosition;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * The generic booking step: books the result of a parser script for one document, or records why
 * it is not booked.
 *
 * <p>
 * The step runs inside the transaction of its caller ({@link DocumentImporter#book}) and is all or
 * nothing per document. It works in three phases, and only the last one writes bookkeeping data:
 * </p>
 *
 * <ol>
 * <li><b>Checks</b>: a failed named check of the script, or a proposed transaction with two or more
 * postings whose values do not sum up to exactly 0, makes the document <code>Inconsistent</code>.
 * A proposed transaction with exactly one posting is one-sided by design (a row of an account
 * statement) and is booked.</li>
 * <li><b>Resolution</b>: every account reference is looked up. A bank account (IBAN) or depot that
 * no account carries as identifier, or that several accounts carry, stops the line: the document is
 * <code>Failed</code> and the reason names the identifier to create.</li>
 * <li><b>Booking</b>: the previous result of the document is removed, instruments, depot position
 * accounts and category accounts that do not exist yet are created, the transactions with their
 * postings and the snapshots with their positions are created, and the snapshots are reconciled
 * with the books. A difference keeps the bookings and the snapshot, but makes the document
 * <code>Inconsistent</code>.</li>
 * </ol>
 *
 * <p>
 * The reasons stored in <code>Document#parseError</code> are technical English texts, one reason per
 * line.
 * </p>
 */
public class BookingStep {

	/**
	 * The difference in shares up to which the booked quantity of a position and the quantity of a
	 * snapshot are the same.
	 */
	public static final double QUANTITY_TOLERANCE = 0.00001;

	/**
	 * The categories whose account is created with the type <code>Income</code>; the account of
	 * every other category is created as <code>Expense</code>.
	 */
	public static final Set<String> INCOME_CATEGORIES = Set.of("income", "interest", "dividend", "distribution");

	/** Prefix of the resource keys naming the account created for a category. */
	public static final String CATEGORY_NAME_PREFIX = "finanzen.import.category.";

	private static final String IBAN = "IBAN";

	private static final String DEPOT_NUMBER = "DepotNumber";

	private static final String CATEGORY = "Category";

	private final TLObject _document;

	private final ParseResult _result;

	private final Function<ProposedTransaction, String> _rowKey;

	/** The accounts by kind of identifier and normalized value. */
	private final Map<String, List<TLObject>> _accountsByIdentifier = new HashMap<>();

	/** The sub-accounts by their parent. */
	private final Map<TLObject, List<TLObject>> _children = new HashMap<>();

	private final Map<String, TLObject> _instrumentsByIsin = new HashMap<>();

	/** The transactions that have a row key, by that key; filled when first needed. */
	private Map<String, List<TLObject>> _transactionsByRowKey;

	private final Set<String> _stops = new LinkedHashSet<>();

	/**
	 * Creates a {@link BookingStep}.
	 *
	 * @param document
	 *        The <code>finanzen:Document</code> the result was parsed from.
	 * @param result
	 *        What the parser script extracted.
	 * @param rowKey
	 *        The row key of a proposed transaction (the hash of a row of an account statement),
	 *        <code>null</code> for a transaction without one.
	 */
	public BookingStep(TLObject document, ParseResult result, Function<ProposedTransaction, String> rowKey) {
		_document = document;
		_result = result;
		_rowKey = rowKey;
	}

	/**
	 * Books the result or records the reason in the document. Must be called in a transaction.
	 */
	public void run() {
		_document.tUpdateByName("documentType", _result.documentType());
		_document.tUpdateByName("parserVersion", _result.parserVersion());
		_document.tUpdateByName("extractedJson", FieldsJson.toJson(_result.fields()));

		List<String> contradictions = contradictions();
		if (!contradictions.isEmpty()) {
			notBooked("Inconsistent", contradictions);
			return;
		}

		loadBooks();
		resolveAll();
		if (!_stops.isEmpty()) {
			notBooked("Failed", new ArrayList<>(_stops));
			return;
		}

		removePreviousResult();
		for (ProposedTransaction transaction : _result.transactions()) {
			book(transaction);
		}
		List<String> differences = new ArrayList<>();
		for (ProposedSnapshot snapshot : _result.snapshots()) {
			differences.addAll(book(snapshot));
		}

		if (differences.isEmpty()) {
			status("Parsed", null);
		} else {
			status("Inconsistent", String.join("\n", differences));
		}
	}

	private void notBooked(String status, List<String> reasons) {
		List<String> lines = new ArrayList<>(reasons);
		int transactions = previousTransactions().size();
		int snapshots = previousSnapshots().size();
		if (transactions + snapshots > 0) {
			lines.add("The result of the previous import was kept: " + transactions + " transaction(s), " + snapshots
				+ " snapshot(s).");
		}
		status(status, String.join("\n", lines));
	}

	private void status(String status, String reason) {
		_document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", status));
		_document.tUpdateByName("parseError", reason);
	}

	// Phase 1: checks.

	private List<String> contradictions() {
		List<String> result = new ArrayList<>();
		for (CheckResult check : _result.failedChecks()) {
			result.add("Check failed: " + check.name() + (check.message() == null ? "" : ": " + check.message()));
		}
		int index = 1;
		for (ProposedTransaction transaction : _result.transactions()) {
			if (transaction.postings().size() >= 2 && !transaction.balanced()) {
				result.add("Transaction " + index + describe(transaction) + " is not balanced: the values of its "
					+ transaction.postings().size() + " postings sum up to " + transaction.valueSum().toPlainString()
					+ " instead of 0.");
			}
			index++;
		}
		return result;
	}

	private static String describe(ProposedTransaction transaction) {
		return transaction.description() == null ? "" : " (" + transaction.description() + ")";
	}

	// Phase 2: resolution.

	private void loadBooks() {
		for (TLObject account : Fin.all("Account")) {
			index(account);
		}
		for (TLObject instrument : Fin.all("Instrument")) {
			String isin = Fin.text(instrument, "isin");
			if (isin != null) {
				_instrumentsByIsin.putIfAbsent(normalizeIsin(isin), instrument);
			}
		}
	}

	private void index(TLObject account) {
		for (TLObject identifier : Fin.list(account, "identifiers")) {
			TLClassifier kind = (TLClassifier) identifier.tValueByName("kind");
			String value = Fin.text(identifier, "value");
			if (kind == null || value == null) {
				continue;
			}
			List<TLObject> accounts =
				_accountsByIdentifier.computeIfAbsent(key(kind.getName(), value), x -> new ArrayList<>());
			if (!accounts.contains(account)) {
				accounts.add(account);
			}
		}
		TLObject parent = (TLObject) account.tValueByName("parent");
		if (parent != null) {
			_children.computeIfAbsent(parent, x -> new ArrayList<>()).add(account);
		}
	}

	private static String key(String kind, String value) {
		return kind + ":" + normalize(kind, value);
	}

	/**
	 * The form in which identifiers are compared: an IBAN without white space in upper case, a depot
	 * number without white space, a category key trimmed.
	 */
	static String normalize(String kind, String value) {
		return switch (kind) {
			case IBAN -> value.replaceAll("\\s+", "").toUpperCase();
			case CATEGORY -> value.trim();
			default -> value.replaceAll("\\s+", "");
		};
	}

	private static String normalizeIsin(String isin) {
		return isin.replaceAll("\\s+", "").toUpperCase();
	}

	private void resolveAll() {
		for (ProposedTransaction transaction : _result.transactions()) {
			for (ProposedPosting posting : transaction.postings()) {
				check(posting.account());
			}
		}
		for (ProposedSnapshot snapshot : _result.snapshots()) {
			if (snapshot.account() instanceof AccountRef.Category) {
				_stops.add("A snapshot must name a bank account (IBAN), a depot or a depot position, found: "
					+ snapshot.account() + ".");
			} else {
				check(snapshot.account());
			}
		}
	}

	/** Records a stop, if the given reference cannot be resolved or created without doubt. */
	private void check(AccountRef ref) {
		if (ref instanceof AccountRef.Iban iban) {
			identified(IBAN, iban.iban());
		} else if (ref instanceof AccountRef.Depot depot) {
			identified(DEPOT_NUMBER, depot.depot());
		} else if (ref instanceof AccountRef.DepotPosition position) {
			TLObject depot = identified(DEPOT_NUMBER, position.depot());
			TLObject instrument = _instrumentsByIsin.get(normalizeIsin(position.isin()));
			if (depot != null && instrument != null && positionAccounts(depot, instrument).size() > 1) {
				_stops.add("Ambiguous depot position: the account " + label(depot) + " has "
					+ positionAccounts(depot, instrument).size() + " sub-accounts bound to the instrument with ISIN "
					+ position.isin() + ". Keep exactly one of them and run the import again.");
			}
		} else if (ref instanceof AccountRef.Category category) {
			List<TLObject> accounts = accounts(CATEGORY, category.category());
			if (accounts.size() > 1) {
				_stops.add(ambiguous(CATEGORY, category.category(), accounts));
			}
		}
	}

	private List<TLObject> accounts(String kind, String value) {
		return _accountsByIdentifier.getOrDefault(key(kind, value), List.of());
	}

	/**
	 * The one account with the given identifier.
	 *
	 * @return The account, <code>null</code> after recording a stop if there is none or more than
	 *         one.
	 */
	private TLObject identified(String kind, String value) {
		List<TLObject> accounts = accounts(kind, value);
		if (accounts.size() == 1) {
			return accounts.get(0);
		}
		if (accounts.isEmpty()) {
			String what = IBAN.equals(kind) ? "bank account" : "depot";
			_stops.add("Unknown " + what + ": no account has an identifier of kind " + kind + " with the value "
				+ normalize(kind, value) + ". Create the account (or add this identifier to the existing account)"
				+ " and run the import again.");
		} else {
			_stops.add(ambiguous(kind, value, accounts));
		}
		return null;
	}

	private static String ambiguous(String kind, String value, List<TLObject> accounts) {
		return "Ambiguous identifier: " + accounts.size() + " accounts ("
			+ String.join(", ", accounts.stream().map(BookingStep::label).toList()) + ") have an identifier of kind "
			+ kind + " with the value " + normalize(kind, value)
			+ ". Remove the identifier from all but one and run the import again.";
	}

	private static String label(TLObject account) {
		return "\"" + account.tValueByName("name") + "\"";
	}

	private List<TLObject> positionAccounts(TLObject depot, TLObject instrument) {
		return _children.getOrDefault(depot, List.of()).stream()
			.filter(a -> a.tValueByName("instrument") == instrument)
			.toList();
	}

	// Phase 3: booking.

	private List<TLObject> previousTransactions() {
		return new ArrayList<>(Fin.referers(_document, "Transaction", "sourceDocument"));
	}

	private List<TLObject> previousSnapshots() {
		return new ArrayList<>(Fin.referers(_document, "Snapshot", "sourceDocument"));
	}

	/**
	 * Removes what an earlier import of the document booked: its snapshots and its transactions
	 * without row key. A transaction with a row key stays, it is found again by its key, so that the
	 * counter posting a user added to it survives.
	 */
	private void removePreviousResult() {
		for (TLObject transaction : previousTransactions()) {
			if (Fin.text(transaction, "sourceLineHash") == null) {
				transaction.tDelete();
			}
		}
		for (TLObject snapshot : previousSnapshots()) {
			snapshot.tDelete();
		}
	}

	private void book(ProposedTransaction proposal) {
		List<TLObject> accounts = new ArrayList<>();
		for (ProposedPosting posting : proposal.postings()) {
			accounts.add(account(posting.account()));
		}

		String rowKey = _rowKey.apply(proposal);
		if (rowKey != null && rowKey.isBlank()) {
			rowKey = null;
		}
		if (rowKey != null && isBooked(rowKey, accounts.get(0))) {
			return;
		}

		TLObject transaction = Fin.create("Transaction");
		transaction.tUpdateByName("executedAt", Fin.date(proposal.executedAt()));
		transaction.tUpdateByName("valueDate", Fin.date(proposal.valueDate()));
		transaction.tUpdateByName("description", proposal.description());
		transaction.tUpdateByName("kind",
			proposal.kind() == null ? null : Fin.classifier("TransactionKind", proposal.kind()));
		transaction.tUpdateByName("sourceDocument", _document);
		transaction.tUpdateByName("sourceLineHash", rowKey);

		List<TLObject> postings = new ArrayList<>();
		for (int n = 0; n < accounts.size(); n++) {
			ProposedPosting proposed = proposal.postings().get(n);
			TLObject posting = Fin.create("Posting");
			posting.tUpdateByName("account", accounts.get(n));
			posting.tUpdateByName("amount", Double.valueOf(proposed.amount().doubleValue()));
			posting.tUpdateByName("value", Double.valueOf(proposed.value().doubleValue()));
			posting.tUpdateByName("memo", memo(proposed));
			postings.add(posting);
		}
		transaction.tUpdateByName("postings", postings);
		// The same rule the model applies in the commit; set here so that the status is right
		// for whoever reads the transaction before the commit.
		BalanceStatusRule.update(transaction);

		if (rowKey != null) {
			_transactionsByRowKey.computeIfAbsent(rowKey, x -> new ArrayList<>()).add(transaction);
		}
	}

	/** The memo of the proposal, or else the label a category amount has in the document. */
	private static String memo(ProposedPosting posting) {
		if (posting.memo() != null) {
			return posting.memo();
		}
		return posting.account() instanceof AccountRef.Category category ? category.label() : null;
	}

	/**
	 * Whether a transaction with the given row key has a posting on the given account, whichever
	 * document it was imported from.
	 */
	private boolean isBooked(String rowKey, TLObject account) {
		if (_transactionsByRowKey == null) {
			_transactionsByRowKey = new HashMap<>();
			for (TLObject transaction : Fin.all("Transaction")) {
				String key = Fin.text(transaction, "sourceLineHash");
				if (key != null) {
					_transactionsByRowKey.computeIfAbsent(key, x -> new ArrayList<>()).add(transaction);
				}
			}
		}
		for (TLObject transaction : _transactionsByRowKey.getOrDefault(rowKey, List.of())) {
			for (TLObject posting : Fin.list(transaction, "postings")) {
				if (posting.tValueByName("account") == account) {
					return true;
				}
			}
		}
		return false;
	}

	/** The account for the given reference, created if it is one the import creates. */
	private TLObject account(AccountRef ref) {
		if (ref instanceof AccountRef.Iban iban) {
			return accounts(IBAN, iban.iban()).get(0);
		} else if (ref instanceof AccountRef.Depot depot) {
			return accounts(DEPOT_NUMBER, depot.depot()).get(0);
		} else if (ref instanceof AccountRef.DepotPosition position) {
			TLObject depot = accounts(DEPOT_NUMBER, position.depot()).get(0);
			TLObject instrument = instrument(position.isin(), position.wkn(), position.name());
			List<TLObject> existing = positionAccounts(depot, instrument);
			if (!existing.isEmpty()) {
				return existing.get(0);
			}
			TLObject account = Fin.create("Account");
			account.tUpdateByName("name", instrument.tValueByName("name"));
			account.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
			account.tUpdateByName("parent", depot);
			account.tUpdateByName("instrument", instrument);
			index(account);
			return account;
		} else {
			AccountRef.Category category = (AccountRef.Category) ref;
			List<TLObject> existing = accounts(CATEGORY, category.category());
			if (!existing.isEmpty()) {
				return existing.get(0);
			}
			String key = normalize(CATEGORY, category.category());
			TLObject identifier = Fin.create("AccountIdentifier");
			identifier.tUpdateByName("kind", Fin.classifier("IdentifierKind", CATEGORY));
			identifier.tUpdateByName("value", key);

			TLObject account = Fin.create("Account");
			account.tUpdateByName("name", categoryName(key));
			account.tUpdateByName("accountType",
				Fin.classifier("AccountType", INCOME_CATEGORIES.contains(key) ? "Income" : "Expense"));
			account.tUpdateByName("identifiers", List.of(identifier));
			index(account);
			return account;
		}
	}

	/**
	 * The name of the account created for a category: the text of the resource key
	 * {@value #CATEGORY_NAME_PREFIX} + category in the language of the importing user, or else the
	 * category key. The name is only a first label: the account is found again by its identifier of
	 * kind <code>Category</code>, so the user may rename it.
	 */
	private static String categoryName(String category) {
		ResKey key = ResKey.fallback(ResKey.legacy(CATEGORY_NAME_PREFIX + category), ResKey.text(category));
		return Resources.getInstance().getString(key);
	}

	/** The instrument with the given ISIN, created with the data of the document if unknown. */
	private TLObject instrument(String isin, String wkn, String name) {
		String key = normalizeIsin(isin);
		TLObject instrument = _instrumentsByIsin.get(key);
		if (instrument == null) {
			instrument = Fin.create("Instrument");
			instrument.tUpdateByName("isin", key);
			instrument.tUpdateByName("wkn", wkn);
			instrument.tUpdateByName("name", name != null ? name : wkn != null ? wkn : key);
			_instrumentsByIsin.put(key, instrument);
		}
		return instrument;
	}

	/**
	 * Stores the snapshot and compares it with the books.
	 *
	 * @return The differences, empty if the books explain the snapshot.
	 */
	private List<String> book(ProposedSnapshot proposal) {
		TLObject account = account(proposal.account());
		Date snapshotDate = Fin.date(proposal.snapshotDate());

		TLObject snapshot = Fin.create("Snapshot");
		snapshot.tUpdateByName("account", account);
		snapshot.tUpdateByName("snapshotDate", snapshotDate);
		snapshot.tUpdateByName("totalValue", number(proposal.totalValue()));
		snapshot.tUpdateByName("sourceDocument", _document);

		List<TLObject> positions = new ArrayList<>();
		Map<TLObject, BigDecimal> quantities = new LinkedHashMap<>();
		for (ProposedSnapshotPosition proposed : proposal.positions()) {
			TLObject instrument = instrument(proposed.isin(), proposed.wkn(), proposed.name());
			TLObject position = Fin.create("SnapshotPosition");
			position.tUpdateByName("instrument", instrument);
			position.tUpdateByName("quantity", number(proposed.quantity()));
			position.tUpdateByName("price", number(proposed.price()));
			position.tUpdateByName("value", number(proposed.value()));
			positions.add(position);
			quantities.merge(instrument, proposed.quantity(), BigDecimal::add);
		}
		snapshot.tUpdateByName("positions", positions);

		if (proposal.account() instanceof AccountRef.Iban) {
			return reconcileCash(proposal, account);
		}
		// The snapshot of a single position is compared within its depot, like the one of a depot.
		boolean wholeDepot = proposal.account() instanceof AccountRef.Depot;
		TLObject depot = wholeDepot ? account : (TLObject) account.tValueByName("parent");
		return reconcile(proposal, depot, quantities, wholeDepot);
	}

	private static Double number(BigDecimal value) {
		return value == null ? null : Double.valueOf(value.doubleValue());
	}

	/**
	 * Compares the positions of a snapshot with the quantities booked up to and including the day of
	 * the snapshot.
	 *
	 * <p>
	 * Per position of the snapshot, the sum of the amounts of the postings on the position account
	 * (the sub-account of the depot bound to the instrument) must equal the quantity of the snapshot
	 * up to {@link #QUANTITY_TOLERANCE}; a position without account has the booked quantity 0.
	 * </p>
	 *
	 * <p>
	 * What a snapshot says depends on the account it names:
	 * </p>
	 * <ul>
	 * <li>A <b>depot</b> with positions is the whole depot: a position account of the depot holding
	 * shares at that day that the snapshot does not list is a difference as well. A depot snapshot
	 * without positions (a depot value only) is stored without comparison.</li>
	 * <li>A <b>depot position</b> (depot and ISIN) is the detail of one security: only the positions
	 * it lists are compared, it says nothing about the other positions of the depot.</li>
	 * <li>A <b>bank account</b> (IBAN) states a balance, see
	 * {@link #reconcileCash(ProposedSnapshot, TLObject)}.</li>
	 * </ul>
	 */
	private List<String> reconcile(ProposedSnapshot proposal, TLObject depot, Map<TLObject, BigDecimal> quantities,
			boolean wholeDepot) {
		List<String> differences = new ArrayList<>();
		if (quantities.isEmpty()) {
			return differences;
		}
		String snapshot = "Snapshot of " + proposal.snapshotDate() + " for " + label(depot) + ": ";
		for (Map.Entry<TLObject, BigDecimal> entry : quantities.entrySet()) {
			TLObject instrument = entry.getKey();
			double booked = 0;
			for (TLObject account : positionAccounts(depot, instrument)) {
				booked += booked(account, "amount", proposal.snapshotDate());
			}
			double expected = entry.getValue().doubleValue();
			if (Math.abs(booked - expected) > QUANTITY_TOLERANCE) {
				differences.add(snapshot + describe(instrument) + ": booked quantity " + plain(booked)
					+ ", snapshot quantity " + entry.getValue().stripTrailingZeros().toPlainString() + ".");
			}
		}
		if (!wholeDepot) {
			return differences;
		}
		for (TLObject account : _children.getOrDefault(depot, List.of())) {
			TLObject instrument = (TLObject) account.tValueByName("instrument");
			if (instrument == null || quantities.containsKey(instrument)) {
				continue;
			}
			double booked = booked(account, "amount", proposal.snapshotDate());
			if (Math.abs(booked) > QUANTITY_TOLERANCE) {
				differences.add(snapshot + describe(instrument) + ": booked quantity " + plain(booked)
					+ ", the snapshot has no such position.");
			}
		}
		return differences;
	}

	/**
	 * Compares the balance a snapshot states for a bank account with the sum of the values of the
	 * postings on the account up to and including the day of the snapshot. They must be equal up to
	 * {@link BalanceStatusRule#TOLERANCE}. A snapshot without balance is stored without comparison.
	 */
	private static List<String> reconcileCash(ProposedSnapshot proposal, TLObject account) {
		List<String> differences = new ArrayList<>();
		if (proposal.totalValue() == null) {
			return differences;
		}
		double booked = booked(account, "value", proposal.snapshotDate());
		if (Math.abs(booked - proposal.totalValue().doubleValue()) >= BalanceStatusRule.TOLERANCE) {
			differences.add("Snapshot of " + proposal.snapshotDate() + " for " + label(account) + ": booked balance "
				+ plain(booked) + ", snapshot balance " + proposal.totalValue().stripTrailingZeros().toPlainString()
				+ ".");
		}
		return differences;
	}

	private static String describe(TLObject instrument) {
		return instrument.tValueByName("name") + " (" + instrument.tValueByName("isin") + ")";
	}

	private static String plain(double quantity) {
		BigDecimal rounded = BigDecimal.valueOf(Math.round(quantity * 1e6) / 1e6);
		return rounded.signum() == 0 ? "0" : rounded.stripTrailingZeros().toPlainString();
	}

	/**
	 * The sum of the given attribute (<code>amount</code> or <code>value</code>) of the postings on
	 * the account up to and including the given day.
	 */
	private static double booked(TLObject account, String attribute, LocalDate day) {
		double sum = 0;
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			TLObject transaction = posting.tValid() ? posting.tContainer() : null;
			if (transaction == null) {
				continue;
			}
			LocalDate executedAt = Fin.day((Date) transaction.tValueByName("executedAt"));
			if (executedAt != null && executedAt.isAfter(day)) {
				continue;
			}
			sum += ((Number) posting.tValueByName(attribute)).doubleValue();
		}
		return sum;
	}
}
