/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.basic.util.ResKey;
import com.top_logic.model.TLObject;
import com.top_logic.model.impl.TransientObjectFactory;
import com.top_logic.util.Resources;

import haumacher.de.finanzen.importer.Fin;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.SideEffectFree;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

/**
 * What the views and the model display of accounts, depots and positions without storing it, as
 * TL-Script functions: every public static method is the function <code>finLedger</code> + its
 * capitalized name. The rules are described at {@link Accounts} and {@link Positions}.
 *
 * <p>
 * All functions only read the books.
 * </p>
 */
@ScriptPrefix(LedgerFunctions.PREFIX)
public class LedgerFunctions extends TLScriptFunctions {

	/**
	 * The common prefix of the names of the ledger functions.
	 */
	public static final String PREFIX = "finLedger";

	/**
	 * The institution of an account: its own, otherwise the one of the nearest account above it.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 * @return The <code>finanzen:Institution</code>, nothing if there is none.
	 */
	@SideEffectFree
	public static TLObject institution(@Mandatory TLObject account) {
		return Accounts.institution(account);
	}

	/**
	 * The holders of an account: its own, otherwise those of the nearest account above it that has
	 * some.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 * @return The <code>tl.accounts:Person</code>s, empty if there are none.
	 */
	@SideEffectFree
	public static List<TLObject> holders(@Mandatory TLObject account) {
		return Accounts.holders(account);
	}

	/**
	 * The main identifier of an account: one of its identifiers valid today, an IBAN before an
	 * account number before a depot number; never a category key.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 * @return The identifier, nothing if the account has none.
	 */
	@SideEffectFree
	public static String mainIdentifier(@Mandatory TLObject account) {
		return Accounts.mainIdentifier(account, LocalDate.now());
	}

	/**
	 * The label of an account: its name with its institution and the end of its main identifier.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 */
	@SideEffectFree
	public static String accountLabel(@Mandatory TLObject account) {
		return Accounts.label(account, LocalDate.now());
	}

	/**
	 * The label of a transaction: its day of execution and its description.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 */
	@SideEffectFree
	public static String transactionLabel(@Mandatory TLObject transaction) {
		return Accounts.transactionLabel(transaction, Accounts.locale());
	}

	/**
	 * The label of a snapshot: the name of its account and its day.
	 *
	 * @param snapshot
	 *        A <code>finanzen:Snapshot</code>.
	 */
	@SideEffectFree
	public static String snapshotLabel(@Mandatory TLObject snapshot) {
		return Accounts.snapshotLabel(snapshot, Accounts.locale());
	}

	/**
	 * The label of a posting: the name of its account and its amount.
	 *
	 * @param posting
	 *        A <code>finanzen:Posting</code>.
	 */
	@SideEffectFree
	public static String postingLabel(@Mandatory TLObject posting) {
		return Accounts.postingLabel(posting, Accounts.locale());
	}

	/**
	 * All depots: the accounts carrying a depot number, ordered by name.
	 */
	@SideEffectFree
	public static List<TLObject> depots() {
		return Positions.depots();
	}

	/**
	 * The depot number of an account.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 * @return The number, nothing if the account is no depot.
	 */
	@SideEffectFree
	public static String depotNumber(@Mandatory TLObject account) {
		return Positions.depotNumber(account);
	}

	/**
	 * The positions of a depot: its sub-accounts bound to an instrument, ordered by name.
	 *
	 * @param depot
	 *        A <code>finanzen:Account</code>.
	 * @param all
	 *        Whether to include the positions holding no shares that the reference snapshot does
	 *        not list.
	 */
	@SideEffectFree
	public static List<TLObject> positions(@Mandatory TLObject depot, boolean all) {
		return Positions.positions(depot, all);
	}

	/**
	 * The sum of the amounts of all postings on an account: the shares of a position.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 */
	@SideEffectFree
	public static double quantity(@Mandatory TLObject account) {
		return Positions.quantity(account);
	}

	/**
	 * The sum of the values (EUR) of all postings on an account.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 */
	@SideEffectFree
	public static double bookedValue(@Mandatory TLObject account) {
		return Positions.bookedValue(account);
	}

	/**
	 * The sum of the values booked on an account and on all accounts below it, in EUR.
	 *
	 * @param account
	 *        The <code>finanzen:Account</code>.
	 */
	@SideEffectFree
	public static double totalValue(@Mandatory TLObject account) {
		return Gains.cents(Positions.totalValue(account));
	}

	/**
	 * The sum of the booked values of all positions of a depot.
	 *
	 * @param depot
	 *        A <code>finanzen:Account</code>.
	 */
	@SideEffectFree
	public static double depotBookedValue(@Mandatory TLObject depot) {
		return Positions.depotBookedValue(depot);
	}

