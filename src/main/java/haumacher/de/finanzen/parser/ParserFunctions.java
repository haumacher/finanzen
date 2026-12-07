/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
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
	 * The entry {@link #keyRows(List, List, String)} adds to a row.
	 */
	public static final String ROW_KEY = "rowKey";

	/** The entry {@link #numberRows(List, Boolean)} adds to a row. */
	public static final String ROW_NUMBER = "rowNumber";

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
	 * All pages of a document, to read a table that continues on the following pages.
	 *
	 * @param doc
	 *        The document.
	 */
	@SideEffectFree
	public static List<PageText> pages(@Mandatory DocumentText doc) {
		return doc.pages();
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

	/**
	 * The first text run of a page whose text starts with the given prefix, <code>null</code> if
	 * there is none.
	 *
	 * @param page
	 *        The page.
	 * @param prefix
	 *        The start of the text of the run.
	 * @param after
	 *        If given, only runs below this anchor are considered.
	 */
	@SideEffectFree
	public static TextRun findAnchorPrefix(@Mandatory PageText page, @Mandatory String prefix, TextRun after) {
		return find(page, after, text -> text.startsWith(prefix));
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
	 * The rows of a table printed in a region. The columns are given by their left edges; a text run
	 * belongs to the column its center lies in.
	 *
	 * @param region
	 *        The region with the rows of the table, without its header row.
	 * @param columns
	 *        Dictionary with the left edge of each column by a name for it, e.g.
	 *        <code>{"date": $dateHeader.finLeft() - 2, "amount": $amountHeader.finLeft() - 40}</code>.
	 *        A column ends where the next one starts, the last one at the right edge of the region.
	 * @param key
	 *        The name of the column whose cells start a row, for a table whose rows span several
	 *        lines: the lines without a cell in this column continue the row above. If not given,
	 *        each line is a row.
	 * @return The rows as dictionaries from the name of the column to the text of the cell (the runs
	 *         of a line joined by a space, the lines of a cell by a newline). An empty cell has no
	 *         entry.
	 */
	@SideEffectFree
	public static List<Map<String, String>> table(@Mandatory PageRegion region, @Mandatory Map<?, ?> columns,
			String key) {
		Map<String, Number> edges = new LinkedHashMap<>();
		for (Map.Entry<?, ?> entry : columns.entrySet()) {
			if (!(entry.getKey() instanceof String) || !(entry.getValue() instanceof Number)) {
				throw new ParseBlockException("Table columns are given as dictionary from a name to a left edge, found "
					+ entry.getKey() + ": " + entry.getValue());
			}
			edges.put((String) entry.getKey(), (Number) entry.getValue());
		}
		return TableRows.rows(region, edges, key);
	}

	/**
	 * Reads a text file of separated values (CSV).
	 *
	 * @param doc
	 *        The document, a text file.
	 * @param charset
	 *        The charset the bank writes the file in, e.g. <code>ISO-8859-15</code> or
	 *        <code>UTF-8</code>. A file that is no text in this charset fails.
	 * @param separator
	 *        The character between the cells of a line, e.g. <code>;</code>.
	 * @param quote
	 *        The character that may enclose a cell; the double quote if not given. A quoted cell may
	 *        contain the separator, line breaks and the quote (written twice).
	 * @return The file as value for {@link #csvFields(CsvText, List)} and
	 *         {@link #csvTable(CsvText, List)}.
	 */
	@SideEffectFree
	public static CsvText csv(@Mandatory DocumentText doc, @Mandatory String charset, @Mandatory String separator,
			String quote) {
		return CsvText.parse(doc.text(charset), character(separator, "separator"),
			quote == null ? '"' : character(quote, "quote"));
	}

	private static char character(String text, String what) {
		if (text.length() != 1) {
			throw new ParseBlockException("One character expected as " + what + ": '" + text + "'");
		}
		return text.charAt(0);
	}

	/**
	 * Reads a text file of separated values (CSV) that is written in one of several ways and has one
	 * of several layouts: the first of the given readings (charset and separator) in which the file
	 * is text and has the header row of one of the given layouts.
	 *
	 * <p>
	 * The header row decides, not a guess from the content: a file read with the wrong separator or
	 * charset has no line with the columns of a layout.
	 * </p>
	 *
	 * @param doc
	 *        The document, a text file.
	 * @param readings
	 *        The ways the file may be written, in the order they are tried: dictionaries with the
	 *        entries <code>charset</code> and <code>separator</code>, see
	 *        {@link #csv(DocumentText, String, String, String)}. A reading in whose charset the file
	 *        is no text is skipped.
	 * @param layouts
	 *        The layouts the file may have: dictionary from the name of a layout to the names of
	 *        columns of the header row of its table. The layouts are tried in the order given; they
	 *        should exclude each other.
	 * @param quote
	 *        The character that may enclose a cell; the double quote if not given.
	 * @return Dictionary with the file as <code>csv</code> (the value for
	 *         {@link #csvFields(CsvText, List)} and {@link #csvTable(CsvText, List)}), the name of
	 *         its <code>layout</code>, and the <code>charset</code> and <code>separator</code> it is
	 *         read with. Fails naming the layouts, if the file has none of them in any reading.
	 */
	@SideEffectFree
	public static Map<String, Object> csvLayout(@Mandatory DocumentText doc, @Mandatory List<?> readings,
			@Mandatory Map<?, ?> layouts, String quote) {
		if (readings.isEmpty() || layouts.isEmpty()) {
			throw new ParseBlockException("No readings or no layouts given to read the file");
		}
		char quoteChar = quote == null ? '"' : character(quote, "quote");
		List<String> tried = new ArrayList<>();
		for (Object reading : readings) {
			if (!(reading instanceof Map<?, ?> map) || !(map.get("charset") instanceof String charset)
				|| !(map.get("separator") instanceof String separator)) {
				throw new ParseBlockException(
					"A reading is a dictionary with the texts 'charset' and 'separator', found " + reading);
			}
			char separatorChar = character(separator, "separator");
			String text = doc.findText(charset);
			String description = charset + " separated by "
				+ (separatorChar == '\t' ? "tab" : "'" + separator + "'");
			if (text == null) {
				tried.add(description + " (no text in this charset)");
				continue;
			}
			tried.add(description);
			CsvText csv = CsvText.parse(text, separatorChar, quoteChar);
			for (Map.Entry<?, ?> layout : layouts.entrySet()) {
				if (csv.hasTable(columnNames(layout.getValue()))) {
					return dict("csv", csv, "layout", String.valueOf(layout.getKey()), "charset", charset,
						"separator", separator);
				}
			}
		}
		StringBuilder message = new StringBuilder("Table header not found: no line has the columns of one of the layouts");
		String delimiter = " ";
		for (Map.Entry<?, ?> layout : layouts.entrySet()) {
			message.append(delimiter).append('\'').append(layout.getKey()).append("' ")
				.append(columnNames(layout.getValue()));
			delimiter = ", ";
		}
		message.append("; read as ").append(String.join(", ", tried));
		throw new ParseBlockException(message.toString());
	}

	private static List<String> columnNames(Object columns) {
		if (!(columns instanceof Collection<?> names)) {
			throw new ParseBlockException("The columns of a layout are a list of names, found " + columns);
		}
		return names.stream().map(String::valueOf).toList();
	}

	/**
	 * Each element of a list with its successor: <code>[a, b, c]</code> gives
	 * <code>[[a, b], [b, c]]</code>. For a check that compares each row of a statement with the row
	 * before it, e.g. a running balance.
	 *
	 * @param list
	 *        The elements in their order.
	 * @return The pairs of neighbours in the order of the list; none for a list of less than two
	 *         elements.
	 */
	@SideEffectFree
	public static List<List<Object>> pairs(List<?> list) {
		List<List<Object>> result = new ArrayList<>();
		if (list != null) {
			for (int n = 1; n < list.size(); n++) {
				result.add(Arrays.asList(list.get(n - 1), list.get(n)));
			}
		}
		return result;
	}

	/**
	 * The key/value lines of a CSV file: the first cell of a line is the key, the other cells are its
	 * values. A line of one cell <code>key: value</code> is split at the colon.
	 *
	 * @param csv
	 *        The file, see {@link #csv(DocumentText, String, String, String)}.
	 * @param before
	 *        Names of columns of the table of the file: if given, only the lines before the header
	 *        row of this table are read.
	 * @return Dictionary from the key to the list of its values, for {@link #field(Map, String)}.
	 */
	@SideEffectFree
	public static Map<String, List<String>> csvFields(@Mandatory CsvText csv, List<String> before) {
		// An argument that is not given arrives as empty list.
		return csv.fields(before == null || before.isEmpty() ? null : before);
	}

	/**
	 * The table of a CSV file: the first line that has all given columns is the header row, each
	 * non-empty line below it is a row. Fails if there is no such header row or a row has another
	 * number of cells.
	 *
	 * @param csv
	 *        The file, see {@link #csv(DocumentText, String, String, String)}.
	 * @param columns
	 *        Names of columns the header row must have; the table may have more.
	 * @return The rows as dictionaries from the name of the column to the text of the cell without
	 *         leading and trailing white space. A repeated column name gets the suffix
	 *         <code>#2</code>, <code>#3</code>, ...
	 */
	@SideEffectFree
	public static List<Map<String, String>> csvTable(@Mandatory CsvText csv, @Mandatory List<String> columns) {
		return csv.table(columns);
	}

	/**
	 * Adds a stable identity to each row of a statement: the entry <code>rowKey</code>, a hash of the
	 * scope, of the values of the defining columns (without the padding by white space) and of the
	 * number of equal rows before it. The key of a row is the same in every export that contains
	 * it, see {@link RowKeys}.
	 *
	 * @param rows
	 *        The rows, e.g. of {@link #csvTable(CsvText, List)}.
	 * @param columns
	 *        The names of the columns that define a row.
	 * @param scope
	 *        What the rows belong to, e.g. the IBAN of the account, so that equal rows of different
	 *        accounts get different keys.
	 * @return The rows, each with the additional entry <code>rowKey</code>.
	 */
	@SideEffectFree
	public static List<Map<String, Object>> keyRows(@Mandatory List<?> rows, @Mandatory List<String> columns,
			String scope) {
		List<Map<?, ?>> maps = new ArrayList<>();
		for (Object row : rows) {
			if (!(row instanceof Map<?, ?> map)) {
				throw new ParseBlockException("Rows are dictionaries, found " + row);
			}
			if (map.containsKey(ROW_KEY)) {
				throw new ParseBlockException("The rows already have an entry '" + ROW_KEY + "'");
			}
			maps.add(map);
		}
		List<String> keys = RowKeys.keys(scope, maps, columns);
		List<Map<String, Object>> result = new ArrayList<>();
		for (int n = 0; n < maps.size(); n++) {
			Map<String, Object> row = new LinkedHashMap<>();
			for (Map.Entry<?, ?> entry : maps.get(n).entrySet()) {
				row.put(String.valueOf(entry.getKey()), entry.getValue());
			}
			row.put(ROW_KEY, keys.get(n));
			result.add(row);
		}
		return result;
	}

	/**
	 * Numbers the rows of a statement from the oldest to the newest: the entry
	 * <code>rowNumber</code> is 1 for the oldest row of the file, whichever way the file is sorted.
	 * The number says where a line stands in its document, so that the lines of one day have an
	 * order; it is comparable within one document only.
	 *
	 * @param rows
	 *        The rows in the order of the file, e.g. of {@link #csvTable(CsvText, List)}.
	 * @param newestFirst
	 *        Whether the file lists the newest row first.
	 * @return The rows, each with the additional entry <code>rowNumber</code>.
	 */
	@SideEffectFree
	public static List<Map<String, Object>> numberRows(@Mandatory List<?> rows, @Mandatory Boolean newestFirst) {
		List<Map<String, Object>> result = new ArrayList<>();
		int index = 0;
		for (Object row : rows) {
			if (!(row instanceof Map<?, ?> map)) {
				throw new ParseBlockException("Rows are dictionaries, found " + row);
			}
			if (map.containsKey(ROW_NUMBER)) {
				throw new ParseBlockException("The rows already have an entry '" + ROW_NUMBER + "'");
			}
			Map<String, Object> numbered = new LinkedHashMap<>();
			for (Map.Entry<?, ?> entry : map.entrySet()) {
				numbered.put(String.valueOf(entry.getKey()), entry.getValue());
			}
			// TL-Script computes with double only.
			numbered.put(ROW_NUMBER, Double.valueOf(newestFirst.booleanValue() ? rows.size() - index : index + 1));
			result.add(numbered);
			index++;
		}
		return result;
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
	 * Parses an amount followed by its unit or currency, such as <code>20 Stück</code> or
	 * <code>297,55 EUR</code>, to a dictionary with the entries <code>amount</code> (number) and
	 * <code>unit</code> (text).
	 *
	 * @param text
	 *        The text.
	 */
	@SideEffectFree
	public static Map<String, Object> amount(String text) {
		Quantity quantity = ValueParsers.amountUnit(text);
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
	 * The number of days from one date to another: positive if the second date is the later one, 0
	 * for the same day. To check that a date lies in a period.
	 *
	 * @param from
	 *        The first date.
	 * @param to
	 *        The second date.
	 */
	@SideEffectFree
	public static long days(@Mandatory LocalDate from, @Mandatory LocalDate to) {
		return ChronoUnit.DAYS.between(from, to);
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
	 * Whether a text is an ISIN with a correct check digit.
	 *
	 * @param text
	 *        The ISIN.
	 */
	@SideEffectFree
	public static boolean isinValid(String text) {
		return ValueParsers.isinValid(text);
	}

	/**
	 * Whether a text is an IBAN (without spaces) with correct check digits.
	 *
	 * @param text
	 *        The IBAN.
	 */
	@SideEffectFree
	public static boolean ibanValid(String text) {
		return ValueParsers.ibanValid(text);
	}

	/**
	 * The IBAN of a German account computed by the standard rule from the bank code and the account
	 * number, for a document that names an account by its number only.
	 *
	 * @param bankCode
	 *        The bank code (Bankleitzahl, 8 digits).
	 * @param accountNumber
	 *        The account number (up to 10 digits).
	 */
	@SideEffectFree
	public static String germanIban(@Mandatory String bankCode, @Mandatory String accountNumber) {
		return ValueParsers.germanIban(bankCode, accountNumber);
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
