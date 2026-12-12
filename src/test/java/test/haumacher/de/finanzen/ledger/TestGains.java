/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;

import com.top_logic.basic.config.ConfigurationException;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLModel;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.ExprFormat;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.model.search.expr.query.QueryExecutor;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.GainFunctions;
import haumacher.de.finanzen.ledger.Gains;
import haumacher.de.finanzen.ledger.Gains.Summary;
import haumacher.de.finanzen.ledger.Lots;
import haumacher.de.finanzen.ledger.Positions;

/**
 * Test of the gains of positions ({@link Gains}, {@link Lots}), also as the TL-Script functions
 * {@link GainFunctions}: lots first in first out, realized and unrealized gain, costs, taxes, income,
 * the special cases and the period. All data is invented, every expected number is computed by hand
 * in the comment beside it.
 *
 * <p>
 * The test starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestGains extends AbstractFinanzenTest {

	private static final double CENT = 0.000001;

	private TLObject _cash;

	private TLObject _depot;

	private TLObject _other;

	private TLObject _share;

	private TLObject _bond;

	private TLObject _fees;

	private TLObject _taxes;

	private TLObject _dividends;

	private TLObject _interest;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_cash = account("Giro", "Asset", "IBAN", IBAN);
		_depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		_other = account("Zweitdepot", "Asset", "DepotNumber", "9988776655");
		_share = instrument("Test AG", "DE000TEST001");
		_bond = instrument("Test Anleihe", "DE000TEST002");
		_fees = account("Gebühren", "Expense", "Category", "fee");
		_taxes = account("Steuern", "Expense", "Category", "tax");
		_dividends = account("Dividenden", "Income", "Category", "dividend");
		_interest = account("Zinsen", "Income", "Category", "interest");
	}

	// Building the books.

	private static TLObject instrument(String name, String isin) {
		try (Transaction tx = begin()) {
			TLObject instrument = Fin.create("Instrument");
			instrument.tUpdateByName("name", name);
			instrument.tUpdateByName("isin", isin);
			tx.commit();
			return instrument;
		}
	}

	private static TLObject position(TLObject depot, TLObject instrument) {
		TLObject account = account((String) instrument.tValueByName("name"), "Asset", null, null);
		try (Transaction tx = begin()) {
			account.tUpdateByName("parent", depot);
			account.tUpdateByName("instrument", instrument);
			tx.commit();
		}
		return account;
	}

	/** A posting to be: account, amount, value, and optionally the instrument it names. */
	private record P(TLObject account, double amount, double value, TLObject instrument) {
		// Pure data.
	}

	private static P p(TLObject account, double amount, double value) {
		return new P(account, amount, value, null);
	}

	/** A posting on a money or category account: amount and value are the same. */
	private static P p(TLObject account, double value) {
		return new P(account, value, value, null);
	}

	private static P named(TLObject account, double value, TLObject instrument) {
		return new P(account, value, value, instrument);
	}

	/**
	 * Books a transaction with the given postings and the money that balances it on the bank
	 * account.
	 *
	 * @return The first posting.
	 */
	private TLObject book(String kind, LocalDate day, P... parts) {
		try (Transaction tx = begin()) {
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", Fin.date(day));
			transaction.tUpdateByName("kind", kind == null ? null : Fin.classifier("TransactionKind", kind));
			List<TLObject> postings = new ArrayList<>();
			double sum = 0;
			for (P part : parts) {
				TLObject posting = Fin.create("Posting");
				posting.tUpdateByName("account", part.account());
				posting.tUpdateByName("amount", Double.valueOf(part.amount()));
				posting.tUpdateByName("value", Double.valueOf(part.value()));
				posting.tUpdateByName("instrument", part.instrument());
				postings.add(posting);
				sum += part.value();
			}
			if (Math.abs(sum) > 0.001) {
				TLObject money = Fin.create("Posting");
				money.tUpdateByName("account", _cash);
				money.tUpdateByName("amount", Double.valueOf(-sum));
				money.tUpdateByName("value", Double.valueOf(-sum));
				postings.add(money);
			}
			transaction.tUpdateByName("postings", postings);
			tx.commit();
			return postings.get(0);
		}
	}

	private TLObject buy(TLObject position, LocalDate day, double quantity, double price) {
		return book("Buy", day, p(position, quantity, quantity * price));
	}

	private TLObject sell(TLObject position, LocalDate day, double quantity, double price) {
		return book("Sell", day, p(position, -quantity, -quantity * price));
	}

	private static void set(TLObject object, String attribute, Object value) {
		try (Transaction tx = begin()) {
			object.tUpdateByName(attribute, value);
			tx.commit();
		}
	}

	private static TLObject document(String name, TLObject account) {
		TLObject document = Fin.create("Document");
		document.tUpdateByName("fileName", name);
		document.tUpdateByName("uploadedAt", new Date());
		document.tUpdateByName("contentHash", name);
		document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
		document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Parsed"));
		document.tUpdateByName("account", account);
		return document;
	}

	/** A snapshot of the depot listing the instrument with the given quantity and price. */
	private static void snapshot(TLObject depot, LocalDate day, TLObject instrument, double quantity, double price) {
		try (Transaction tx = begin()) {
			TLObject snapshot = Fin.create("Snapshot");
			snapshot.tUpdateByName("account", depot);
			snapshot.tUpdateByName("snapshotDate", Fin.date(day));
			snapshot.tUpdateByName("sourceDocument", document("snapshot-" + day + ".pdf", depot));
			TLObject row = Fin.create("SnapshotPosition");
			row.tUpdateByName("instrument", instrument);
			row.tUpdateByName("quantity", Double.valueOf(quantity));
			row.tUpdateByName("price", Double.valueOf(price));
			row.tUpdateByName("value", Double.valueOf(quantity * price));
			snapshot.tUpdateByName("positions", List.of(row));
			tx.commit();
		}
	}

	private static LocalDate day(int year, int month, int day) {
		return LocalDate.of(year, month, day);
	}

	private static Object script(String script, Object... args) {
		TLModel model = ModelService.getApplicationModel();
		try {
			return QueryExecutor.compile(PersistencyLayer.getKnowledgeBase(), model,
				SearchBuilder.toSearchExpression(model, ExprFormat.INSTANCE.getValue("test", script))).execute(args);
		} catch (ConfigurationException ex) {
			throw new AssertionError(ex);
		}
	}

	private static void assertNumber(double expected, Object actual) {
		assertNotNull(actual);
		assertEquals(expected, ((Number) actual).doubleValue(), CENT);
	}

	private static Summary all(TLObject scope) {
		return Gains.summary(scope, null);
	}

	// The example of the issue.

	/** Buy 10 @ 100, buy 5 @ 120, sell 8 @ 130. */
	private TLObject example() {
		TLObject position = position(_depot, _share);
		buy(position, day(2031, 1, 10), 10, 100);
		buy(position, day(2031, 2, 10), 5, 120);
		sell(position, day(2031, 3, 10), 8, 130);
		return position;
	}

	public void testFifo() {
		TLObject position = example();

		assertNumber(7, Positions.quantity(position));
		Summary summary = all(position);
		// The sale takes 8 of the 10 @ 100: 8 * 130 - 8 * 100.
		assertNumber(240, summary.realized());
		// 2 @ 100 + 5 @ 120.
		assertNumber(800, summary.costBasis());
		assertNull("No price, no unrealized gain.", summary.unrealized());
		assertNull(summary.marketValue());
		assertNull(Gains.priceDay(position));
		assertNumber(240, summary.result());
		assertNull(summary.statedDifference());
		assertNumber(0, summary.uncovered());

		List<Lots.Lot> lots = Gains.of(position).lots().lots();
		assertEquals(2, lots.size());
		assertNumber(10, lots.get(0).quantity());
		assertNumber(2, lots.get(0).remaining());
		assertNumber(200, lots.get(0).remainingCost());
		assertNumber(100, lots.get(0).unitCost());
		assertNumber(5, lots.get(1).remaining());
		assertNumber(600, lots.get(1).remainingCost());
		List<Lots.Disposal> sales = Gains.of(position).lots().disposals();
		assertEquals(1, sales.size());
		assertNumber(8, sales.get(0).quantity());
		assertNumber(1040, sales.get(0).proceeds());
		assertNumber(800, sales.get(0).cost());
		assertNumber(240, sales.get(0).gain());

		// A price of 125: 7 * 125 - 800.
		snapshot(_depot, day(2031, 12, 31), _share, 7, 125);
		summary = all(position);
		assertNumber(875, summary.marketValue());
		assertNumber(75, summary.unrealized());
		assertEquals(day(2031, 12, 31), Gains.priceDay(position));
		// 240 + 75.
		assertNumber(315, summary.result());
	}

	/** An older buy that is booked afterwards changes every number; nothing stored has to be corrected. */
	public void testOlderBuyBookedLater() {
		TLObject position = example();
		snapshot(_depot, day(2031, 12, 31), _share, 7, 125);

		buy(position, day(2030, 6, 1), 4, 50);

		assertNumber(11, Positions.quantity(position));
		Summary summary = all(position);
		// The sale now takes the 4 @ 50 and 4 of the 10 @ 100: 1040 - 600.
		assertNumber(440, summary.realized());
		// 6 @ 100 + 5 @ 120.
		assertNumber(1200, summary.costBasis());
		// 11 * 125 - 1200.
		assertNumber(175, summary.unrealized());
		assertEquals(3, Gains.of(position).lots().lots().size());
		assertEquals(day(2030, 6, 1), Gains.of(position).lots().lots().get(0).day());
	}

	public void testSellEverything() {
		TLObject position = example();
		sell(position, day(2032, 4, 1), 7, 140);
		snapshot(_depot, day(2032, 12, 31), _bond, 1, 99);

		assertNumber(0, Positions.quantity(position));
		Summary summary = all(position);
		assertNumber(0, summary.costBasis());
		assertNull("Nothing held, no unrealized gain.", summary.unrealized());
		// 240 + (7 * 140 - 800).
		assertNumber(420, summary.realized());
		assertNumber(420, summary.result());
		assertNumber(240, Gains.summary(position, Integer.valueOf(2031)).realized());
		assertNumber(180, Gains.summary(position, Integer.valueOf(2032)).realized());
		assertNumber(0, Gains.summary(position, Integer.valueOf(2033)).realized());

		// The position is closed, and it still counts for its depot.
		assertEquals(List.of(), Positions.positions(_depot, false));
		assertNumber(420, all(_depot).realized());
		assertNumber(180, Gains.summary(_depot, Integer.valueOf(2032)).result());
	}

	public void testStatedGain() {
		TLObject position = position(_depot, _share);
		buy(position, day(2031, 1, 10), 10, 100);
		TLObject sale = sell(position, day(2031, 3, 10), 4, 130);
		assertNull("The bank states nothing.", all(position).statedDifference());
		assertNull(script("p -> finGainStatedDifference($p, null)", position));

		// 4 * 130 - 4 * 100.
		set(sale, "statedGain", Double.valueOf(120));
		assertNumber(0, all(position).statedDifference());
		assertNumber(0, script("p -> finGainStatedDifference($p, null)", position));

		// The bank knows of a buy at 80 the books lack: it states 4 * 130 - 4 * 80.
		set(sale, "statedGain", Double.valueOf(200));
		assertNumber(-80, all(position).statedDifference());
		assertNull(Gains.summary(position, Integer.valueOf(2032)).statedDifference());

		// With that buy the books agree.
		buy(position, day(2030, 1, 10), 4, 80);
		assertNumber(0, all(position).statedDifference());
		assertNumber(200, all(position).realized());

		// A second sale without statement does not count for the comparison.
		sell(position, day(2031, 4, 10), 1, 150);
		assertNumber(0, all(position).statedDifference());
		Map<?, ?> row = (Map<?, ?>) ((List<?>) script("p -> finGainSales($p, null)", position)).get(0);
		assertNumber(200, row.get("statedGain"));
		assertNumber(0, row.get("statedDifference"));
		assertNull(((Map<?, ?>) ((List<?>) script("p -> finGainSales($p, null)", position)).get(1)).get("statedGain"));
	}

	/** The costs of a buy are part of its lot, those of a sale reduce the proceeds; taxes are neither. */
	public void testCostsAndTaxes() {
		TLObject position = position(_depot, _share);
		book("Buy", day(2031, 1, 10), p(position, 10, 1000), p(_fees, 10));
		book("Sell", day(2031, 3, 10), p(position, -5, -650), p(_fees, 5), p(_taxes, 20));

		Summary summary = all(position);
		// The lot costs 1010; half of it is left.
		assertNumber(505, summary.costBasis());
		// (650 - 5) - 505.
		assertNumber(140, summary.realized());
		assertNumber(15, summary.costs());
		assertNumber(20, summary.taxes());
		assertNumber(0, summary.income());
		// The costs of the trades are in the gain already.
		assertNumber(140, summary.result());
		assertNumber(120, summary.resultAfterTaxes());
		assertNumber(1010, Gains.of(position).lots().lots().get(0).cost());
		assertNumber(101, Gains.of(position).lots().lots().get(0).unitCost());
		assertNumber(645, Gains.of(position).lots().disposals().get(0).proceeds());

		// A fee for holding the security is a cost outside of a trade: it reduces the result.
		book("Fee", day(2031, 5, 1), named(_fees, 3, _share));
		summary = all(position);
		assertNumber(18, summary.costs());
		assertNumber(505, summary.costBasis());
		assertNumber(140, summary.realized());
		assertNumber(137, summary.result());

		// An account without category key counts by its type; one below the taxes is a tax.
		TLObject custody = account("Depotgebühr", "Expense", null, null);
		TLObject church = account("Kirchensteuer", "Expense", null, null);
		set(church, "parent", _taxes);
		assertEquals(Gains.Role.COST, Gains.role(custody));
		assertEquals(Gains.Role.TAX, Gains.role(church));
		assertEquals(Gains.Role.TAX, Gains.role(_taxes));
		assertEquals(Gains.Role.INCOME, Gains.role(_dividends));
		assertEquals(Gains.Role.NONE, Gains.role(_cash));
		assertEquals(Gains.Role.NONE, Gains.role(position));
	}

	/** Costs of a transaction with several security postings are shared by the size of the values. */
	public void testTwoSecuritiesInOneTransaction() {
		TLObject share = position(_depot, _share);
		TLObject bond = position(_depot, _bond);
		book("Buy", day(2031, 1, 10), p(share, 3, 300), p(bond, 100, 100), p(_fees, 8), named(_taxes, 2, _bond));

		// 300 of 400: 6 of the fee; the tax names the bond.
		assertNumber(306, all(share).costBasis());
		assertNumber(102, all(bond).costBasis());
		assertNumber(6, all(share).costs());
		assertNumber(2, all(bond).costs());
		assertNumber(0, all(share).taxes());
		assertNumber(2, all(bond).taxes());

		// An exchange: one security leaves, the other comes, the fee is shared 1:1.
		book("Buy", day(2031, 6, 10), p(share, -3, -360), p(bond, 360, 360), p(_fees, 10));
		// (360 - 5) - 306.
		assertNumber(49, all(share).realized());
		// 102 + 360 + 5.
		assertNumber(467, all(bond).costBasis());
	}

	public void testOpeningTransferAndSplit() {
		TLObject position = position(_depot, _share);
		TLObject moved = position(_other, _share);

		// An opening balance: its value is the cost basis.
		book("Opening", day(2030, 1, 1), p(position, 10, 500));
		assertNumber(500, all(position).costBasis());

		// 4 shares move to the other depot: no gain, the cost goes along with the value posted there.
		book("Transfer", day(2031, 2, 1), p(position, -4, -200), p(moved, 4, 200));
		assertNumber(300, all(position).costBasis());
		assertNumber(0, all(position).realized());
		assertNumber(200, all(moved).costBasis());
		assertNumber(0, all(moved).realized());
		Lots.Disposal transfer = Gains.of(position).lots().disposals().get(0);
		assertTrue(transfer.transfer());
		assertNumber(200, transfer.cost());
		assertNumber(0, transfer.gain());

		// A transfer out whose posted value is not the cost: the value is not looked at.
		book("Transfer", day(2031, 3, 1), p(position, -1, -999));
		assertNumber(250, all(position).costBasis());
		assertNumber(0, all(position).realized());

		// A split 1:2 of the 5 shares left: 10 shares, the same cost.
		book("Split", day(2031, 4, 1), p(position, 5, 0));
		assertNumber(10, Positions.quantity(position));
		assertNumber(250, all(position).costBasis());
		Lots.Lot lot = Gains.of(position).lots().lots().get(0);
		assertNumber(20, lot.quantity());
		assertNumber(10, lot.remaining());
		assertNumber(25, lot.unitCost());
		assertFalse(Gains.of(position).splitWithoutHolding());

		// 4 * 40 - 4 * 25.
		sell(position, day(2031, 5, 1), 4, 40);
		assertNumber(60, all(position).realized());
		assertNumber(150, all(position).costBasis());

		// A merger 2:1 of the 6 shares left.
		book("Split", day(2031, 6, 1), p(position, -3, 0));
		assertNumber(3, Positions.quantity(position));
		assertNumber(150, all(position).costBasis());
		assertNumber(0, all(position).uncovered());

		// A repayment of capital: no shares, the cost of the lots goes down.
		book(null, day(2031, 7, 1), p(position, 0, -30));
		assertNumber(120, all(position).costBasis());
		assertNumber(60, all(position).realized());
	}

	/** More sold than held: reported, computed with a cost of zero, never an error. */
	public void testShortSale() {
		TLObject position = position(_depot, _share);
		buy(position, day(2031, 1, 10), 5, 100);
		sell(position, day(2031, 3, 10), 8, 130);

		assertNumber(-3, Positions.quantity(position));
		Summary summary = all(position);
		assertNumber(3, summary.uncovered());
		// 1040 - 500: the three shares nobody bought cost nothing.
		assertNumber(540, summary.realized());
		assertNumber(0, summary.costBasis());
		assertNumber(3, script("p -> finGainUncovered($p)", position));
		assertNumber(3, script("d -> finGainUncovered($d)", _depot));
		assertNumber(3, ((Map<?, ?>) ((List<?>) script("p -> finGainSales($p, null)", position)).get(0)).get("uncovered"));

		// A sale without any buy, and a split of nothing.
		TLObject empty = position(_other, _share);
		sell(empty, day(2031, 3, 10), 2, 50);
		book("Split", day(2031, 4, 1), p(empty, -1, 0));
		assertNumber(100, all(empty).realized());
		assertNumber(3, all(empty).uncovered());
		assertTrue(Gains.of(empty).splitWithoutHolding());

		// With the missing buy, nothing is uncovered any more.
		buy(position, day(2031, 2, 10), 3, 110);
		assertNumber(0, all(position).uncovered());
		assertNull(script("p -> finGainUncovered($p)", position));
		assertNumber(1040 - 830, all(position).realized());
	}

	/** A buy and a sale of one day: the buy counts first, in whatever order they were entered. */
	public void testSameDay() {
		TLObject position = position(_depot, _share);
		sell(position, day(2031, 3, 10), 4, 130);
		buy(position, day(2031, 3, 10), 4, 100);

		assertNumber(0, all(position).uncovered());
		assertNumber(120, all(position).realized());
	}

	public void testIncomeByInstrument() {
		TLObject position = example();
		// A dividend of 20 with 5 of taxes: 15 arrive.
		book("Dividend", day(2031, 5, 1), named(_dividends, -20, _share), named(_taxes, 5, _share));
		// Income that names no instrument belongs to no position.
		book("Dividend", day(2031, 5, 2), p(_dividends, -7));

		Summary summary = all(position);
		assertNumber(20, summary.income());
		assertNumber(5, summary.taxes());
		assertNumber(0, summary.costs());
		// 240 + 20.
		assertNumber(260, summary.result());
		assertNumber(255, summary.resultAfterTaxes());
		assertNumber(20, all(_share).income());
		assertNumber(20, all(_depot).income());

		// The same security in a second depot: the books do not say whose dividend it is.
		TLObject second = position(_other, _share);
		buy(second, day(2031, 1, 20), 1, 90);
		assertNull(Gains.position(named(_share)));
		assertNumber(0, all(position).income());
		assertNumber(0, all(second).income());
		assertNumber(240, all(position).result());
		// For the instrument it still counts.
		assertNumber(20, all(_share).income());
		assertNumber(5, all(_share).taxes());

		// A document of the second depot stating the dividend decides.
		try (Transaction tx = begin()) {
			TLObject source = Fin.create("PostingSource");
			source.tUpdateByName("document", document("ertrag.pdf", _other));
			named(_share).tUpdateByName("sources", List.of(source));
			tx.commit();
		}
		assertSame(second, Gains.position(named(_share)));
		assertNumber(20, all(second).income());
		assertNumber(5, all(second).taxes());
		assertNumber(0, all(position).income());
		assertNumber(20, all(_share).income());
	}

	/** The income posting naming the instrument. */
	private TLObject named(TLObject instrument) {
		for (TLObject posting : Fin.referers(instrument, "Posting", "instrument")) {
			if (posting.tValueByName("account") == _dividends) {
				return posting;
			}
		}
		throw new AssertionError("No income posting names the instrument.");
	}

	/** Accrued interest of a bond is income of the position, negative when paid. */
	public void testAccruedInterest() {
		TLObject position = position(_depot, _bond);
		book("Buy", day(2031, 1, 10), p(position, 2000, 1990), p(_interest, 12.33), p(_fees, 9.90));

		Summary summary = all(position);
		assertNumber(1999.90, summary.costBasis());
		assertNumber(-12.33, summary.income());
		assertNumber(9.90, summary.costs());
		assertNumber(-12.33, summary.result());

		book("Sell", day(2031, 7, 10), p(position, -2000, -2010), p(_interest, -40), p(_fees, 9.90));
		summary = all(position);
		// (2010 - 9.90) - 1999.90.
		assertNumber(0.20, summary.realized());
		assertNumber(27.67, summary.income());
		assertNumber(27.87, summary.result());
	}

	public void testYearFilter() {
		TLObject position = position(_depot, _share);
		book("Buy", day(2031, 1, 10), p(position, 10, 1000), p(_fees, 10));
		book("Sell", day(2032, 3, 10), p(position, -4, -520), p(_fees, 4), p(_taxes, 30));
		book("Dividend", day(2032, 6, 1), named(_dividends, -12, _share), named(_taxes, 3, _share));
		book("Sell", day(2033, 3, 10), p(position, -2, -300), p(_taxes, 25));
		book("Dividend", day(2033, 6, 1), named(_dividends, -8, _share));
		snapshot(_depot, day(2033, 12, 31), _share, 4, 150);

		assertEquals(List.of(Integer.valueOf(2033), Integer.valueOf(2032), Integer.valueOf(2031)), Gains.years(position));
		assertEquals(List.of("2033", "2032", "2031"), script("d -> finGainYears($d)", _depot));
		assertEquals(List.of(), script("d -> finGainYears($d)", (Object) null));

		Summary first = Gains.summary(position, Integer.valueOf(2031));
		assertNumber(0, first.realized());
		assertNumber(10, first.costs());
		assertNumber(0, first.taxes());
		assertNumber(0, first.result());

		Summary second = Gains.summary(position, Integer.valueOf(2032));
		// (520 - 4) - 4 * 101.
		assertNumber(112, second.realized());
		assertNumber(12, second.income());
		assertNumber(4, second.costs());
		assertNumber(33, second.taxes());
		// A year has no unrealized gain of its own.
		assertNumber(124, second.result());
		assertNumber(91, second.resultAfterTaxes());

		Summary third = Gains.summary(position, Integer.valueOf(2033));
		// 300 - 2 * 101.
		assertNumber(98, third.realized());
		assertNumber(8, third.income());
		assertNumber(25, third.taxes());
		assertNumber(106, third.result());

		Summary total = all(position);
		assertNumber(210, total.realized());
		assertNumber(20, total.income());
		assertNumber(14, total.costs());
		assertNumber(58, total.taxes());
		// 4 * 150 - 4 * 101.
		assertNumber(196, total.unrealized());
		// The state of today is the same whatever the period.
		assertNumber(196, second.unrealized());
		assertNumber(404, second.costBasis());
		// 210 + 20 + 196.
		assertNumber(426, total.result());

		// The functions, with the year as text (the value of the selector), as number and empty.
		assertNumber(112, script("p -> finGainRealized($p, '2032')", position));
		assertNumber(112, script("p -> finGainRealized($p, 2032)", position));
		assertNumber(210, script("p -> finGainRealized($p, null)", position));
		assertNumber(210, script("p -> finGainRealized($p, '')", position));
		assertNumber(12, script("p -> finGainIncome($p, '2032')", position));
		assertNumber(4, script("p -> finGainCosts($p, '2032')", position));
		assertNumber(33, script("p -> finGainTaxes($p, '2032')", position));
		assertNumber(124, script("p -> finGainResult($p, '2032')", position));
		assertNumber(91, script("p -> finGainResultAfterTaxes($p, '2032')", position));
		assertNumber(426, script("p -> finGainResult($p, null)", position));
		assertNumber(404, script("p -> finGainCostBasis($p)", position));
		assertNumber(600, script("p -> finGainMarketValue($p)", position));
		assertNumber(196, script("p -> finGainUnrealized($p)", position));
		assertEquals(Fin.date(day(2033, 12, 31)), script("p -> finGainPriceDate($p)", position));
		assertEquals(1, ((List<?>) script("p -> finGainSales($p, '2033')", position)).size());
		assertEquals(2, ((List<?>) script("p -> finGainSales($p, null)", position)).size());
		Map<?, ?> lot = (Map<?, ?>) ((List<?>) script("p -> finGainLots($p)", position)).get(0);
		assertNumber(10, lot.get("quantity"));
		assertNumber(4, lot.get("remaining"));
		assertNumber(1010, lot.get("cost"));
		assertNumber(404, lot.get("remainingCost"));
		assertNumber(101, lot.get("unitCost"));
		assertEquals(Fin.date(day(2031, 1, 10)), lot.get("day"));
		assertNumber(124, script("d -> finGainSummary($d, '2032')['result']", _depot));
		assertNumber(196, script("d -> finGainSummary($d, null)['unrealized']", _depot));
	}

	/** The same security in two depots: two positions that know nothing of each other. */
	public void testDepotTotalsAndIndependentDepots() {
		TLObject first = example();
		TLObject second = position(_other, _share);
		buy(second, day(2031, 1, 5), 20, 90);
		sell(second, day(2031, 6, 5), 5, 100);
		TLObject bond = position(_depot, _bond);
		book("Buy", day(2031, 1, 10), p(bond, 1000, 990), p(_fees, 5));
		snapshot(_depot, day(2031, 12, 31), _share, 7, 125);

		// The early buy in the other depot does not serve the sale in this one.
		assertNumber(240, all(first).realized());
		assertNumber(800, all(first).costBasis());
		assertNumber(50, all(second).realized());
		assertNumber(1350, all(second).costBasis());

		Summary depot = all(_depot);
		assertNumber(800 + 995, depot.costBasis());
		assertNumber(240, depot.realized());
		// Only the share has a price.
		assertNumber(75, depot.unrealized());
		assertNumber(875, depot.marketValue());
		assertNumber(5, depot.costs());
		assertNumber(315, depot.result());
		assertNumber(315, script("d -> finGainResult($d, null)", _depot));
		assertNumber(50, all(_other).result());

		// The instrument over all depots.
		Summary instrument = all(_share);
		assertNumber(290, instrument.realized());
		assertNumber(2150, instrument.costBasis());
		assertNumber(75, instrument.unrealized());
		assertNumber(290, script("i -> finGainRealized($i, null)", _share));
		assertEquals(List.of("2031"), script("i -> finGainYears($i)", _share));
		assertNull(script("i -> finGainUnrealized($i)", _bond));
	}

	/** Income on a rights line counts for the share it belongs to. */
	public void testInstrumentBelongsToAnother() {
		TLObject position = position(_depot, _share);
		buy(position, LocalDate.of(2031, 1, 10), 10, 100);
		TLObject rights = instrument("Test AG Dividendenrecht", "DE000TEST003");
		book(null, LocalDate.of(2031, 6, 1), named(_dividends, -25, rights));
		assertEquals(0, Gains.summary(position, null).income(), 0.001);
		assertEquals(25, Gains.summary(rights, null).income(), 0.001);

		set(rights, "belongsTo", _share);
		assertEquals(25, Gains.summary(position, null).income(), 0.001);
		assertEquals(25, Gains.summary(_share, null).income(), 0.001);
		assertEquals("Counted once.", 0, Gains.summary(rights, null).income(), 0.001);

		// A circle is no endless loop.
		set(_share, "belongsTo", rights);
		Gains.summary(position, null);
		set(_share, "belongsTo", null);
	}

	/** Shares exchanged and back again: the cost goes both ways. */
	public void testExchangeThereAndBack() {
		TLObject share = position(_depot, _share);
		TLObject bond = position(_depot, _bond);
		buy(share, LocalDate.of(2031, 1, 10), 10, 100);
		buy(share, LocalDate.of(2031, 2, 10), 10, 200);
		book("Transfer", LocalDate.of(2031, 3, 1), p(share, -15, 0), p(bond, 30, 0));
		// 10 x 100 + 5 x 200.
		assertEquals(2000, Gains.summary(bond, null).costBasis(), 0.001);
		assertEquals(1000, Gains.summary(share, null).costBasis(), 0.001);
		assertEquals(2, Gains.of(bond).lots().lots().size());

		book("Transfer", LocalDate.of(2031, 4, 1), p(bond, -20, 0), p(share, 10, 0));
		// The first bond lot: 20 of 30 came from the 10 shares at 100.
		assertEquals(1000, Gains.summary(bond, null).costBasis(), 0.001);
		assertEquals(2000, Gains.summary(share, null).costBasis(), 0.001);
		// They are the oldest again.
		sell(share, LocalDate.of(2031, 5, 1), 10, 150);
		assertEquals(500, Gains.summary(share, null).realized(), 0.001);
		assertEquals(1000, Gains.lotsAt(share, LocalDate.of(2031, 3, 15)).costBasis(), 0.001);
	}

	/** The balance in the tree of the accounts contains the accounts below. */
	public void testTotalValue() {
		buy(position(_depot, _share), LocalDate.of(2031, 1, 10), 10, 100);
		buy(position(_depot, _bond), LocalDate.of(2031, 1, 11), 1, 50);
		assertEquals(1050, Positions.totalValue(_depot), 0.001);
		assertEquals(-1050, Positions.totalValue(_cash), 0.001);
	}

	public static Test suite() {
		return suite(TestGains.class);
	}
}
