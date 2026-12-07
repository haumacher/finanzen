/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.SideEffectFree;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

import haumacher.de.finanzen.parser.PageText.TextRun;
import haumacher.de.finanzen.parser.ValueParsers.IsinWkn;
import haumacher.de.finanzen.parser.ValueParsers.Money;
import haumacher.de.finanzen.parser.ValueParsers.Quantity;

/**
 * The parser blocks as TL-Script functions.
 *
 * <p>
 * Every public static method is the TL-Script function <code>fin</code> + its capitalized name
 * (<code>finAnchor</code>, <code>finRegion</code>, ...). A parser script (see
 * <code>WEB-INF/parsers/README.md</code>) composes these functions; it receives the
 * {@link DocumentText} of the document as its argument.
 * </p>
 *
 * <p>
 * All functions only read their arguments: none creates or changes an object, and each is declared
 * {@link SideEffectFree}. {@link DocumentParser} accepts a script only if it calls nothing but these
 * functions and an allowed set of pure built-in functions.
 * </p>
 *
 * <p>
 * A function that does not find what it is asked for (an anchor, a field, a number in a text) fails
 * with a {@link ParseBlockException}: the document does not fit the script. Only the functions with
 * <code>Find</code> in their name return <code>null</code> instead, for the optional parts of a
 * layout.
 * </p>
 */
@ScriptPrefix(ParserFunctions.PREFIX)
public class ParserFunctions extends TLScriptFunctions {

	/**
	 * The common prefix of the names of all parser functions.
	 */
	public static final String PREFIX = "fin";

	/**
	 * The number of pages of a document.
	 *
	 * @param doc
	 *        The document.
	 */
	@SideEffectFree
	public static int pageCount(@Mandatory DocumentText doc) {
		return doc.pages().size();
	}

	/**
	 * A page of a document.
	 *
	 * @param doc
	 *        The document.
	 * @param index
	 *        The zero-based index of the page.
	 */
	@SideEffectFree
	public static PageText page(@Mandatory DocumentText doc, int index) {
		return doc.page(index);
	}

	/**
	 * The width of a page in points.
	 *
	 * @param page
	 *        The page.
	 */
	@SideEffectFree
	public static double pageWidth(@Mandatory PageText page) {
		return page.width();
	}

	/**
	 * The height of a page in points.
	 *
	 * @param page
	 *        The page.
	 */
	@SideEffectFree
	public static double pageHeight(@Mandatory PageText page) {
		return page.height();
	}

	/**
	 * The first text run of a page with exactly the given text. Fails if there is none.
	 *
	 * @param page
	 *        The page.
	 * @param text
	 *        The text of the run.
	 * @param after
	 *        If given, only runs below this anchor are considered.
	 */
	@SideEffectFree
	public static TextRun anchor(@Mandatory PageText page, @Mandatory String text, TextRun after) {
		TextRun result = findAnchor(page, text, after);
		if (result == null) {
			throw new ParseBlockException("Anchor not found: '" + text + "'" + below(after));
		}
		return result;
	}

	/**
	 * The first text run of a page with exactly the given text, <code>null</code> if there is none.
	 *
	 * @param page
	 *        The page.
	 * @param text
	 *        The text of the run.
	 * @param after
	 *        If given, only runs below this anchor are considered.
	 */
	@SideEffectFree
	public static TextRun findAnchor(@Mandatory PageText page, @Mandatory String text, TextRun after) {
		return find(page, after, text::equals);
	}

	/**
	 * The first text run of a page whose text starts with the given prefix. Fails if there is none.
	 *
	 * @param page
	 *        The page.
	 * @param prefix
	 *        The start of the text of the run.
	 * @param after
	 *        If given, only runs below this anchor are considered.
	 */
	@SideEffectFree
	public static TextRun anchorPrefix(@Mandatory PageText page, @Mandatory String prefix, TextRun after) {
		TextRun result = find(page, after, text -> text.startsWith(prefix));
		if (result == null) {
			throw new ParseBlockException("Anchor not found: text starting with '" + prefix + "'" + below(after));
		}
		return result;
	}

