/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.ledger;

import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.SideEffectFree;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

import haumacher.de.finanzen.importer.Fin;

/**
 * The gains of positions, depots and instruments as TL-Script functions: every public static method
 * is the function <code>finGain</code> + its capitalized name. The rules are described at
 * {@link Gains} and {@link Lots}.
 *
 * <p>
 * A <b>scope</b> is a position account, a depot (the sum of its positions, also those holding
 * nothing) or an instrument (the sum over all depots). A <b>year</b> is a number or its text;
 * nothing means all time. All amounts are EUR rounded to cents. All functions only read the books.
 * </p>
 */
@ScriptPrefix(GainFunctions.PREFIX)
public class GainFunctions extends TLScriptFunctions {

	/**
	 * The common prefix of the names of the gain functions.
	 */
	public static final String PREFIX = "finGain";

	/**
	 * The cost basis: the cost of the lots that are not sold yet, including the costs of their
	 * acquisition.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 */
	@SideEffectFree
	public static double costBasis(@Mandatory TLObject scope) {
		return Gains.cents(Gains.summary(scope, null).costBasis());
	}

	/**
	 * The market value: the quantity held times the value of one unit in the reference snapshot.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @return The value, nothing if no position of the scope has shares and a price.
	 */
	@SideEffectFree
	public static Double marketValue(@Mandatory TLObject scope) {
		return cents(Gains.summary(scope, null).marketValue());
	}

	/**
	 * The unrealized gain: market value minus cost basis, of the positions that have a market value.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @return The gain, nothing if no position of the scope has shares and a price.
	 */
	@SideEffectFree
	public static Double unrealized(@Mandatory TLObject scope) {
		return cents(Gains.summary(scope, null).unrealized());
	}

	/**
	 * The day of the price the unrealized gain of a position is computed with: the day of its
	 * reference snapshot.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument.
	 * @return The day, nothing if the position has no market value.
	 */
	@SideEffectFree
	public static Date priceDate(@Mandatory TLObject position) {
		return Fin.date(Gains.priceDay(position));
	}

	/**
	 * The realized gain: the proceeds of the sales in the period minus the cost of the lots they
	 * consumed, first in, first out.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static double realized(@Mandatory TLObject scope, Object year) {
		return Gains.cents(Gains.summary(scope, year(year)).realized());
	}

	/**
	 * The income in the period: dividends, distributions and interest, accrued interest included.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static double income(@Mandatory TLObject scope, Object year) {
		return Gains.cents(Gains.summary(scope, year(year)).income());
	}

	/**
	 * The costs in the period: the fees of trades (they are contained in cost basis and realized
	 * gain) and the other costs.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static double costs(@Mandatory TLObject scope, Object year) {
		return Gains.cents(Gains.summary(scope, year(year)).costs());
	}

	/**
	 * The taxes in the period.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static double taxes(@Mandatory TLObject scope, Object year) {
		return Gains.cents(Gains.summary(scope, year(year)).taxes());
	}

	/**
	 * The result before taxes: realized gain plus income minus the costs outside of trades; for all
	 * time plus the unrealized gain.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static double result(@Mandatory TLObject scope, Object year) {
		return Gains.cents(Gains.summary(scope, year(year)).result());
	}

	/**
	 * The result after taxes.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static double resultAfterTaxes(@Mandatory TLObject scope, Object year) {
		return Gains.cents(Gains.summary(scope, year(year)).resultAfterTaxes());
	}

	/**
	 * The realized gain minus the gain the bank states, summed over the sales in the period whose
	 * settlement states one. Not 0: an earlier buy is missing or the cost of an opening balance is
	 * wrong (or the bank computes the taxable gain by other rules).
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 * @return The difference, nothing if no settlement states a gain.
	 */
	@SideEffectFree
	public static Double statedDifference(@Mandatory TLObject scope, Object year) {
		return cents(Gains.summary(scope, year(year)).statedDifference());
	}

	/**
	 * The quantity that was sold or transferred out without being held: the books lack a buy, an
	 * opening balance or a transfer in. That part is computed with a cost of zero.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @return The quantity, nothing if everything was covered.
	 */
	@SideEffectFree
	public static Double uncovered(@Mandatory TLObject scope) {
		double uncovered = Gains.summary(scope, null).uncovered();
		return uncovered < Positions.QUANTITY_TOLERANCE ? null : Double.valueOf(quantity(uncovered));
	}

