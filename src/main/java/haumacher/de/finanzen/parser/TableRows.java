/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.parser;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import haumacher.de.finanzen.parser.PageText.TextRun;

/**
 * Block reading the rows of a table printed in a region of a page.
 *
 * <p>
 * The columns are given by their left edges, typically computed from the anchors of the header
 * row: a column reaches from its left edge to the left edge of the next column, the last one to the
 * right edge of the region. A text run belongs to the column its center lies in; runs left of the
 * first column are not part of the table.
 * </p>
 *
 * <p>
 * The rows are the lines of the region. In a table whose rows span several lines, a row starts with
 * each line that has a cell in the key column; the lines below it without such a cell continue the
 * row.
 * </p>
 */
public final class TableRows {

	private record Column(String name, double left) {
		// Pure data.
	}

	private TableRows() {
		// Static functions only.
	}

	/**
	 * Reads the rows of a table.
	 *
	 * @param region
	 *        The region with the rows, without the header row.
	 * @param columnEdges
	 *        The left edge of each column by its name.
	 * @param keyColumn
	 *        The name of the column whose cells start a row, <code>null</code> if each line is a
	 *        row.
	 * @return The rows from top to bottom, each with the texts of its non-empty cells by the name
	 *         of the column, in the order of the columns. The runs of a line are joined by a space,
	 *         the lines of a cell by a newline. A row without text in a column has no entry for it.
	 * @throws ParseBlockException
	 *         If no column is given, the key column is none of the columns, or a line above the
	 *         first row of a table with key column has text.
	 */
	public static List<Map<String, String>> rows(PageRegion region, Map<String, ? extends Number> columnEdges,
			String keyColumn) {
		return rows(region, columnEdges, keyColumn, " ");
	}

	/**
	 * Reads the rows of a table, joining the runs of a line of a cell by the given separator.
	 *
	 * <p>
	 * With a separator that does not occur in the document (a tab), the runs of a line stay apart in
	 * the text of the cell: for a cell whose line consists of parts printed as separate runs, such as
	 * a label in another font followed by a value.
	 * </p>
	 *
	 * @param region
	 *        The region with the rows, without the header row.
	 * @param columnEdges
	 *        The left edge of each column by its name.
	 * @param keyColumn
	 *        The name of the column whose cells start a row, <code>null</code> if each line is a
	 *        row.
	 * @param runSeparator
	 *        The text between the runs of a line of a cell.
	 * @return The rows as {@link #rows(PageRegion, Map, String)} returns them, the lines of a cell
	 *         joined by a newline.
	 * @throws ParseBlockException
	 *         See {@link #rows(PageRegion, Map, String)}; or if the separator is empty or contains a
	 *         line break.
	 */
	public static List<Map<String, String>> rows(PageRegion region, Map<String, ? extends Number> columnEdges,
			String keyColumn, String runSeparator) {
		if (runSeparator == null || runSeparator.isEmpty() || runSeparator.indexOf('\n') >= 0
			|| runSeparator.indexOf('\r') >= 0) {
			throw new ParseBlockException("The separator of the runs of a line is a text without line break");
		}
		if (columnEdges.isEmpty()) {
			throw new ParseBlockException("No columns given for the table");
		}
		if (keyColumn != null && !columnEdges.containsKey(keyColumn)) {
			throw new ParseBlockException(
				"The key column '" + keyColumn + "' is none of the table columns " + columnEdges.keySet());
		}
		List<Column> columns = new ArrayList<>();
		for (Map.Entry<String, ? extends Number> entry : columnEdges.entrySet()) {
			if (entry.getValue() == null) {
				throw new ParseBlockException("No left edge for the table column '" + entry.getKey() + "'");
			}
			columns.add(new Column(entry.getKey(), entry.getValue().doubleValue()));
		}
		columns.sort(Comparator.comparingDouble(Column::left));

		List<Map<String, String>> rows = new ArrayList<>();
		Map<String, String> current = null;
		for (List<TextRun> line : region.page().linesInRegion(region.area())) {
			Map<String, String> cells = cells(columns, line, runSeparator);
			if (cells.isEmpty()) {
				continue;
			}
			if (keyColumn == null || cells.containsKey(keyColumn)) {
				current = cells;
				rows.add(current);
			} else if (current == null) {
				throw new ParseBlockException("Table line above the first row with a cell in the column '"
					+ keyColumn + "': '" + String.join(" ", cells.values()) + "'");
			} else {
				for (Map.Entry<String, String> cell : cells.entrySet()) {
					current.merge(cell.getKey(), cell.getValue(), (before, more) -> before + "\n" + more);
				}
			}
		}

		// The cells in the order of the columns, whatever line filled them first.
		List<Map<String, String>> ordered = new ArrayList<>();
		for (Map<String, String> row : rows) {
			Map<String, String> sorted = new LinkedHashMap<>();
			for (Column column : columns) {
				String text = row.get(column.name());
				if (text != null) {
					sorted.put(column.name(), text);
				}
			}
			ordered.add(sorted);
		}
		return ordered;
	}

	private static Map<String, String> cells(List<Column> columns, List<TextRun> line, String runSeparator) {
		Map<String, String> cells = new LinkedHashMap<>();
		for (TextRun run : line) {
			String text = run.text().strip();
			if (text.isEmpty()) {
				continue;
			}
			double center = run.x() + run.w() / 2;
			Column column = null;
			for (Column candidate : columns) {
				if (candidate.left() <= center) {
					column = candidate;
				}
			}
			if (column != null) {
				cells.merge(column.name(), text, (before, more) -> before + runSeparator + more);
			}
		}
		return cells;
	}
}