	private static TextRun find(PageText page, TextRun after, java.util.function.Predicate<String> pred) {
		return (after == null ? page.findFirst(pred) : page.findFirstAfter(after.y(), pred)).orElse(null);
	}

	private static String below(TextRun after) {
		return after == null ? "" : " below '" + after.text() + "'";
	}

	/**
	 * The left edge of a text run.
	 *
	 * @param run
	 *        The run, e.g. an anchor.
	 */
	@SideEffectFree
	public static double left(@Mandatory TextRun run) {
		return run.x();
	}

	/**
	 * The right edge of a text run.
	 *
	 * @param run
	 *        The run, e.g. an anchor.
	 */
	@SideEffectFree
	public static double right(@Mandatory TextRun run) {
		return run.right();
	}

	/**
	 * The upper edge of a text run (the vertical position PDFBox reports for it).
	 *
	 * @param run
	 *        The run, e.g. an anchor.
	 */
	@SideEffectFree
	public static double top(@Mandatory TextRun run) {
		return run.y();
	}

	/**
	 * The lower edge of a text run.
	 *
	 * @param run
	 *        The run, e.g. an anchor.
	 */
	@SideEffectFree
	public static double bottom(@Mandatory TextRun run) {
		return run.bottom();
	}

	/**
	 * A rectangular region of a page. An edge that is not given is the edge of the page.
	 *
	 * @param page
	 *        The page.
	 * @param left
	 *        The left edge.
	 * @param top
	 *        The upper edge.
	 * @param right
	 *        The right edge.
	 * @param bottom
	 *        The lower edge.
	 */
	@SideEffectFree
	public static PageRegion region(@Mandatory PageText page, Double left, Double top, Double right,
			Double bottom) {
		return PageRegion.of(page, left, top, right, bottom);
	}

	/**
	 * The column of a region between two horizontal positions: the region narrowed to the given
	 * edges.
	 *
	 * @param region
	 *        The region.
	 * @param left
	 *        The left edge of the column; the one of the region if not given.
	 * @param right
	 *        The right edge of the column; the one of the region if not given.
	 */
	@SideEffectFree
	public static PageRegion column(@Mandatory PageRegion region, Double left, Double right) {
		return region.column(left, right);
	}

	/**
	 * The text of a region: the runs on one line joined by a space, the lines separated by a
	 * newline.
	 *
	 * @param region
	 *        The region.
	 */
	@SideEffectFree
	public static String text(@Mandatory PageRegion region) {
		return region.text();
	}

	/**
	 * The non-empty lines of a text, without leading and trailing white space.
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static List<String> lines(String text) {
		return FieldExtractor.lines(text);
	}

	/**
	 * Reads the label/value pairs of a text into a dictionary. Each line starting with one of the
	 * labels is a field, the rest of the line is its value; the longest matching label wins.
	 *
	 * @param text
	 *        The text, e.g. of a region.
	 * @param labels
	 *        All labels that may occur.
	 * @param multiline
	 *        The labels of the fields whose value may continue on the following lines (the lines
	 *        of such a value are separated by a newline). Other lines without label are ignored.
	 */
	@SideEffectFree
	public static Map<String, String> fields(@Mandatory String text, @Mandatory List<String> labels,
			List<String> multiline) {
		return FieldExtractor.fields(text, labels, multiline == null ? List.of() : multiline);
	}

	/**
	 * The value of a field that must be present. Fails if the dictionary has no such field. For an
	 * optional field, access the dictionary directly: <code>$fields["label"]</code>.
	 *
	 * @param fields
	 *        The dictionary {@link #fields(String, List, List)} returned.
	 * @param label
	 *        The label of the field.
	 */
	@SideEffectFree
	public static Object field(@Mandatory Map<?, ?> fields, @Mandatory String label) {
		Object result = fields.get(label);
		if (result == null) {
			throw new ParseBlockException("Field not found: '" + label + "'");
		}
		return result;
	}

