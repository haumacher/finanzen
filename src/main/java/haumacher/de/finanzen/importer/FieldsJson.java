/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.math.BigDecimal;
import java.time.temporal.Temporal;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;

/**
 * Writes the fields a parser script extracted as the JSON text stored in
 * <code>finanzen:Document#extractedJson</code>.
 *
 * <p>
 * The format: one JSON object with the fields in the order the script gave them, indented by tabs.
 * A text is a JSON string, a number a JSON number with the digits of the document (no exponent), a
 * boolean and nothing are <code>true</code>/<code>false</code>/<code>null</code>, a date is the
 * string <code>yyyy-MM-dd</code>, a date-time the string <code>yyyy-MM-ddTHH:mm:ss</code> (local
 * time as printed in the document), lists and dictionaries are JSON arrays and objects.
 * </p>
 */
public final class FieldsJson {

	private FieldsJson() {
		// No instances.
	}

	/**
	 * The JSON text of the given fields.
	 */
	public static String toJson(Map<String, Object> fields) {
		StringBuilder out = new StringBuilder();
		write(out, fields, 0);
		return out.toString();
	}

	private static void write(StringBuilder out, Object value, int depth) {
		if (value == null) {
			out.append("null");
		} else if (value instanceof BigDecimal number) {
			out.append(number.toPlainString());
		} else if (value instanceof Number || value instanceof Boolean) {
			out.append(value);
		} else if (value instanceof Temporal) {
			string(out, value.toString());
		} else if (value instanceof Map<?, ?> map) {
			if (map.isEmpty()) {
				out.append("{}");
				return;
			}
			out.append('{');
			for (Iterator<? extends Map.Entry<?, ?>> it = map.entrySet().iterator(); it.hasNext();) {
				Map.Entry<?, ?> entry = it.next();
				newLine(out, depth + 1);
				string(out, String.valueOf(entry.getKey()));
				out.append(": ");
				write(out, entry.getValue(), depth + 1);
				if (it.hasNext()) {
					out.append(',');
				}
			}
			newLine(out, depth);
			out.append('}');
		} else if (value instanceof Collection<?> list) {
			if (list.isEmpty()) {
				out.append("[]");
				return;
			}
			out.append('[');
			for (Iterator<?> it = list.iterator(); it.hasNext();) {
				newLine(out, depth + 1);
				write(out, it.next(), depth + 1);
				if (it.hasNext()) {
					out.append(',');
				}
			}
			newLine(out, depth);
			out.append(']');
		} else {
			string(out, value.toString());
		}
	}

	private static void newLine(StringBuilder out, int depth) {
		out.append('\n');
		for (int n = 0; n < depth; n++) {
			out.append('\t');
		}
	}

	private static void string(StringBuilder out, String text) {
		out.append('"');
		for (int n = 0; n < text.length(); n++) {
			char ch = text.charAt(n);
			switch (ch) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\n' -> out.append("\\n");
				case '\r' -> out.append("\\r");
				case '\t' -> out.append("\\t");
				default -> {
					if (ch < 0x20) {
						out.append(String.format("\\u%04x", Integer.valueOf(ch)));
					} else {
						out.append(ch);
					}
				}
			}
		}
		out.append('"');
	}
}