	/**
	 * The newest snapshot of an account itself.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 * @return The <code>finanzen:Snapshot</code>, nothing if there is none.
	 */
	@SideEffectFree
	public static TLObject newestSnapshot(@Mandatory TLObject account) {
		return Positions.newestSnapshot(account);
	}

	/**
	 * The reference snapshot of a position: the newest of the snapshots of its depot listing
	 * positions and the snapshots of the position account itself.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 * @return The <code>finanzen:Snapshot</code>, nothing if no snapshot covers the position.
	 */
	@SideEffectFree
	public static TLObject referenceSnapshot(@Mandatory TLObject position) {
		return Positions.referenceSnapshot(position);
	}

	/**
	 * The quantity the reference snapshot of a position states for it; 0 if a snapshot of the whole
	 * depot does not list the instrument.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 * @return The quantity, nothing without reference snapshot.
	 */
	@SideEffectFree
	public static Double snapshotQuantity(@Mandatory TLObject position) {
		return Positions.snapshotQuantity(position);
	}

	/**
	 * The price per share the reference snapshot of a position states.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 * @return The price, nothing if the snapshot states none.
	 */
	@SideEffectFree
	public static Double snapshotPrice(@Mandatory TLObject position) {
		return Positions.snapshotPrice(position);
	}

	/**
	 * The value the reference snapshot of a position states for it.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 * @return The value, nothing if the snapshot states none.
	 */
	@SideEffectFree
	public static Double snapshotValue(@Mandatory TLObject position) {
		return Positions.snapshotValue(position);
	}

	/**
	 * The quantity booked on a position up to and including the day of its reference snapshot minus
	 * the quantity of that snapshot: 0 if the books explain the snapshot.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 * @return The difference, nothing without snapshot quantity.
	 */
	@SideEffectFree
	public static Double difference(@Mandatory TLObject position) {
		return Positions.difference(position);
	}

	/**
	 * The postings of an account in the order of its ledger: by the day the bank booked them (or
	 * else the day of their transaction), within a day by source document (the one uploaded first
	 * comes first, postings entered by hand last) and by their line in that document.
	 *
	 * @param postings
	 *        Objects of type <code>finanzen:Posting</code>.
	 * @return The postings in that order.
	 */
	@SideEffectFree
	public static List<TLObject> sorted(Collection<? extends TLObject> postings) {
		return postings == null ? List.of() : PostingOrder.sorted(postings);
	}

	/**
	 * The periods the ledger of an account can be shown for: <code>"last12"</code> (the last twelve
	 * months), the years with postings on the account from the newest to the oldest, and
	 * <code>"all"</code>.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>; without one only the two fixed periods.
	 */
	@SideEffectFree
	public static List<String> periods(TLObject account) {
		return Ledger.periods(account);
	}

	/**
	 * The period the ledger of an account is shown with at first: the last twelve months if the
	 * account has a posting in them, otherwise the newest year with postings, and
	 * <code>"all"</code> for an account without postings.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>.
	 */
	@SideEffectFree
	public static String defaultPeriod(TLObject account) {
		return Ledger.defaultPeriod(account, LocalDate.now());
	}