	/**
	 * Parses a German decimal number such as <code>1.267,10</code> or <code>- 7,87</code>.
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static double decimal(String text) {
		return ValueParsers.decimal(text).doubleValue();
	}

	/**
	 * Parses an amount of money such as <code>EUR 1.267,10</code> or <code>EUR - 7,87</code> to a
	 * dictionary with the entries <code>amount</code> (number) and <code>currency</code> (text).
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static Map<String, Object> money(String text) {
		Money money = ValueParsers.money(text);
		return dict("amount", number(money.amount()), "currency", money.currency());
	}

	/**
	 * Parses a quantity such as <code>Stück 1,80072</code> to a dictionary with the entries
	 * <code>amount</code> (number) and <code>unit</code> (text).
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static Map<String, Object> quantity(String text) {
		Quantity quantity = ValueParsers.quantity(text);
		return dict("amount", number(quantity.amount()), "unit", quantity.unit());
	}

	/**
	 * Parses the first German date (<code>dd.MM.yyyy</code>) in a text.
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static LocalDate date(String text) {
		return ValueParsers.date(text);
	}

	/**
	 * Parses the first German date in a text together with the time of day following it, e.g.
	 * <code>15.04.2026 um 09:04:11 Uhr</code>. The result is <code>null</code>, if no time follows
	 * the date.
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static LocalDateTime findDateTime(String text) {
		return ValueParsers.findDateTime(text);
	}

	/**
	 * Splits a text of the form <code>ISIN (WKN)</code> to a dictionary with the entries
	 * <code>isin</code> and <code>wkn</code>.
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static Map<String, Object> isinWkn(String text) {
		IsinWkn value = ValueParsers.isinWkn(text);
		return dict("isin", value.isin(), "wkn", value.wkn());
	}

	/**
	 * Normalizes an IBAN: removes the spaces between its printed groups.
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static String iban(String text) {
		return ValueParsers.iban(text);
	}

	/**
	 * A named check for the list of checks of a parser result.
	 *
	 * @param name
	 *        The name of the check.
	 * @param passed
	 *        Whether the document passed the check.
	 * @param message
	 *        The checked values.
	 */
	@SideEffectFree
	public static Map<String, Object> check(@Mandatory String name, boolean passed, String message) {
		return dict("name", name, "passed", Boolean.valueOf(passed), "message", message == null ? "" : message);
	}

	/**
	 * A named check that two numbers are equal up to a tolerance. Its message names both values.
	 *
	 * @param name
	 *        The name of the check.
	 * @param leftLabel
	 *        What the first value is.
	 * @param left
	 *        The first value.
	 * @param rightLabel
	 *        What the second value is.
	 * @param right
	 *        The second value.
	 * @param tolerance
	 *        The largest difference of the values with which the check passes.
	 */
	@SideEffectFree
	public static Map<String, Object> checkNear(@Mandatory String name, @Mandatory String leftLabel,
			@Mandatory Double left, @Mandatory String rightLabel, @Mandatory Double right, double tolerance) {
		BigDecimal leftValue = decimalOf(left, leftLabel);
		BigDecimal rightValue = decimalOf(right, rightLabel);
		BigDecimal limit = BigDecimal.valueOf(tolerance);
		boolean passed = leftValue.subtract(rightValue).abs().compareTo(limit) <= 0;
		String message = leftLabel + " = " + leftValue.toPlainString() + (passed ? " matches " : " differs from ")
			+ rightLabel + " = " + rightValue.toPlainString() + " (tolerance " + limit.toPlainString() + ")";
		return check(name, passed, message);
	}

	private static BigDecimal decimalOf(Double value, String label) {
		if (value == null || value.isNaN() || value.isInfinite()) {
			throw new ParseBlockException("No number to check: " + label + " = " + value);
		}
		return BigDecimal.valueOf(value.doubleValue());
	}

	private static Double number(BigDecimal value) {
		return Double.valueOf(value.doubleValue());
	}

	private static Map<String, Object> dict(Object... keysAndValues) {
		Map<String, Object> result = new LinkedHashMap<>();
		for (int n = 0; n < keysAndValues.length; n += 2) {
			result.put((String) keysAndValues[n], keysAndValues[n + 1]);
		}
		return result;
	}
}