	/**
	 * All numbers of a scope at once, for the totals of a page: a dictionary with the entries
	 * <code>costBasis</code>, <code>marketValue</code>, <code>unrealized</code>, <code>realized</code>,
	 * <code>income</code>, <code>costs</code>, <code>taxes</code>, <code>result</code>,
	 * <code>resultAfterTaxes</code>, <code>statedDifference</code> and <code>uncovered</code>; an
	 * entry without value is nothing.
	 *
	 * @param scope
	 *        A position, a depot or an instrument.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static Map<String, Object> summary(@Mandatory TLObject scope, Object year) {
		Gains.Summary summary = Gains.summary(scope, year(year));
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("costBasis", Double.valueOf(Gains.cents(summary.costBasis())));
		result.put("marketValue", cents(summary.marketValue()));
		result.put("unrealized", cents(summary.unrealized()));
		result.put("realized", Double.valueOf(Gains.cents(summary.realized())));
		result.put("income", Double.valueOf(Gains.cents(summary.income())));
		result.put("costs", Double.valueOf(Gains.cents(summary.costs())));
		result.put("taxes", Double.valueOf(Gains.cents(summary.taxes())));
		result.put("result", Double.valueOf(Gains.cents(summary.result())));
		result.put("resultAfterTaxes", Double.valueOf(Gains.cents(summary.resultAfterTaxes())));
		result.put("statedDifference", cents(summary.statedDifference()));
		result.put("uncovered",
			summary.uncovered() < Positions.QUANTITY_TOLERANCE ? null : Double.valueOf(quantity(summary.uncovered())));
		return result;
	}

	/**
	 * The years in which something happened in a scope, the newest first, as texts: the options of
	 * a year selector.
	 *
	 * @param scope
	 *        A position, a depot or an instrument; nothing gives no years.
	 */
	@SideEffectFree
	public static List<String> years(TLObject scope) {
		List<String> result = new ArrayList<>();
		for (Integer year : Gains.years(scope)) {
			result.add(year.toString());
		}
		return result;
	}

	/**
	 * The lots of a position in the order they were opened, also those that are sold: one dictionary
	 * per lot with the entries <code>posting</code> (the <code>finanzen:Posting</code> that opened
	 * it), <code>day</code>, <code>quantity</code> (acquired, in the units of today),
	 * <code>remaining</code>, <code>cost</code> (of the acquired quantity), <code>remainingCost</code>
	 * and <code>unitCost</code>.
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument; nothing gives no lots.
	 */
	@SideEffectFree
	public static List<Map<String, Object>> lots(TLObject position) {
		List<Map<String, Object>> result = new ArrayList<>();
		if (!Gains.isPosition(position)) {
			return result;
		}
		for (Lots.Lot lot : Gains.of(position).lots().lots()) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("posting", lot.key());
			row.put("day", Fin.date(lot.day()));
			row.put("quantity", Double.valueOf(quantity(lot.quantity())));
			row.put("remaining", Double.valueOf(quantity(lot.remaining())));
			row.put("cost", Double.valueOf(Gains.cents(lot.cost())));
			row.put("remainingCost", Double.valueOf(Gains.cents(lot.remainingCost())));
			row.put("unitCost", Double.valueOf(Math.round(lot.unitCost() * 10000) / 10000.0));
			result.add(row);
		}
		return result;
	}

	/**
	 * The disposals of a position in the period, in their order: one dictionary per sale or transfer
	 * out with the entries <code>posting</code>, <code>day</code>, <code>quantity</code>,
	 * <code>proceeds</code> (after the costs of the sale), <code>cost</code> (of the lots consumed),
	 * <code>gain</code>, <code>transfer</code> (whether it is a transfer out: no gain),
	 * <code>uncovered</code> (the quantity no lot was there for, or nothing), <code>statedGain</code>
	 * (what the bank states, or nothing) and <code>statedDifference</code> (gain minus stated gain,
	 * or nothing).
	 *
	 * @param position
	 *        A <code>finanzen:Account</code> bound to an instrument; nothing gives no sales.
	 * @param year
	 *        The year, nothing for all time.
	 */
	@SideEffectFree
	public static List<Map<String, Object>> sales(TLObject position, Object year) {
		List<Map<String, Object>> result = new ArrayList<>();
		if (!Gains.isPosition(position)) {
			return result;
		}
		Integer period = year(year);
		Gains.Position gains = Gains.of(position);
		for (Lots.Disposal disposal : gains.lots().disposals()) {
			if (period != null && (disposal.day() == null || disposal.day().getYear() != period.intValue())) {
				continue;
			}
			Double stated = gains.statedGain(disposal.key());
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("posting", disposal.key());
			row.put("day", Fin.date(disposal.day()));
			row.put("quantity", Double.valueOf(quantity(disposal.quantity())));
			row.put("proceeds", Double.valueOf(Gains.cents(disposal.proceeds())));
			row.put("cost", Double.valueOf(Gains.cents(disposal.cost())));
			row.put("gain", Double.valueOf(Gains.cents(disposal.gain())));
			row.put("transfer", Boolean.valueOf(disposal.transfer()));
			row.put("uncovered", disposal.uncovered() < Positions.QUANTITY_TOLERANCE ? null
				: Double.valueOf(quantity(disposal.uncovered())));
			row.put("statedGain", cents(stated));
			row.put("statedDifference",
				stated == null ? null : Double.valueOf(Gains.cents(disposal.gain() - stated.doubleValue())));
			result.add(row);
		}
		return result;
	}

	private static Double cents(Double amount) {
		return amount == null ? null : Double.valueOf(Gains.cents(amount.doubleValue()));
	}

	private static double quantity(double quantity) {
		double factor = Math.pow(10, Positions.QUANTITY_DECIMALS);
		double rounded = Math.round(quantity * factor) / factor;
		return rounded == 0 ? 0 : rounded;
	}

	/** The year a script names: a number, its text, or nothing (also for an empty or other text). */
	static Integer year(Object year) {
		if (year instanceof Number number) {
			return Integer.valueOf(number.intValue());
		}
		if (year instanceof String text && text.trim().matches("\\d{4}")) {
			return Integer.valueOf(text.trim());
		}
		return null;
	}
}