	/**
	 * The ledger of an account for a period: the postings of the period in the order of the ledger,
	 * the balance carried forward into it, the balance after each line and the closing balance. All
	 * of it is computed from the postings, see {@link Ledger}.
	 *
	 * @param account
	 *        A <code>finanzen:Account</code>; without one the ledger is empty.
	 * @param period
	 *        <code>"last12"</code>, a year (<code>"2026"</code>) or <code>"all"</code>.
	 * @param carryLabel
	 *        The purpose text of the line carrying the balance forward.
	 * @return A dictionary with the entries <code>rows</code> (the lines: for a period with a
	 *         beginning first a line that is no stored posting and carries the balance of all
	 *         postings before the period as its amount and value, then the postings of the period),
	 *         <code>runningAmount</code> and <code>runningValue</code> (the balance after each line,
	 *         by line), <code>carryAmount</code>, <code>carryValue</code>,
	 *         <code>closingAmount</code>, <code>closingValue</code> (the balance at the end of the
	 *         period), <code>amount</code> and <code>value</code> (the sums over all postings of the
	 *         account).
	 */
	@SideEffectFree
	public static Map<String, Object> sheet(TLObject account, String period, Object carryLabel) {
		Map<String, Object> result = new LinkedHashMap<>();
		List<TLObject> rows = new ArrayList<>();
		Map<TLObject, Double> runningAmount = new HashMap<>();
		Map<TLObject, Double> runningValue = new HashMap<>();
		result.put("rows", rows);
		result.put("runningAmount", runningAmount);
		result.put("runningValue", runningValue);
		if (account == null) {
			for (String sum : new String[] { "carryAmount", "carryValue", "closingAmount", "closingValue", "amount",
				"value" }) {
				result.put(sum, Double.valueOf(0));
			}
			return result;
		}
		Ledger.Sheet sheet = Ledger.sheet(account, period, LocalDate.now());
		if (sheet.period().from() != null) {
			// Not stored: a line for display that states the balance the period starts with.
			TLObject carry = TransientObjectFactory.INSTANCE.createObject(Fin.type("Posting"));
			carry.tUpdateByName("account", account);
			carry.tUpdateByName("amount", Double.valueOf(sheet.carryAmount().doubleValue()));
			carry.tUpdateByName("value", Double.valueOf(sheet.carryValue().doubleValue()));
			carry.tUpdateByName("bookingDate", Ledger.firstDay(sheet.period()));
			carry.tUpdateByName("purpose", carryLabel instanceof ResKey key ? Resources.getInstance().getString(key)
				: carryLabel == null ? null : carryLabel.toString());
			rows.add(carry);
			runningAmount.put(carry, Double.valueOf(sheet.carryAmount().doubleValue()));
			runningValue.put(carry, Double.valueOf(sheet.carryValue().doubleValue()));
		}
		for (TLObject posting : sheet.rows()) {
			rows.add(posting);
			runningAmount.put(posting, Double.valueOf(sheet.runningAmount(posting).doubleValue()));
			runningValue.put(posting, Double.valueOf(sheet.runningValue(posting).doubleValue()));
		}
		result.put("carryAmount", Double.valueOf(sheet.carryAmount().doubleValue()));
		result.put("carryValue", Double.valueOf(sheet.carryValue().doubleValue()));
		result.put("closingAmount", Double.valueOf(sheet.closingAmount().doubleValue()));
		result.put("closingValue", Double.valueOf(sheet.closingValue().doubleValue()));
		result.put("amount", Double.valueOf(sheet.totalAmount().doubleValue()));
		result.put("value", Double.valueOf(sheet.totalValue().doubleValue()));
		return result;
	}

	/**
	 * The transactions that are not balanced, for the inbox: found through their balance status
	 * without reading the balanced ones.
	 */
	@SideEffectFree
	public static List<TLObject> unbalanced() {
		return Transactions.unbalanced();
	}

	/**
	 * The documents that need attention, for the inbox: those not parsed yet, parsed with an error
	 * or with inconsistent content, and the receipts with a proposal of the assistant that is not
	 * decided yet, found through their parse status.
	 */
	@SideEffectFree
	public static List<TLObject> documentsToCheck() {
		return Transactions.documentsToCheck();
	}

	/**
	 * The open amount of a transaction: the sum of the values of its postings in EUR. For a
	 * one-sided transaction that is the amount of its line with its sign.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The amount, nothing for a balanced transaction.
	 */
	@SideEffectFree
	public static Double openAmount(@Mandatory TLObject transaction) {
		return Transactions.openAmount(transaction);
	}

	/**
	 * The turnover of a transaction in EUR: the sum of the positive values of its postings or of the
	 * negative ones without sign, whichever is larger.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The turnover, nothing for a transaction without postings.
	 */
	@SideEffectFree
	public static Double turnover(@Mandatory TLObject transaction) {
		return Transactions.turnover(transaction);
	}

	/**
	 * The accounts of the postings of a transaction in their order, each once.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 */
	@SideEffectFree
	public static List<TLObject> accounts(@Mandatory TLObject transaction) {
		return Transactions.accounts(transaction);
	}

	/**
	 * The counterparty of a transaction: the one of its first posting that states one.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The name, nothing if no posting states one.
	 */
	@SideEffectFree
	public static String counterparty(@Mandatory TLObject transaction) {
		return Transactions.counterparty(transaction);
	}

	/**
	 * The purpose of a transaction: the one of its first posting that states one, as one line.
	 *
	 * @param transaction
	 *        A <code>finanzen:Transaction</code>.
	 * @return The purpose, nothing if no posting states one.
	 */
	@SideEffectFree
	public static String purpose(@Mandatory TLObject transaction) {
		return Transactions.purpose(transaction);
	}

	/**
	 * The transactions of a document: those with a posting that has a source naming the document.
	 *
	 * @param document
	 *        A <code>finanzen:Document</code>.
	 */
	@SideEffectFree
	public static List<TLObject> transactionsOf(@Mandatory TLObject document) {
		return PostingSources.transactionsOf(document);
	}
}
