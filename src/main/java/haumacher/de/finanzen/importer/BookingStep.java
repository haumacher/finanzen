/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.top_logic.basic.util.ResKey;
import com.top_logic.knowledge.wrap.person.Person;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;
import com.top_logic.util.Resources;

import haumacher.de.finanzen.assign.Assignments;
import haumacher.de.finanzen.assign.Exchanges;
import haumacher.de.finanzen.importer.BookingTexts.Agreement;
import haumacher.de.finanzen.ledger.Accounts;
import haumacher.de.finanzen.ledger.BalanceStatusRule;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Lots;
import haumacher.de.finanzen.ledger.PostingOrder;
import haumacher.de.finanzen.ledger.PostingSources;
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
 * The step runs inside the transaction of its caller ({@link DocumentImporter#book}). It works in
 * three phases, and only the last one writes bookkeeping data:
 * </p>
 *
 * <ol>
 * <li><b>Checks</b>: a failed named check of the script, or a proposed transaction whose values do
 * not sum up to exactly 0 although it is not {@link ProposedTransaction#incompleteByDesign()
 * incomplete by design}, makes the document <code>Inconsistent</code>. A transaction the script
 * marked as incomplete, or one with a single posting (a row of an account statement), is booked as
 * unbalanced.</li>
 * <li><b>Resolution</b>: every account reference is looked up. The account of the document
 * (<code>Document.account</code>) takes part, see below. A bank account (IBAN) or depot that no
 * account carries as identifier, or that several accounts carry, stops the line: the document is
 * <code>Failed</code>, the reason names the identifier, and the identifiers without account are
 * recorded in <code>Document.missingIdentifiers</code> for the commands creating or assigning
 * accounts.</li>
 * <li><b>Booking</b>: the previous result of the document is removed, instruments, depot position
 * accounts and category accounts that do not exist yet are created, the lines that are booked
 * already are recognized (see below), the other transactions with their postings and the snapshots
 * with their positions are created, and the result is reconciled with the books: the snapshots, and
 * the balance a statement states per line. A difference keeps the bookings and the snapshot, but
 * makes the document <code>Inconsistent</code>.</li>
 * </ol>
 *
 * <p>
 * <b>The account of a document</b>: the account it was uploaded into or the user assigned
 * (<code>Document.account</code>). A reference {@link AccountRef.DocumentAccount} resolves to it; a
 * document without it stops. A document that names its own account by identifier (the account of a
 * statement, the depot of a settlement: {@link ParseResult#account()} or derived, see
 * {@link #ownRef()}) is compared with it:
 * </p>
 * <ul>
 * <li>the identifier belongs to this account (or to an account above it): fine;</li>
 * <li>no account has the identifier and this account has none of that kind: the identifier is added
 * to the account, and <code>Document.importNote</code> says so;</li>
 * <li>the identifier belongs to another account, or this account has another identifier of that
 * kind, or this account is of the other sort (a depot number for a bank account, an IBAN for a
 * depot): the document is <code>Failed</code> naming both, nothing is booked.</li>
 * </ul>
 * <p>
 * A document without account that names an account the books know gets it as its account.
 * </p>
 *
 * <p>
 * <b>What a document says about a movement belongs to its posting</b>: the bank attributes
 * ({@link ProposedPosting#BANK_ATTRIBUTES}) and a <code>PostingSource</code> per document stating
 * the movement, with the position of the line and its row key in that document. The transactions of
 * a document are those with a posting that has a source naming it.
 * </p>
 *
 * <p>
 * <b>The security of a posting</b>: a proposed posting on a money or category account may name a
 * security ({@link ProposedPosting#instrument()}: the income of a dividend, its taxes). The
 * instrument is found or created like the one of a snapshot position and stored in
 * <code>Posting.instrument</code>. A result with such a posting has no posting on the depot, so the
 * depot it states as its account ({@link ParseResult#account()}) must be known like the depot of a
 * settlement; that depot gets the position account of the security, if it has none.
 * </p>
 *
 * <p>
 * <b>One booking, several sources</b>: a line of a statement is booked once, from whichever
 * documents it arrives.
 * </p>
 * <ol>
 * <li><b>Within a format</b>: a proposed posting whose row key is a key of a posting of the same
 * account (of any of its sources) is that posting.</li>
 * <li><b>Across formats</b>: a proposed posting with a row key that is not known is compared with
 * the postings of the same account and amount that were read from a statement line and are not yet
 * recognized as a line of this document, and whose day is the same ({@link #sameDay}). The texts
 * decide by the rules of {@link BookingTexts} and {@link LineMatching}: the line is one of these
 * postings, a new booking, or - rarely - undecided.</li>
 * </ol>
 * <p>
 * A recognized line is not booked again. Its posting gets the document as a further source and what
 * the document adds ({@link #merge}): an attribute the posting lacks is set; of two texts that
 * agree the more complete one is kept; where they really differ, the line the posting was booked
 * from first wins (a line with the row key of the first source writes its values again, a line of
 * another format changes nothing). Amount, value, memo, and the description, kind, date and further postings of the
 * transaction are never touched. An undecided line is not booked: it is recorded in
 * <code>Document.possibleDuplicates</code> with its candidates, the document is
 * <code>Inconsistent</code> with the reason, and the next import follows the decision of the user.
 * </p>
 *
 * <p>
 * <b>The other half of a transfer</b>: when the user (or a rule) balanced a line of another account
 * with a counter posting on this account, the statement of this account brings that movement later.
 * A line with a row key that neither its key nor the comparison above recognizes is therefore
 * compared with the postings on its account that an assignment created and no document states yet
 * (<code>Posting.assignedBy</code> set, no source): one with the same amount whose transaction is
 * within {@link Assignments#TRANSFER_WINDOW_DAYS} days of the line (any of the dates of the line
 * against the day of the transaction and the dates of its postings) <em>is</em> the line - the texts
 * are not compared, because the two sides describe each other. The posting gets the source and the
 * bank attributes of the line, nothing is booked. Lines are served in the order of the document,
 * each taking the nearest posting in time; two postings equally near are a possible duplicate the
 * user decides.
 * </p>
 *
 * <p>
 * <b>Automatic rules</b>: after booking and recognizing and before the reconciliations, the
 * transactions this run created with a single posting are offered to the booking rules
 * ({@link Assignments#applyAutomatic}): a line whose deciding rule is automatic is balanced and
 * marked with the rule, and <code>Document.importNote</code> says how many lines which rule
 * balanced. A rule applies only when a line is first booked: a line that is booked already is
 * recognized by the next import and left as the user has it, also after an undo.
 * </p>
 *
 * <p>
 * The reasons stored in <code>Document#parseError</code> and the notes in
 * <code>Document#importNote</code> are technical English texts, one per line.
 * </p>
 */
public class BookingStep {

	/**
	 * The difference in shares up to which the booked quantity of a position and the quantity of a
	 * snapshot are the same.
	 */
	public static final double QUANTITY_TOLERANCE = 0.00001;

	/**
	 * Categories whose account is created with the type <code>Income</code>, if the script does not
	 * state the type: a hint that wins over the sign of the first posting.
	 */
	public static final Set<String> INCOME_CATEGORIES = Set.of("income", "interest", "dividend", "distribution");

	/**
	 * Categories whose account is created with the type <code>Expense</code>, if the script does not
	 * state the type: a hint that wins over the sign of the first posting (a discount on a fee does
	 * not make fees an income).
	 */
	public static final Set<String> EXPENSE_CATEGORIES = Set.of("fee", "tax", "expense");

	/** Prefix of the resource keys naming the account proposed for an identifier without account. */
	public static final String ACCOUNT_NAME_PREFIX = "finanzen.import.account.";

	/** Prefix of the resource keys naming the account created for a category. */
	public static final String CATEGORY_NAME_PREFIX = "finanzen.import.category.";

	/** Prefix of the resource keys of the texts of an opening balance: its description and notes. */
	public static final String OPENING_PREFIX = "finanzen.import.opening.";

	private static final String IBAN = "IBAN";

	private static final String DEPOT_NUMBER = "DepotNumber";

	private static final String CATEGORY = "Category";

	private final TLObject _document;

	private final ParseResult _result;

	/** The accounts by kind of identifier and normalized value. */
	private final Map<String, List<TLObject>> _accountsByIdentifier = new HashMap<>();

	/** The sub-accounts by their parent. */
	private final Map<TLObject, List<TLObject>> _children = new HashMap<>();

	private final Map<String, TLObject> _instrumentsByIsin = new HashMap<>();

	/** The postings by row key, see {@link #booked(String, TLObject)}; chosen when first needed. */
	private RowKeyIndex _rowKeys;

	/** Whether the transaction had changes before this run: the shared indexes do not see them. */
	private boolean _dirty;

	/** The postings this run created or recognized as a line of the document. */
	private final Set<TLObject> _own = Collections.newSetFromMap(new IdentityHashMap<>());

	/** See {@link #explained()}. */
	private final Set<TLObject> _explained = new LinkedHashSet<>();

	/** The account of each proposed posting. */
	private final Map<ProposedPosting, TLObject> _accounts = new IdentityHashMap<>();

	/** The proposed postings that are booked already, with their posting. */
	private final Map<ProposedPosting, TLObject> _known = new IdentityHashMap<>();

	/** Those of {@link #_known} that were recognized by comparison, not by their row key. */
	private final Set<ProposedPosting> _compared = Collections.newSetFromMap(new IdentityHashMap<>());

	/** The proposed postings that may be booked already, with their candidates. */
	private final Map<ProposedPosting, List<TLObject>> _undecided = new IdentityHashMap<>();

	/** Those of {@link #_undecided} that may be the other half of a transfer. */
	private final Set<ProposedPosting> _transferTies = Collections.newSetFromMap(new IdentityHashMap<>());

	/** The transactions this run created. */
	private final List<TLObject> _booked = new ArrayList<>();

	/** The postings on an account as this run found them, see {@link Booked}. */
	private final Map<TLObject, Booked> _bookedByAccount = new IdentityHashMap<>();

	/** The account the document belongs to, <code>null</code> if it has none. */
	private TLObject _documentAccount;

	/** The identifier the document names its own account by that was refused, as index key. */
	private String _refused;

	/** The identifiers no account has, by index key. */
	private final Map<String, Missing> _missing = new LinkedHashMap<>();

	private final List<String> _notes = new ArrayList<>();

	/** The lines of this result that state the balance of their account, in the order of the result. */
	private final List<Line> _lines = new ArrayList<>();

	private final Set<String> _stops = new LinkedHashSet<>();

	/** Whether this run books what the books lack to the snapshots as opening balances. */
	private boolean _opening;

	/** What {@link #openingBalances()} did. */
	private OpeningBalances.Outcome _openingOutcome;

	/** Whether the automatic booking rules are offered the transactions of this run. */
	private boolean _rules = true;

	/**
	 * Creates a {@link BookingStep}.
	 *
	 * @param document
	 *        The <code>finanzen:Document</code> the result was parsed from.
	 * @param result
	 *        What the parser script extracted.
	 */
	public BookingStep(TLObject document, ParseResult result) {
		_document = document;
		_result = result;
	}

	/**
	 * Lets this run take the snapshots of the document over as opening balances: after its
	 * transactions are booked and before the snapshots are reconciled, the difference between each
	 * snapshot and the books is booked as transactions of the kind <code>Opening</code>, by the rules
	 * of {@link OpeningBalances}.
	 *
	 * <p>
	 * The opening transactions are no transactions of the document: their postings have no source, so
	 * a later import of the document does not replace them. Their notes name the document and the
	 * day. Nothing is taken over from a document that is not booked (a failed check, an unknown
	 * account).
	 * </p>
	 *
	 * @return This step.
	 */
	public BookingStep takeOpeningBalances() {
		_opening = true;
		return this;
	}

	/**
	 * Keeps the automatic booking rules away from the transactions of this run: the result is no
	 * statement (a receipt the user confirmed), and a rule describes a statement line.
	 *
	 * @return This step.
	 */
	public BookingStep withoutRules() {
		_rules = false;
		return this;
	}

	/**
	 * What taking over the opening balances did.
	 *
	 * @return The outcome, <code>null</code> if {@link #takeOpeningBalances()} was not asked for or
	 *         {@link #run()} was not called.
	 */
	public OpeningBalances.Outcome openingOutcome() {
		return _openingOutcome;
	}

	/**
	 * Books the result or records the reason in the document. Must be called in a transaction.
	 */
	public void run() {
		_dirty = RowKeyIndex.hasUncommittedChanges();
		_document.tUpdateByName("documentType", _result.documentType());
		_document.tUpdateByName("parserVersion", _result.parserVersion());
		_document.tUpdateByName("extractedJson", FieldsJson.toJson(_result.fields()));
		_document.tUpdateByName("importNote", null);

		List<String> contradictions = contradictions();
		if (!contradictions.isEmpty()) {
			recordMissing();
			notBooked("Inconsistent", contradictions);
			return;
		}

		loadBooks();
		resolveDocumentAccount();
		resolveAll();
		_document.tUpdateByName("importNote", _notes.isEmpty() ? null : String.join("\n", _notes));
		recordMissing();
		if (!_stops.isEmpty()) {
			notBooked("Failed", new ArrayList<>(_stops));
			return;
		}

		removePreviousResult();
		recognize();
		List<String> differences = new ArrayList<>();
		List<TLObject> duplicates = new ArrayList<>();
		for (ProposedTransaction transaction : _result.transactions()) {
			book(transaction, differences, duplicates);
		}
		replaceParts("possibleDuplicates", duplicates);
		if (_rules) {
			applyRules();
		}
		if (_opening) {
			openingBalances();
		}
		if (_result.transactions().isEmpty() && _result.snapshots().isEmpty()) {
			note("The document states nothing to book: no movement and no balance.");
		}
		exchanges();
		differences.addAll(withoutCost());
		// The reconciliations are the safety net of the recognition above: they run after it.
		for (ProposedSnapshot snapshot : _result.snapshots()) {
			differences.addAll(book(snapshot));
		}
		differences.addAll(reconcileStatedBalances());

		if (differences.isEmpty()) {
			status("Parsed", null);
		} else {
			status("Inconsistent", String.join("\n", differences));
		}
	}

	/** Lets the automatic booking rules balance the lines booked now, and notes what they did. */
	private void applyRules() {
		Map<TLObject, Integer> applied = Assignments.applyAutomatic(_booked);
		if (applied.isEmpty()) {
			return;
		}
		List<String> rules = new ArrayList<>();
		int lines = 0;
		for (Map.Entry<TLObject, Integer> entry : applied.entrySet()) {
			rules.add("\"" + entry.getKey().tValueByName("name") + "\" (" + entry.getValue() + ")");
			lines += entry.getValue().intValue();
		}
		note(lines + " line(s) were balanced by automatic booking rules: " + String.join(", ", rules)
			+ ". They are marked with the rule; \"Undo assignment\" in the journal takes it back.");
	}

	/** Puts the other side of an exchange this document states one side of into one transaction with it. */
	private void exchanges() {
		for (TLObject posting : new ArrayList<>(_own)) {
			TLObject partner = Exchanges.partner(posting);
			if (partner == null) {
				continue;
			}
			Exchanges.merge(posting, partner);
			note("The other side of the exchange was found: both are one transaction now, the incoming shares take over"
				+ " the cost of the ones given away. \"Undo assignment\" in the journal separates them.");
			for (TLObject source : PostingSources.of(partner)) {
				TLObject document = (TLObject) source.tValueByName("document");
				if (document != null && document != _document) {
					_explained.add(document);
				}
			}
		}
	}

	/**
	 * The other documents whose result this run completed: their status is computed again by an import
	 * of their own.
	 */
	public Set<TLObject> explained() {
		return _explained;
	}

	/**
	 * Shares that came into a position without a value: the document states a quantity only (a
	 * transfer into the depot, the incoming side of an exchange). They are booked, so that the
	 * quantity is right, but their lot has a cost of 0 and every gain computed from it is too high.
	 * That is a difference of the document until the user entered the cost as the value of the
	 * posting; the posting is recognized by its row key, so the next import keeps that value.
	 *
	 * <p>
	 * A split adds shares without a cost on purpose. For shares leaving without a value, a note says
	 * what the booked value of the position does not show.
	 * </p>
	 */
	private List<String> withoutCost() {
		List<String> result = new ArrayList<>();
		for (TLObject posting : _own) {
			TLObject account = (TLObject) posting.tValueByName("account");
			TLObject transaction = posting.tContainer();
			TLObject instrument = account == null ? null : (TLObject) account.tValueByName("instrument");
			TLClassifier kind = transaction == null ? null : (TLClassifier) transaction.tValueByName("kind");
			double amount = amount(posting, "amount");
			if (instrument == null || Math.abs(amount) <= QUANTITY_TOLERANCE
				|| Math.abs(amount(posting, "value")) >= BalanceStatusRule.TOLERANCE
				|| (kind != null && "Split".equals(kind.getName()))) {
				continue;
			}
			if (Gains.inherited(posting).stream().mapToDouble(Lots.Slice::cost).sum() >= BalanceStatusRule.TOLERANCE) {
				// The other side of an exchange brings its cost.
				continue;
			}
			String what = plain(Math.abs(amount)) + " of " + describe(instrument) + " on " + PostingOrder.day(posting);
			if (amount > 0) {
				result.add("Cost missing: " + what + " came into the position, the document does not state what they cost."
					+ " Take over the cost a valuation of the bank states (Snapshots, tab \"Cost\"), or enter it as the value"
					+ " of the posting in the transaction and run the import again;"
					+ " until then gains count them with a cost of 0.");
			} else if (kind != null && "Transfer".equals(kind.getName())) {
				note(what + " left the position without a value: the gains take them out at the cost of the oldest lots,"
					+ " the booked value of the position does not change.");
			}
		}
		return result;
	}

	private static double amount(TLObject posting, String attribute) {
		Object value = posting.tValueByName(attribute);
		return value instanceof Number number ? number.doubleValue() : 0;
	}

	/** Adds a line to the note of the import. */
	private void note(String line) {
		_notes.add(line);
		_document.tUpdateByName("importNote", String.join("\n", _notes));
	}

	private void notBooked(String status, List<String> reasons) {
		List<String> lines = new ArrayList<>(reasons);
		int transactions = PostingSources.transactionsOf(_document).size();
		int snapshots = previousSnapshots().size();
		if (transactions + snapshots > 0) {
			lines.add("The result of the previous import was kept: " + transactions + " transaction(s), " + snapshots
				+ " snapshot(s).");
		}
		if (_opening) {
			_openingOutcome = OpeningBalances.Outcome.refused("the document is not booked, see the reason of the import.");
			note(_openingOutcome.describe());
		}
		status(status, String.join("\n", lines));
	}

	private void status(String status, String reason) {
		_document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", status));
		_document.tUpdateByName("parseError", reason);
	}

	/** Replaces the parts of a composition of the document. */
	private void replaceParts(String reference, List<TLObject> parts) {
		List<TLObject> old = new ArrayList<>(Fin.list(_document, reference));
		_document.tUpdateByName(reference, parts);
		for (TLObject part : old) {
			if (part.tValid() && !parts.contains(part)) {
				part.tDelete();
			}
		}
	}

	// Phase 1: checks.

	private List<String> contradictions() {
		List<String> result = new ArrayList<>();
		for (CheckResult check : _result.failedChecks()) {
			result.add("Check failed: " + check.name() + (check.message() == null ? "" : ": " + check.message()));
		}
		int index = 1;
		for (ProposedTransaction transaction : _result.transactions()) {
			if (!transaction.incompleteByDesign() && !transaction.balanced()) {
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

	/**
	 * The account the document names as its own, as the script says or else derived: the account of
	 * the first snapshot; otherwise the one depot the postings name (a settlement belongs to the
	 * depot, not to the settlement account); otherwise the one bank account they name. A position of
	 * a depot stands for the depot.
	 *
	 * @return The reference ({@link AccountRef.Iban}, {@link AccountRef.Depot} or
	 *         {@link AccountRef.DocumentAccount}), <code>null</code> if the document names none or
	 *         several.
	 */
	AccountRef ownRef() {
		if (_result.account() != null) {
			return whole(_result.account());
		}
		for (ProposedSnapshot snapshot : _result.snapshots()) {
			return whole(snapshot.account());
		}
		Set<String> depots = new LinkedHashSet<>();
		Set<String> ibans = new LinkedHashSet<>();
		boolean unnamed = false;
		for (ProposedTransaction transaction : _result.transactions()) {
			for (ProposedPosting posting : transaction.postings()) {
				AccountRef ref = posting.account();
				if (ref instanceof AccountRef.Depot depot) {
					depots.add(normalize(DEPOT_NUMBER, depot.depot()));
				} else if (ref instanceof AccountRef.DepotPosition position) {
					depots.add(normalize(DEPOT_NUMBER, position.depot()));
				} else if (ref instanceof AccountRef.Iban iban) {
					ibans.add(normalize(IBAN, iban.iban()));
				} else if (ref instanceof AccountRef.DocumentAccount) {
					unnamed = true;
				}
			}
		}
		if (unnamed) {
			return new AccountRef.DocumentAccount();
		}
		if (depots.size() == 1) {
			return new AccountRef.Depot(depots.iterator().next());
		}
		if (depots.isEmpty() && ibans.size() == 1) {
			return new AccountRef.Iban(ibans.iterator().next());
		}
		return null;
	}

	private static AccountRef whole(AccountRef ref) {
		if (ref instanceof AccountRef.DepotPosition position) {
			return new AccountRef.Depot(position.depot());
		}
		return ref instanceof AccountRef.Category ? null : ref;
	}

	/**
	 * Brings the account of the document and the account the document names together, see
	 * {@link BookingStep}.
	 */
	private void resolveDocumentAccount() {
		_documentAccount = (TLObject) _document.tValueByName("account");
		AccountRef own = ownRef();
		String kind;
		String value;
		if (own instanceof AccountRef.Iban iban) {
			kind = IBAN;
			value = normalize(IBAN, iban.iban());
		} else if (own instanceof AccountRef.Depot depot) {
			kind = DEPOT_NUMBER;
			value = normalize(DEPOT_NUMBER, depot.depot());
		} else {
			return;
		}
		List<TLObject> named = accounts(kind, value);
		if (_documentAccount == null) {
			if (named.size() == 1) {
				_documentAccount = named.get(0);
				_document.tUpdateByName("account", _documentAccount);
			}
			return;
		}
		if (named.size() > 1) {
			// Reported as ambiguous where the reference is resolved.
			return;
		}
		if (named.size() == 1) {
			TLObject account = named.get(0);
			if (account != _documentAccount && !isAbove(account, _documentAccount)) {
				_refused = key(kind, value);
				_stops.add("The document names the " + kind + " " + value + " of the account " + label(account)
					+ ", but it belongs to the account " + label(_documentAccount)
					+ " (it was uploaded there, or that account was assigned to it). Nothing was booked. Assign the account "
					+ label(account) + " to the document, or correct the identifiers of the accounts, and run the import again.");
			}
			return;
		}

		// No account has the identifier: the account the user chose gets it, if nothing speaks against it.
		String otherKind = IBAN.equals(kind) ? DEPOT_NUMBER : IBAN;
		String existing = Accounts.identifier(_documentAccount, kind, LocalDate.now());
		String sort = null;
		if (_documentAccount.tValueByName("instrument") != null) {
			sort = "the position of a security";
		} else if (Accounts.hasIdentifier(_documentAccount, otherKind)) {
			sort = IBAN.equals(otherKind) ? "a bank account (it has an IBAN)" : "a depot (it has a depot number)";
		}
		if (existing != null) {
			_refused = key(kind, value);
			_stops.add("The document names the " + kind + " " + value + ", but the account " + label(_documentAccount)
				+ " it belongs to has the " + kind + " " + normalize(kind, existing)
				+ ". Nothing was booked. Assign the right account to the document, or add the identifier to the account"
				+ " if it has both, and run the import again.");
		} else if (sort != null) {
			_refused = key(kind, value);
			_stops.add("The document names the " + kind + " " + value + ", but the account " + label(_documentAccount)
				+ " it belongs to is " + sort + ". Nothing was booked. Upload the document in the view of the "
				+ (IBAN.equals(kind) ? "bank account" : "depot") + " it belongs to, or assign that account to it.");
		} else {
			addIdentifier(_documentAccount, kind, value);
			_accountsByIdentifier.computeIfAbsent(key(kind, value), x -> new ArrayList<>()).add(_documentAccount);
			_notes.add("The " + kind + " " + value + " of the document was added to the account "
				+ label(_documentAccount) + ".");
		}
	}

	private static boolean isAbove(TLObject ancestor, TLObject account) {
		Set<TLObject> seen = new LinkedHashSet<>();
		for (TLObject current = (TLObject) account.tValueByName("parent"); current != null
			&& seen.add(current); current = (TLObject) current.tValueByName("parent")) {
			if (current == ancestor) {
				return true;
			}
		}
		return false;
	}

	/** Gives the account an identifier and makes it findable by it. */
	static TLObject addIdentifier(TLObject account, String kind, String value) {
		TLObject identifier = Fin.create("AccountIdentifier");
		identifier.tUpdateByName("kind", Fin.classifier("IdentifierKind", kind));
		identifier.tUpdateByName("value", normalize(kind, value));
		List<TLObject> identifiers = new ArrayList<>(Fin.list(account, "identifiers"));
		identifiers.add(identifier);
		account.tUpdateByName("identifiers", identifiers);
		return identifier;
	}

	private void resolveAll() {
		boolean namesSecurity = false;
		for (ProposedTransaction transaction : _result.transactions()) {
			for (ProposedPosting posting : transaction.postings()) {
				check(posting.account());
				namesSecurity |= posting.instrument() != null;
			}
		}
		if (namesSecurity && _result.account() != null) {
			// Income of a security has no posting on its depot: the depot the document names must be
			// known all the same, it says which position the income is for.
			check(_result.account());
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
		} else if (_documentAccount == null) {
			_stops.add("The document does not name its account. Upload it in the view of the account it belongs to,"
				+ " or assign an account to the document, and run the import again.");
		}
	}

	private List<TLObject> accounts(String kind, String value) {
		List<TLObject> result = new ArrayList<>();
		// The index is filled before identifiers are added in this run: ask the accounts again.
		for (TLObject account : _accountsByIdentifier.getOrDefault(key(kind, value), List.of())) {
			if (account.tValid()) {
				result.add(account);
			}
		}
		return result;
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
		if (key(kind, value).equals(_refused)) {
			// The reason is recorded already.
			return null;
		}
		if (accounts.isEmpty()) {
			String what = IBAN.equals(kind) ? "bank account" : "depot";
			_stops.add("Unknown " + what + ": no account has an identifier of kind " + kind + " with the value "
				+ normalize(kind, value) + ". Create the account (or add this identifier to the existing account)"
				+ " and run the import again.");
			_missing.computeIfAbsent(key(kind, value), x -> new Missing(kind, normalize(kind, value)));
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

	/**
	 * An identifier the document names that no account has.
	 */
	private record Missing(String kind, String value) {
		// Pure data.
	}

	/**
	 * Stores the identifiers without account in the document, each with the proposal for its
	 * account: the type <code>Asset</code>; for the account of the document the name the document
	 * states (field <code>accountName</code>) and the institution of the name it states (field
	 * <code>bank</code>, compared without regard to case; as text if there is no such institution);
	 * for another account the institution of the account of the document; and as name otherwise
	 * the kind of account with the end of the identifier.
	 */
	private void recordMissing() {
		List<TLObject> parts = new ArrayList<>();
		AccountRef own = _missing.isEmpty() ? null : ownRef();
		String ownKey = own instanceof AccountRef.Iban iban ? key(IBAN, iban.iban())
			: own instanceof AccountRef.Depot depot ? key(DEPOT_NUMBER, depot.depot()) : null;
		for (Map.Entry<String, Missing> entry : _missing.entrySet()) {
			Missing missing = entry.getValue();
			boolean isOwn = entry.getKey().equals(ownKey);
			TLObject part = Fin.create("MissingIdentifier");
			part.tUpdateByName("kind", Fin.classifier("IdentifierKind", missing.kind()));
			part.tUpdateByName("value", missing.value());
			part.tUpdateByName("role", Fin.classifier("IdentifierRole", isOwn ? "DocumentAccount" : "OtherAccount"));
			part.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
			String name = isOwn ? field("accountName") : null;
			part.tUpdateByName("name", name != null ? name : defaultName(missing.kind(), missing.value()));
			String bank = isOwn ? field("bank") : null;
			TLObject institution = bank == null ? null : institution(bank);
			if (institution == null && !isOwn && _documentAccount != null) {
				institution = Accounts.institution(_documentAccount);
			}
			part.tUpdateByName("institution", institution);
			part.tUpdateByName("institutionName", institution == null ? bank : null);
			part.tUpdateByName("holders", isOwn ? holders(_result.fields()) : List.of());
			parts.add(part);
		}
		replaceParts("missingIdentifiers", parts);
	}

	/**
	 * The users a document names as holders of its account: the persons whose first and last name
	 * match a name in one of the fields {@link HolderNames#FIELDS}, by the rules of
	 * {@link HolderNames}. Nobody is created; a name without user proposes nobody.
	 */
	static List<TLObject> holders(Map<String, Object> fields) {
		List<String> texts = HolderNames.texts(fields);
		if (texts.isEmpty()) {
			return List.of();
		}
		List<Person> persons = Person.all();
		List<String[]> names = new ArrayList<>();
		for (Person person : persons) {
			names.add(new String[] { name(person, "firstName"), name(person, "lastName") });
		}
		List<TLObject> result = new ArrayList<>();
		for (Integer index : HolderNames.match(texts, names)) {
			result.add(persons.get(index.intValue()));
		}
		return result;
	}

	private static String name(TLObject person, String attribute) {
		return person.tType().getPart(attribute) == null ? null : (String) person.tValueByName(attribute);
	}

	private String field(String name) {
		return _result.fields().get(name) instanceof String text && !text.isBlank() ? text.trim() : null;
	}

	/**
	 * The institution with the given name, compared without regard to case.
	 *
	 * @return The institution, <code>null</code> if there is none.
	 */
	static TLObject institution(String name) {
		for (TLObject institution : Fin.all("Institution")) {
			String other = Fin.text(institution, "name");
			if (other != null && other.equalsIgnoreCase(name.trim())) {
				return institution;
			}
		}
		return null;
	}

	/**
	 * The name proposed for the account of an identifier: the text of the resource key
	 * {@value #ACCOUNT_NAME_PREFIX} + kind in the language of the importing user, with the end of
	 * the identifier.
	 */
	static String defaultName(String kind, String value) {
		ResKey key = ResKey.fallback(ResKey.legacy(ACCOUNT_NAME_PREFIX + kind), ResKey.text(kind + " {0}"));
		return Resources.getInstance().getString(key).replace("{0}", Accounts.mask(value));
	}

	// Phase 3: booking.

	private List<TLObject> previousSnapshots() {
		return new ArrayList<>(Fin.referers(_document, "Snapshot", "sourceDocument"));
	}

	/**
	 * Removes what an earlier import of the document booked: its snapshots and its transactions
	 * none of whose postings has a row key (a document imported as a whole). A posting with a row
	 * key stays, it is found again by its key, so that its transaction survives with what a user
	 * did with it.
	 */
	private void removePreviousResult() {
		for (TLObject transaction : PostingSources.transactionsOf(_document)) {
			boolean keyed = false;
			for (TLObject posting : Fin.list(transaction, "postings")) {
				keyed |= !PostingSources.keys(posting).isEmpty();
			}
			if (!keyed) {
				transaction.tDelete();
			}
		}
		for (TLObject snapshot : previousSnapshots()) {
			snapshot.tDelete();
		}
	}

	/**
	 * Finds the lines of the result that are booked already: by their row key, and the others by
	 * comparison with the lines of other sources, see {@link BookingStep}.
	 */
	private void recognize() {
		List<ProposedPosting> open = new ArrayList<>();
		for (ProposedTransaction proposal : _result.transactions()) {
			boolean known = false;
			List<ProposedPosting> keyed = new ArrayList<>();
			for (ProposedPosting proposed : proposal.postings()) {
				TLObject account = account(proposed.account(), proposed.value());
				_accounts.put(proposed, account);
				String rowKey = rowKey(proposed);
				TLObject existing = booked(rowKey, account);
				if (existing != null) {
					known = true;
					_known.put(proposed, existing);
					_own.add(existing);
				} else if (rowKey != null) {
					keyed.add(proposed);
				}
			}
			if (!known) {
				// A transaction with a line known by its key is known as a whole.
				open.addAll(keyed);
			}
		}

		// What the user decided about lines an earlier import left open.
		Map<String, TLObject> decisions = new HashMap<>();
		for (TLObject duplicate : Fin.list(_document, "possibleDuplicates")) {
			if (duplicate.tValueByName("decision") != null) {
				decisions.put(Fin.text(duplicate, "lineHash"), duplicate);
			}
		}
		Map<TLObject, Map<String, List<ProposedPosting>>> buckets = new LinkedHashMap<>();
		Set<ProposedPosting> separate = Collections.newSetFromMap(new IdentityHashMap<>());
		for (ProposedPosting proposed : open) {
			TLObject account = _accounts.get(proposed);
			TLObject decision = decisions.get(rowKey(proposed));
			if (decision != null && decision.tValueByName("account") == account) {
				if ("SeparateBooking".equals(((TLClassifier) decision.tValueByName("decision")).getName())) {
					separate.add(proposed);
					continue;
				}
				TLObject target = (TLObject) decision.tValueByName("target");
				if (target != null && target.tValid() && target.tValueByName("account") == account
					&& !_own.contains(target)) {
					recognized(proposed, target);
					continue;
				}
			}
			buckets.computeIfAbsent(account, x -> new LinkedHashMap<>())
				.computeIfAbsent(canonical(proposed.amount()), x -> new ArrayList<>()).add(proposed);
		}
		for (Map.Entry<TLObject, Map<String, List<ProposedPosting>>> byAccount : buckets.entrySet()) {
			for (Map.Entry<String, List<ProposedPosting>> bucket : byAccount.getValue().entrySet()) {
				compare(bucket.getValue(), candidates(byAccount.getKey(), bucket.getKey()));
			}
		}

		// The lines no statement line explains may be the other half of a transfer.
		List<ProposedPosting> rest = new ArrayList<>();
		for (ProposedPosting proposed : open) {
			if (!_known.containsKey(proposed) && !_undecided.containsKey(proposed) && !separate.contains(proposed)) {
				rest.add(proposed);
			}
		}
		transfers(rest);
	}

	/**
	 * Finds the lines that are the other half of a transfer: the posting an assignment created on
	 * the account of the line, see {@link BookingStep}.
	 */
	private void transfers(List<ProposedPosting> lines) {
		List<ProposedPosting> ordered = new ArrayList<>(lines);
		if (ordered.stream().allMatch(line -> line.sourceLine() != null)) {
			ordered.sort(Comparator.comparing(ProposedPosting::sourceLine));
		}
		for (ProposedPosting line : ordered) {
			TLObject account = _accounts.get(line);
			TLObject expected = Exchanges.expected(account, line.amount().doubleValue(), known(days(line)));
			if (expected != null && !_own.contains(expected)) {
				// The quantity was computed from a rounded ratio, the notice states it.
				expected.tUpdateByName("amount", number(line.amount()));
				recognized(line, expected);
				continue;
			}
			// The postings an assignment created on the account with the amount of the line.
			List<TLObject> halves = new ArrayList<>();
			for (TLObject posting : booked(account).withAmount(line.amount().doubleValue())) {
				if (!_own.contains(posting) && posting.tValueByName("assignedBy") != null
					&& PostingSources.first(posting) == null) {
					halves.add(posting);
				}
			}
			if (halves.isEmpty()) {
				continue;
			}
			List<TLObject> postings = PostingOrder.sorted(halves);
			Set<LocalDate> days = known(days(line));
			long nearest = Long.MAX_VALUE;
			List<TLObject> candidates = new ArrayList<>();
			for (TLObject posting : postings) {
				long distance = Assignments.distance(days, Assignments.days(posting.tContainer()));
				if (distance > Assignments.TRANSFER_WINDOW_DAYS || distance > nearest) {
					continue;
				}
				if (distance < nearest) {
					candidates.clear();
					nearest = distance;
				}
				candidates.add(posting);
			}
			if (candidates.size() == 1) {
				recognized(line, candidates.get(0));
			} else if (candidates.size() > 1) {
				_undecided.put(line, candidates);
				_transferTies.add(line);
			}
		}
	}

	private static Set<LocalDate> known(LocalDate[] days) {
		Set<LocalDate> result = new LinkedHashSet<>();
		for (LocalDate day : days) {
			if (day != null) {
				result.add(day);
			}
		}
		return result;
	}

	private void recognized(ProposedPosting proposed, TLObject posting) {
		_known.put(proposed, posting);
		_compared.add(proposed);
		_own.add(posting);
	}

	/** The canonical text of an amount: without trailing zeros. */
	private static String canonical(BigDecimal amount) {
		return amount.signum() == 0 ? "0" : amount.stripTrailingZeros().toPlainString();
	}

	/**
	 * The postings on the account with the given amount that were read from a statement line (they
	 * have a row key) and are not yet recognized as a line of this document, in the order of the
	 * ledger.
	 */
	private List<TLObject> candidates(TLObject account, String amount) {
		return booked(account).lines(amount).stream().filter(posting -> !_own.contains(posting)).toList();
	}

	private Booked booked(TLObject account) {
		return _bookedByAccount.computeIfAbsent(account, Booked::new);
	}

	/**
	 * The postings on an account with their amounts, read once per run when the lines of the
	 * document are compared with what is booked (before this run books anything). Only the
	 * postings with the amount of a line are looked at further and put into the order of the
	 * ledger: the lines of a document are compared with a handful of postings, not with the whole
	 * history of the account.
	 */
	private static final class Booked {

		private final List<TLObject> _postings = new ArrayList<>();

		private double[] _amounts;

		private final Map<String, List<Integer>> _byAmount = new HashMap<>();

		private final Map<String, List<TLObject>> _lines = new HashMap<>();

		Booked(TLObject account) {
			List<Double> amounts = new ArrayList<>();
			for (TLObject posting : Fin.referers(account, "Posting", "account")) {
				if (!posting.tValid() || posting.tContainer() == null
					|| !(posting.tValueByName("amount") instanceof Number amount)) {
					continue;
				}
				_byAmount.computeIfAbsent(canonical(BigDecimal.valueOf(amount.doubleValue())), x -> new ArrayList<>())
					.add(Integer.valueOf(_postings.size()));
				_postings.add(posting);
				amounts.add(Double.valueOf(amount.doubleValue()));
			}
			_amounts = new double[amounts.size()];
			for (int n = 0; n < _amounts.length; n++) {
				_amounts[n] = amounts.get(n).doubleValue();
			}
		}

		/**
		 * The postings with the given amount (its canonical text) that were read from a statement
		 * line (they have a row key), in the order of the ledger.
		 */
		List<TLObject> lines(String amount) {
			return _lines.computeIfAbsent(amount, x -> {
				List<TLObject> keyed = new ArrayList<>();
				for (Integer index : _byAmount.getOrDefault(amount, List.of())) {
					TLObject posting = _postings.get(index.intValue());
					if (!PostingSources.keys(posting).isEmpty()) {
						keyed.add(posting);
					}
				}
				return PostingOrder.sorted(keyed);
			});
		}

		/** The postings whose amount is the given one up to {@link BalanceStatusRule#TOLERANCE}. */
		List<TLObject> withAmount(double amount) {
			List<TLObject> result = new ArrayList<>();
			for (int n = 0; n < _amounts.length; n++) {
				if (Math.abs(_amounts[n] - amount) < BalanceStatusRule.TOLERANCE) {
					result.add(_postings.get(n));
				}
			}
			return result;
		}
	}

	/** Decides the lines of one account and amount against the candidates. */
	private void compare(List<ProposedPosting> proposals, List<TLObject> candidates) {
		if (candidates.isEmpty()) {
			return;
		}
		List<ProposedPosting> lines = new ArrayList<>(proposals);
		if (lines.stream().allMatch(line -> line.sourceLine() != null)) {
			lines.sort(Comparator.comparing(ProposedPosting::sourceLine));
		}
		Agreement[][] table = new Agreement[lines.size()][candidates.size()];
		for (int n = 0; n < lines.size(); n++) {
			ProposedPosting line = lines.get(n);
			LocalDate[] days = days(line);
			for (int m = 0; m < candidates.size(); m++) {
				TLObject candidate = candidates.get(m);
				LocalDate valueDate = Fin.day((Date) candidate.tValueByName("valueDate"));
				LocalDate bookingDate = Fin.day((Date) candidate.tValueByName("bookingDate"));
				if (valueDate == null && bookingDate == null) {
					bookingDate = transactionDay(candidate);
				}
				if (sameDay(days[0], days[1], valueDate, bookingDate)) {
					table[n][m] = BookingTexts.compare(line.counterparty(), line.purpose(),
						Fin.text(candidate, "counterparty"), Fin.text(candidate, "purpose"));
				}
			}
		}
		int[] decided = LineMatching.assign(table);
		for (int n = 0; n < lines.size(); n++) {
			if (decided[n] >= 0) {
				recognized(lines.get(n), candidates.get(decided[n]));
			} else if (decided[n] == LineMatching.UNDECIDED) {
				List<TLObject> comparable = new ArrayList<>();
				for (int m = 0; m < candidates.size(); m++) {
					if (table[n][m] != null) {
						comparable.add(candidates.get(m));
					}
				}
				_undecided.put(lines.get(n), comparable);
			}
		}
	}

	/** Value date and booking date of a proposed line; the day of its transaction, if it states neither. */
	private LocalDate[] days(ProposedPosting line) {
		LocalDate valueDate = line.valueDate();
		LocalDate bookingDate = line.bookingDate();
		if (valueDate == null && bookingDate == null) {
			for (ProposedTransaction proposal : _result.transactions()) {
				if (proposal.postings().stream().anyMatch(posting -> posting == line)) {
					bookingDate = proposal.executedAt();
				}
			}
		}
		return new LocalDate[] { valueDate, bookingDate };
	}

	/**
	 * Whether two lines are of the same day. Two lines that state value date and booking date have
	 * the same value date. A line that states one date only (a format prints a single date, whatever
	 * it calls it) has that date as one of the dates of the other line.
	 */
	static boolean sameDay(LocalDate valueDate, LocalDate bookingDate, LocalDate otherValueDate,
			LocalDate otherBookingDate) {
		boolean both = valueDate != null && bookingDate != null;
		boolean otherBoth = otherValueDate != null && otherBookingDate != null;
		if (both && otherBoth) {
			return valueDate.equals(otherValueDate);
		}
		LocalDate single = valueDate != null ? valueDate : bookingDate;
		LocalDate otherSingle = otherValueDate != null ? otherValueDate : otherBookingDate;
		if (single == null || otherSingle == null) {
			return false;
		}
		if (both) {
			return otherSingle.equals(valueDate) || otherSingle.equals(bookingDate);
		}
		if (otherBoth) {
			return single.equals(otherValueDate) || single.equals(otherBookingDate);
		}
		return single.equals(otherSingle);
	}

	private void book(ProposedTransaction proposal, List<String> reasons, List<TLObject> duplicates) {
		boolean undecided = false;
		for (ProposedPosting proposed : proposal.postings()) {
			List<TLObject> candidates = _undecided.get(proposed);
			if (candidates != null) {
				undecided = true;
				duplicates.add(possibleDuplicate(proposal, proposed, candidates, reasons));
			}
		}
		if (undecided) {
			// Not booked and not merged: the user decides.
			return;
		}

		// The lines of the proposal that are booked already.
		TLObject compared = null;
		boolean known = false;
		for (ProposedPosting proposed : proposal.postings()) {
			TLObject existing = _known.get(proposed);
			if (existing != null) {
				known = true;
				merge(existing, proposed);
				source(existing, proposed);
				seen(existing, proposed, proposal);
				if (compared == null && _compared.contains(proposed)) {
					compared = existing.tContainer();
				}
			}
		}
		if (known) {
			if (compared != null) {
				complete(compared, proposal);
			}
			return;
		}

		TLObject transaction = Fin.create("Transaction");
		transaction.tUpdateByName("executedAt", Fin.date(proposal.executedAt()));
		transaction.tUpdateByName("description", proposal.description());
		transaction.tUpdateByName("kind",
			proposal.kind() == null ? null : Fin.classifier("TransactionKind", proposal.kind()));

		List<TLObject> postings = new ArrayList<>();
		for (ProposedPosting proposed : proposal.postings()) {
			postings.add(create(proposed, proposal));
		}
		transaction.tUpdateByName("postings", postings);
		// The same rule the model applies in the commit; set here so that the status is right
		// for whoever reads the transaction before the commit.
		BalanceStatusRule.update(transaction);
		_booked.add(transaction);
	}

	private TLObject create(ProposedPosting proposed, ProposedTransaction proposal) {
		String rowKey = rowKey(proposed);
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", _accounts.get(proposed));
		posting.tUpdateByName("amount", Double.valueOf(proposed.amount().doubleValue()));
		posting.tUpdateByName("value", Double.valueOf(proposed.value().doubleValue()));
		posting.tUpdateByName("memo", memo(proposed));
		posting.tUpdateByName("instrument", security(proposed));
		for (Map.Entry<String, Object> attribute : proposed.bankAttributes().entrySet()) {
			posting.tUpdateByName(attribute.getKey(), stored(attribute.getValue()));
		}
		source(posting, proposed);
		seen(posting, proposed, proposal);
		return posting;
	}

	/**
	 * A line recognized by comparison came with further postings (the fee of a statement line): the
	 * transaction of the line gets those on an account it has no posting on yet. A transaction is
	 * never completed for a line known by its row key: it was booked with all its postings, and what
	 * it lacks now the user removed.
	 */
	private void complete(TLObject transaction, ProposedTransaction proposal) {
		List<TLObject> postings = new ArrayList<>(Fin.list(transaction, "postings"));
		boolean changed = false;
		for (ProposedPosting proposed : proposal.postings()) {
			TLObject account = _accounts.get(proposed);
			if (_known.containsKey(proposed)
				|| postings.stream().anyMatch(posting -> posting.tValueByName("account") == account)) {
				continue;
			}
			postings.add(create(proposed, proposal));
			changed = true;
		}
		if (changed) {
			transaction.tUpdateByName("postings", postings);
			BalanceStatusRule.update(transaction);
		}
	}

	/**
	 * Records that this document states the posting: a source with the position and the row key of
	 * the line in this document. The source of an earlier import of the document is brought up to
	 * date.
	 */
	private void source(TLObject posting, ProposedPosting proposed) {
		TLObject source = PostingSources.of(posting, _document);
		if (source == null) {
			source = Fin.create("PostingSource");
			source.tUpdateByName("document", _document);
			List<TLObject> sources = PostingSources.of(posting);
			sources.add(source);
			posting.tUpdateByName("sources", sources);
		}
		update(source, "documentType", _result.documentType());
		update(source, "line", proposed.sourceLine());
		update(source, "lineHash", rowKey(proposed));
	}

	private static void update(TLObject object, String attribute, Object value) {
		Object current = object.tValueByName(attribute);
		boolean same = current instanceof Number number && value instanceof Number other
			? number.longValue() == other.longValue() : current == null ? value == null : current.equals(value);
		if (!same) {
			object.tUpdateByName(attribute, value);
		}
	}

	/** Stores a line that may be booked already, and adds the reason. */
	private TLObject possibleDuplicate(ProposedTransaction proposal, ProposedPosting proposed,
			List<TLObject> candidates, List<String> reasons) {
		TLObject account = _accounts.get(proposed);
		LocalDate[] days = days(proposed);
		LocalDate day = days[0] != null ? days[0] : days[1];
		String text = title(proposed.counterparty(), proposed.purpose());
		if (text == null) {
			text = proposal.description();
		}
		TLObject duplicate = Fin.create("PossibleDuplicate");
		duplicate.tUpdateByName("account", account);
		duplicate.tUpdateByName("lineHash", rowKey(proposed));
		duplicate.tUpdateByName("line", proposed.sourceLine());
		duplicate.tUpdateByName("day", Fin.date(day));
		duplicate.tUpdateByName("amount", Double.valueOf(proposed.amount().doubleValue()));
		duplicate.tUpdateByName("text", text);
		duplicate.tUpdateByName("candidates", candidates);

		List<String> named = new ArrayList<>();
		for (TLObject candidate : candidates) {
			TLObject from = PostingSources.firstDocument(candidate);
			String title = title(Fin.text(candidate, "counterparty"), Fin.text(candidate, "purpose"));
			if (title == null && candidate.tContainer() != null) {
				title = Fin.text(candidate.tContainer(), "description");
			}
			named.add("\"" + (title == null ? "" : title) + "\" of " + PostingOrder.day(candidate)
				+ (from == null ? "" : " from " + from.tValueByName("fileName")));
		}
		if (_transferTies.contains(proposed)) {
			reasons.add("Possible other half of a transfer: the line of " + day + " over "
				+ money(proposed.amount().doubleValue()) + " on " + label(account) + " (\"" + (text == null ? "" : text)
				+ "\") was not booked. It may be the counter posting of one of " + candidates.size()
				+ " transactions that were assigned to this account with that amount, equally near in time ("
				+ String.join("; ", named) + "). Decide on the page of the document: the same booking or a separate one.");
			return duplicate;
		}
		reasons.add("Possible duplicate: the line of " + day + " over " + money(proposed.amount().doubleValue())
			+ " on " + label(account) + " (\"" + (text == null ? "" : text) + "\") was not booked. It may be the same booking"
			+ " as one of " + candidates.size() + " posting(s) of that amount and day from another source ("
			+ String.join("; ", named) + "), and the texts do not decide it. Decide on the page of the document: the"
			+ " same booking or a separate one.");
		return duplicate;
	}

	/**
	 * The security a proposed posting is for (<code>Posting.instrument</code>), created with the
	 * data of the document if unknown. If the document belongs to a depot, the depot gets the
	 * position account of the security, if it has none: a dividend proves the position, also where
	 * no buy is booked, and the Depots page shows its income there.
	 *
	 * @return The <code>finanzen:Instrument</code>, <code>null</code> if the posting names none.
	 */
	private TLObject security(ProposedPosting proposed) {
		ProposedPosting.Security security = proposed.instrument();
		if (security == null) {
			return null;
		}
		TLObject instrument = instrument(security.isin(), security.wkn(), security.name());
		if (_documentAccount != null && Accounts.hasIdentifier(_documentAccount, DEPOT_NUMBER)
			&& positionAccounts(_documentAccount, instrument).isEmpty()) {
			positionAccount(_documentAccount, instrument);
		}
		return instrument;
	}

	/** Counterparty and purpose as one line, <code>null</code> if there is neither. */
	private static String title(String counterparty, String purpose) {
		List<String> parts = new ArrayList<>();
		if (counterparty != null && !counterparty.isBlank()) {
			parts.add(counterparty.trim().replaceAll("\\s+", " "));
		}
		if (purpose != null && !purpose.isBlank()) {
			parts.add(purpose.trim().replaceAll("\\s+", " "));
		}
		return parts.isEmpty() ? null : String.join(": ", parts);
	}

	private static String rowKey(ProposedPosting posting) {
		String rowKey = posting.sourceLineHash();
		return rowKey == null || rowKey.isBlank() ? null : rowKey;
	}

	/** The memo of the proposal, or else the label a category amount has in the document. */
	private static String memo(ProposedPosting posting) {
		if (posting.memo() != null) {
			return posting.memo();
		}
		return posting.account() instanceof AccountRef.Category category ? category.label() : null;
	}

	private static Object stored(Object value) {
		if (value instanceof LocalDate day) {
			return Fin.date(day);
		} else if (value instanceof LocalDateTime time) {
			return Fin.dateTime(time);
		} else if (value instanceof BigDecimal number) {
			return number(number);
		}
		return value;
	}

	/**
	 * Gives a posting that is booked already what this document states about its line.
	 *
	 * <ul>
	 * <li>An attribute the document does not state keeps its value: a value is never replaced by
	 * none.</li>
	 * <li>An attribute the posting lacks is set.</li>
	 * <li>Two texts that agree ({@link BookingTexts#moreComplete(String, String)}): the more
	 * complete one is kept, so that a format that cuts or transliterates takes nothing away.</li>
	 * <li>Values that really differ: if the line has the row key the posting was booked with (the key
	 * of its first source: the same line in the same format, from this or an overlapping document),
	 * its value is written - the bank states the line anew. A line of another format, recognized by
	 * comparison or by a later key, changes nothing: the first source keeps its word.</li>
	 * </ul>
	 */
	private void merge(TLObject posting, ProposedPosting proposed) {
		TLObject first = PostingSources.first(posting);
		String rowKey = rowKey(proposed);
		boolean authoritative = rowKey != null && first != null && rowKey.equals(Fin.text(first, "lineHash"));
		if (posting.tValueByName("instrument") == null && proposed.instrument() != null) {
			posting.tUpdateByName("instrument", security(proposed));
		}
		for (Map.Entry<String, Object> attribute : proposed.bankAttributes().entrySet()) {
			String name = attribute.getKey();
			Object stated = stored(attribute.getValue());
			Object current = posting.tValueByName(name);
			if (current instanceof String text && text.isBlank()) {
				current = null;
			}
			if (current == null) {
				posting.tUpdateByName(name, stated);
			} else if (current.equals(stated)) {
				continue;
			} else if (current instanceof String text && stated instanceof String other) {
				String kept = BookingTexts.moreComplete(text, other);
				if (kept == null) {
					kept = authoritative ? other : text;
				}
				if (!kept.equals(text)) {
					posting.tUpdateByName(name, kept);
				}
			} else if (authoritative) {
				posting.tUpdateByName(name, stated);
			}
		}
	}

	/** Records a posting of this run, for the reconciliation. */
	private void seen(TLObject posting, ProposedPosting proposed, ProposedTransaction proposal) {
		_own.add(posting);
		if (proposed.statedBalance() != null) {
			LocalDate day = proposed.bookingDate() != null ? proposed.bookingDate() : proposal.executedAt();
			_lines.add(new Line(posting, day, proposed.statedBalance().doubleValue(), proposed.sourceLine()));
		}
	}

	/**
	 * The posting with the given row key on the given account, whichever document it was imported
	 * from: the key is one of the keys of its sources.
	 *
	 * @return The posting, <code>null</code> if the line is not booked (or has no row key).
	 */
	private TLObject booked(String rowKey, TLObject account) {
		if (rowKey == null) {
			return null;
		}
		if (_rowKeys == null) {
			// Nothing but this run changed the books: the index of the committed sources is exact
			// for the lines looked up here (a source deleted with the previous result of the
			// document is no longer valid). Otherwise the sources are read as the transaction
			// sees them.
			_rowKeys = _dirty ? RowKeyIndex.scan() : RowKeyIndex.shared();
		}
		for (TLObject posting : _rowKeys.postings(rowKey)) {
			if (posting.tValueByName("account") == account) {
				return posting;
			}
		}
		return null;
	}

	/**
	 * The account for the given reference, created if it is one the import creates.
	 *
	 * @param value
	 *        The value of the posting the account is needed for, <code>null</code> for a snapshot.
	 */
	private TLObject account(AccountRef ref, BigDecimal value) {
		if (ref instanceof AccountRef.Iban iban) {
			return accounts(IBAN, iban.iban()).get(0);
		} else if (ref instanceof AccountRef.Depot depot) {
			return accounts(DEPOT_NUMBER, depot.depot()).get(0);
		} else if (ref instanceof AccountRef.DocumentAccount) {
			return _documentAccount;
		} else if (ref instanceof AccountRef.DepotPosition position) {
			TLObject depot = accounts(DEPOT_NUMBER, position.depot()).get(0);
			TLObject instrument = instrument(position.isin(), position.wkn(), position.name());
			List<TLObject> existing = positionAccounts(depot, instrument);
			if (!existing.isEmpty()) {
				return existing.get(0);
			}
			return positionAccount(depot, instrument);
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
			account.tUpdateByName("accountType", Fin.classifier("AccountType", categoryType(category, value)));
			account.tUpdateByName("identifiers", List.of(identifier));
			index(account);
			return account;
		}
	}

	/** Creates the account of the position of a security in a depot. */
	private TLObject positionAccount(TLObject depot, TLObject instrument) {
		TLObject account = Fin.create("Account");
		account.tUpdateByName("name", instrument.tValueByName("name"));
		account.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
		account.tUpdateByName("parent", depot);
		account.tUpdateByName("instrument", instrument);
		index(account);
		return account;
	}

	/**
	 * The type of the account created for a category: the one the script states; otherwise
	 * <code>Income</code> or <code>Expense</code> for a category whose name says so
	 * ({@link #INCOME_CATEGORIES}, {@link #EXPENSE_CATEGORIES}); otherwise by the sign of the first
	 * posting on it: a positive value (a debit: something paid) makes an <code>Expense</code>, a
	 * negative one (a credit: something received) an <code>Income</code>.
	 */
	static String categoryType(AccountRef.Category category, BigDecimal value) {
		if (category.accountType() != null) {
			return category.accountType();
		}
		String key = normalize(CATEGORY, category.category());
		if (INCOME_CATEGORIES.contains(key)) {
			return "Income";
		}
		if (EXPENSE_CATEGORIES.contains(key)) {
			return "Expense";
		}
		return value != null && value.signum() < 0 ? "Income" : "Expense";
	}

	/**
	 * The name of the account created for a category: the text of the resource key
	 * {@value #CATEGORY_NAME_PREFIX} + category in the language of the importing user, or else the
	 * category key. The name is only a first label: the account is found again by its identifier of
	 * kind <code>Category</code>, so the user may rename it.
	 */
	static String categoryName(String category) {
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
		TLObject account = account(proposal.account(), null);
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
			position.tUpdateByName("costValue", number(proposed.costValue()));
			positions.add(position);
			quantities.merge(instrument, proposed.quantity(), BigDecimal::add);
		}
		snapshot.tUpdateByName("positions", positions);

		if (statesBalance(proposal)) {
			return reconcileCash(proposal, account);
		}
		boolean wholeDepot = !(proposal.account() instanceof AccountRef.DepotPosition);
		return reconcile(proposal, depot(proposal, account), quantities, wholeDepot);
	}

	/** Whether the snapshot states the balance of a bank account, not the positions of a depot. */
	private static boolean statesBalance(ProposedSnapshot proposal) {
		return proposal.account() instanceof AccountRef.Iban
			|| (proposal.account() instanceof AccountRef.DocumentAccount && proposal.positions().isEmpty());
	}

	/**
	 * The depot whose positions a snapshot is compared with: the snapshot of a single position is
	 * compared within its depot, like the one of a depot.
	 */
	private static TLObject depot(ProposedSnapshot proposal, TLObject account) {
		return proposal.account() instanceof AccountRef.DepotPosition ? (TLObject) account.tValueByName("parent")
			: account;
	}

	// Opening balances.

	/**
	 * Books what the books lack to the snapshots of the result, see {@link #takeOpeningBalances()}.
	 * The snapshots are taken from the oldest to the newest, each seeing what the one before booked:
	 * a statement with an old and a new balance gets one opening, at the old one.
	 *
	 * <p>
	 * A statement stating the balance after each line implies a balance before its first line (see
	 * {@link #reconcileStatedBalances()}). That one is taken over first, dated on the day before the
	 * first line: an opening at the day of the closing balance would make that balance agree, but
	 * leave every line of the statement in contradiction to the books.
	 * </p>
	 */
	private void openingBalances() {
		List<ProposedSnapshot> snapshots = new ArrayList<>(_result.snapshots());
		snapshots.sort(Comparator.comparing(ProposedSnapshot::snapshotDate));
		int[] counts = new int[2];
		List<String> reasons = new ArrayList<>();
		openStatedBalances(counts);
		for (ProposedSnapshot proposal : snapshots) {
			TLObject account = account(proposal.account(), null);
			if (statesBalance(proposal)) {
				openBalance(proposal, account, counts);
			} else {
				openPositions(proposal, depot(proposal, account), counts, reasons);
			}
		}
		_openingOutcome = new OpeningBalances.Outcome(counts[0], counts[1], reasons);
		note(_openingOutcome.describe());
	}

	private void openStatedBalances(int[] counts) {
		for (Map.Entry<TLObject, List<Line>> entry : linesByAccount().entrySet()) {
			TLObject account = entry.getKey();
			List<Line> lines = chronological(entry.getValue());
			Line first = lines.get(0);
			BigDecimal implied = BigDecimal.valueOf(first.stated()).subtract(BigDecimal.valueOf(first.value()));
			BigDecimal value = OpeningBalances.cash(implied, bookedBefore(account, postings(lines), first.day()));
			if (value != null) {
				open(first.day().minusDays(1), account, value, value, null, counts);
			}
		}
	}

	private void openBalance(ProposedSnapshot proposal, TLObject account, int[] counts) {
		if (proposal.totalValue() == null) {
			return;
		}
		BigDecimal value =
			OpeningBalances.cash(proposal.totalValue(), booked(account, "value", proposal.snapshotDate()));
		if (value != null) {
			open(proposal.snapshotDate(), account, value, value, null, counts);
		}
	}

	private void openPositions(ProposedSnapshot proposal, TLObject depot, int[] counts, List<String> reasons) {
		Map<TLObject, BigDecimal[]> stated = new LinkedHashMap<>();
		for (ProposedSnapshotPosition proposed : proposal.positions()) {
			TLObject instrument = instrument(proposed.isin(), proposed.wkn(), proposed.name());
			BigDecimal value = proposed.value() != null ? proposed.value()
				: proposed.price() != null ? proposed.quantity().multiply(proposed.price()) : null;
			BigDecimal[] sums = stated.computeIfAbsent(instrument, x -> new BigDecimal[] { BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO });
			sums[0] = sums[0].add(proposed.quantity());
			// A row without value and price leaves the value of the whole position unknown.
			sums[1] = sums[1] == null || value == null ? null : sums[1].add(value);
			// The cost the bank states, if it states it for all rows of the position.
			sums[2] = sums[2] == null || proposed.costValue() == null ? null : sums[2].add(proposed.costValue());
		}
		for (Map.Entry<TLObject, BigDecimal[]> entry : stated.entrySet()) {
			TLObject instrument = entry.getKey();
			List<TLObject> accounts = positionAccounts(depot, instrument);
			double quantity = 0;
			double value = 0;
			for (TLObject account : accounts) {
				quantity += booked(account, "amount", proposal.snapshotDate());
				value += booked(account, "value", proposal.snapshotDate());
			}
			BigDecimal[] sums = entry.getValue();
			// What the position cost is the better cost basis than what it was worth that day.
			OpeningBalances.Opening opening =
				OpeningBalances.position(sums[0], sums[2] != null ? sums[2] : sums[1], null, quantity, value);
			if (opening.refusal() != null) {
				reasons.add("Snapshot of " + proposal.snapshotDate() + " for " + label(depot) + ", "
					+ describe(instrument) + ": booked quantity " + plain(quantity) + ", snapshot quantity "
					+ entry.getValue()[0].stripTrailingZeros().toPlainString() + ": " + opening.refusal() + ".");
				continue;
			}
			if (!opening.books()) {
				continue;
			}
			TLObject account;
			if (accounts.isEmpty()) {
				account = positionAccount(depot, instrument);
				counts[0]++;
			} else {
				account = accounts.get(0);
			}
			open(proposal.snapshotDate(), account, opening.amount(), opening.value(), instrument, counts);
		}
	}

	/** Books one opening balance against the equity account of the opening balances. */
	private void open(LocalDate day, TLObject account, BigDecimal amount, BigDecimal value, TLObject instrument,
			int[] counts) {
		if (accounts(CATEGORY, OpeningBalances.CATEGORY).isEmpty()) {
			counts[0]++;
		}
		TLObject equity = account(new AccountRef.Category(OpeningBalances.CATEGORY, null, "Equity"), null);

		TLObject transaction = Fin.create("Transaction");
		transaction.tUpdateByName("executedAt", Fin.date(day));
		transaction.tUpdateByName("description",
			text(OPENING_PREFIX + "description", "Opening balance {0}",
				String.valueOf((instrument != null ? instrument : account).tValueByName("name"))));
		transaction.tUpdateByName("kind", Fin.classifier("TransactionKind", "Opening"));
		transaction.tUpdateByName("notes", text(OPENING_PREFIX + "notes",
			"Taken over from the document \"{0}\", balance of {1}.", String.valueOf(_document.tValueByName("fileName")),
			day.toString()));

		List<TLObject> postings = new ArrayList<>();
		postings.add(openingPosting(account, amount, value));
		if (value.signum() != 0) {
			postings.add(openingPosting(equity, value.negate(), value.negate()));
		}
		transaction.tUpdateByName("postings", postings);
		BalanceStatusRule.update(transaction);
		counts[1]++;
	}

	private static TLObject openingPosting(TLObject account, BigDecimal amount, BigDecimal value) {
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(amount.doubleValue()));
		posting.tUpdateByName("value", Double.valueOf(value.doubleValue()));
		return posting;
	}

	/** A text of the application in the language of the user, with its arguments filled in. */
	private static String text(String key, String fallback, String... arguments) {
		String result = Resources.getInstance().getString(ResKey.fallback(ResKey.legacy(key), ResKey.text(fallback)));
		for (int n = 0; n < arguments.length; n++) {
			result = result.replace("{" + n + "}", arguments[n]);
		}
		return result;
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
	 *
	 * <p>
	 * The reason names what is compared: the sum of the postings, how much of it comes from the
	 * lines of this document (booked now or recognized by their row key), the balance of the bank
	 * and the difference (bank minus postings: a positive difference is missing in the books).
	 * </p>
	 */
	private List<String> reconcileCash(ProposedSnapshot proposal, TLObject account) {
		List<String> differences = new ArrayList<>();
		if (proposal.totalValue() == null) {
			return differences;
		}
		double booked = booked(account, "value", proposal.snapshotDate());
		double stated = proposal.totalValue().doubleValue();
		if (Math.abs(booked - stated) >= BalanceStatusRule.TOLERANCE) {
			double own = 0;
			for (TLObject posting : _own) {
				if (posting.tValueByName("account") == account
					&& !PostingOrder.day(posting).isAfter(proposal.snapshotDate())) {
					own += ((Number) posting.tValueByName("value")).doubleValue();
				}
			}
			differences.add("Balance of " + label(account) + " on " + proposal.snapshotDate() + ": postings sum to "
				+ money(booked) + " (" + money(own) + " of it from this document), the bank states " + money(stated)
				+ "; difference " + money(stated - booked) + ".");
		}
		return differences;
	}

	/**
	 * A line of the document that states the balance of its account after it.
	 *
	 * @param posting
	 *        The posting of the line, booked now or earlier.
	 * @param day
	 *        The day the bank booked the line.
	 * @param stated
	 *        The balance the bank states after the line.
	 * @param number
	 *        The position of the line in this document counted from its oldest line,
	 *        <code>null</code> if the script gives none.
	 */
	private record Line(TLObject posting, LocalDate day, double stated, Integer number) {

		double value() {
			return ((Number) posting.tValueByName("value")).doubleValue();
		}
	}

	/**
	 * Compares the balance each line of the document states with the postings on its account.
	 *
	 * <p>
	 * Per account, the lines are taken from the oldest to the newest: by their position in the
	 * document (<code>sourceLine</code>), and for a result without positions in the order of the
	 * result or its reverse, whichever the stated balances follow. A posting on the account counts
	 * at the booking day of the bank, or else at the day of its transaction; the rule is the one of
	 * {@link PostingOrder}.
	 * </p>
	 * <ul>
	 * <li><b>Opening</b>: the balance before the first line (its stated balance minus its value)
	 * must be the sum of the postings before the day of that line. If it is not, the history of the
	 * account is incomplete: that is reported in a single reason, and the lines are not compared.</li>
	 * <li><b>Per line</b>: the stated balance must be the sum of the postings up to and including
	 * the line: the opening, the lines of the document up to this one, and the other postings on the
	 * account from the day of the first line on - those of an earlier day than the line, and those
	 * of its day by the convention of {@link PostingOrder}: before the lines of this document if
	 * they come from a document uploaded earlier, after its last line of that day otherwise (the
	 * bank defines no order between the lines of different documents within a day). A line is
	 * reported if it differs and its difference is not the one of the line before it, so that one
	 * wrong or missing posting is reported once, at its day.</li>
	 * </ul>
	 */
	private List<String> reconcileStatedBalances() {
		List<String> differences = new ArrayList<>();
		for (Map.Entry<TLObject, List<Line>> entry : linesByAccount().entrySet()) {
			reconcileStatedBalances(differences, entry.getKey(), chronological(entry.getValue()));
		}
		return differences;
	}

	/** The lines of the document stating a balance, by their account. */
	private Map<TLObject, List<Line>> linesByAccount() {
		Map<TLObject, List<Line>> byAccount = new LinkedHashMap<>();
		for (Line line : _lines) {
			byAccount.computeIfAbsent((TLObject) line.posting().tValueByName("account"), x -> new ArrayList<>())
				.add(line);
		}
		return byAccount;
	}

	private static Set<TLObject> postings(List<Line> lines) {
		Set<TLObject> own = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Line line : lines) {
			own.add(line.posting());
		}
		return own;
	}

	/**
	 * The sum of the values of the postings on the account before the given day, without the given
	 * lines of the document.
	 */
	private static double bookedBefore(TLObject account, Set<TLObject> own, LocalDate day) {
		double before = 0;
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			if (posting.tValid() && posting.tContainer() != null && !own.contains(posting)
				&& PostingOrder.day(posting).isBefore(day)) {
				before += ((Number) posting.tValueByName("value")).doubleValue();
			}
		}
		return before;
	}

	private void reconcileStatedBalances(List<String> differences, TLObject account, List<Line> lines) {
		Date uploaded = (Date) _document.tValueByName("uploadedAt");
		Set<TLObject> own = postings(lines);
		Line first = lines.get(0);
		double before = bookedBefore(account, own, first.day());
		// The postings of other sources from the day of the first line on.
		List<TLObject> others = new ArrayList<>();
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			if (posting.tValid() && posting.tContainer() != null && !own.contains(posting)
				&& !PostingOrder.day(posting).isBefore(first.day())) {
				others.add(posting);
			}
		}

		double opening = first.stated() - first.value();
		if (Math.abs(opening - before) >= BalanceStatusRule.TOLERANCE) {
			differences.add("Stated balance of " + label(account) + ": opening difference " + money(opening - before)
				+ " before " + first.day() + ": the postings before that day sum to " + money(before)
				+ ", the first line of the document implies " + money(opening)
				+ ". The lines of the document were not compared.");
			return;
		}

		double running = before;
		double previous = 0;
		for (int n = 0; n < lines.size(); n++) {
			Line line = lines.get(n);
			running += line.value();
			boolean endOfDay = n == lines.size() - 1 || !lines.get(n + 1).day().equals(line.day());
			double booked = running;
			for (TLObject posting : others) {
				LocalDate day = PostingOrder.day(posting);
				Date otherUpload = PostingOrder.uploadedAt(posting);
				boolean earlierDocument = otherUpload != null && uploaded != null && otherUpload.before(uploaded);
				if (day.isBefore(line.day()) || (day.equals(line.day()) && (endOfDay || earlierDocument))) {
					booked += ((Number) posting.tValueByName("value")).doubleValue();
				}
			}
			double difference = line.stated() - booked;
			if (Math.abs(difference) >= BalanceStatusRule.TOLERANCE
				&& Math.abs(difference - previous) >= BalanceStatusRule.TOLERANCE) {
				differences.add("Stated balance of " + label(account) + " on " + line.day()
					+ ": the postings up to and including this line sum to " + money(booked) + ", the bank states "
					+ money(line.stated()) + "; difference " + money(difference) + ".");
			}
			previous = difference;
		}
	}

	/**
	 * The lines from the oldest to the newest: by their position in the document, if every line has
	 * one. Otherwise the given order or its reverse, whichever has fewer lines whose stated balance
	 * does not follow from the line before; the dates decide a tie.
	 */
	private static List<Line> chronological(List<Line> lines) {
		if (lines.stream().allMatch(line -> line.number() != null)) {
			List<Line> result = new ArrayList<>(lines);
			result.sort(Comparator.comparing(Line::number));
			return result;
		}
		int forward = 0;
		int backward = 0;
		for (int n = 0; n + 1 < lines.size(); n++) {
			Line line = lines.get(n);
			Line next = lines.get(n + 1);
			if (Math.abs(next.stated() - line.stated() - next.value()) >= BalanceStatusRule.TOLERANCE) {
				forward++;
			}
			if (Math.abs(line.stated() - next.stated() - line.value()) >= BalanceStatusRule.TOLERANCE) {
				backward++;
			}
		}
		boolean reverse = backward < forward
			|| (backward == forward && lines.get(0).day().isAfter(lines.get(lines.size() - 1).day()));
		if (!reverse) {
			return lines;
		}
		List<Line> result = new ArrayList<>(lines);
		Collections.reverse(result);
		return result;
	}

	/** The day of the transaction of a posting. */
	private static LocalDate transactionDay(TLObject posting) {
		return Fin.day((Date) posting.tContainer().tValueByName("executedAt"));
	}

	/** An amount of money with two decimals. */
	private static String money(double amount) {
		BigDecimal rounded = BigDecimal.valueOf(amount).setScale(2, RoundingMode.HALF_UP);
		return rounded.signum() == 0 ? "0.00" : rounded.toPlainString();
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
	 * the account up to and including the given day. A posting counts at the day of
	 * {@link PostingOrder#day(TLObject)}.
	 */
	private static double booked(TLObject account, String attribute, LocalDate day) {
		double sum = 0;
		for (TLObject posting : Fin.referers(account, "Posting", "account")) {
			TLObject transaction = posting.tValid() ? posting.tContainer() : null;
			if (transaction == null) {
				continue;
			}
			LocalDate counted = PostingOrder.day(posting);
			if (counted != null && counted.isAfter(day)) {
				continue;
			}
			sum += ((Number) posting.tValueByName(attribute)).doubleValue();
		}
		return sum;
	}
}
