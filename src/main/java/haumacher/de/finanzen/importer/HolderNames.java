/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.importer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finding the persons a document names as holders of an account. Pure: names in, indexes out.
 *
 * <p>
 * A document states its holders as texts: one name per line or several in one text, joined by
 * "und", "and", "oder", "or", "&amp;", "+", "/" or ";", each as "First Last" or "Last, First", with
 * titles and further first names. The rules:
 * </p>
 * <ul>
 * <li>A text is cut into <b>names</b> at line breaks and the joining words. A name with one comma
 * whose one side is a single word is "Last, First"; other commas separate names.</li>
 * <li>A name is compared by its <b>words</b> in the normal form of {@link BookingTexts} (case,
 * umlauts and punctuation do not count, so a double name with hyphen is one word); titles are left
 * out.</li>
 * <li>A name of a single word (the first name of "Max und Erika Mustermann") is completed by the
 * words of the name next to it.</li>
 * <li>A <b>person matches</b> a name, if the name has every word of the person's last name and the
 * first word of the person's first name. Further words of the name (a second first name) do not
 * matter; a person without first or last name matches nothing.</li>
 * </ul>
 */
public final class HolderNames {

	private static final Pattern JOIN =
		Pattern.compile("\\s*(?:[\\n\\r;/&+]|\\b(?:und|and|oder|or)\\b)\\s*", Pattern.CASE_INSENSITIVE);

	private static final Set<String> TITLES =
		Set.of("DR", "PROF", "HERR", "FRAU", "HERRN", "MR", "MRS", "MS", "DIPL", "ING", "MED", "EHELEUTE", "FAMILIE");

	/**
	 * The fields of a parse result that name the holders of the account of the document: the
	 * holders of a depot, the customer of an account export.
	 */
	public static final List<String> FIELDS = List.of("depotHolders", "accountHolders", "holders", "customer");

	private HolderNames() {
		// Static functions only.
	}

	/**
	 * What the fields of a parse result state as holders: the values of the fields {@link #FIELDS},
	 * each a text or a list of texts.
	 */
	public static List<String> texts(Map<String, Object> fields) {
		List<String> texts = new ArrayList<>();
		for (String name : FIELDS) {
			Object value = fields.get(name);
			if (value instanceof String text) {
				texts.add(text);
			} else if (value instanceof Iterable<?> values) {
				for (Object element : values) {
					if (element instanceof String text) {
						texts.add(text);
					}
				}
			}
		}
		return texts;
	}

	/**
	 * The persons the texts name.
	 *
	 * @param texts
	 *        What the document states as holders.
	 * @param persons
	 *        Per person its first name and its last name.
	 * @return The indexes of the persons that match one of the names, in the order of the persons.
	 */
	public static List<Integer> match(List<String> texts, List<String[]> persons) {
		List<Set<String>> names = names(texts);
		List<Integer> result = new ArrayList<>();
		for (int n = 0; n < persons.size(); n++) {
			List<String> first = words(persons.get(n)[0]);
			List<String> last = words(persons.get(n)[1]);
			if (first.isEmpty() || last.isEmpty()) {
				continue;
			}
			for (Set<String> name : names) {
				if (name.contains(first.get(0)) && name.containsAll(last)) {
					result.add(Integer.valueOf(n));
					break;
				}
			}
		}
		return result;
	}

	/** The names the texts state, each as the set of its words. */
	static List<Set<String>> names(List<String> texts) {
		List<Set<String>> names = new ArrayList<>();
		for (String text : texts) {
			if (text == null) {
				continue;
			}
			for (String segment : JOIN.split(text)) {
				String[] parts = segment.split(",");
				boolean lastFirst =
					parts.length == 2 && (words(parts[0]).size() == 1 || words(parts[1]).size() == 1);
				if (parts.length == 1 || lastFirst) {
					add(names, segment);
				} else {
					for (String part : parts) {
						add(names, part);
					}
				}
			}
		}
		// A single word borrows the words of the name next to it: the common last name.
		List<Set<String>> result = new ArrayList<>();
		for (int n = 0; n < names.size(); n++) {
			Set<String> name = new LinkedHashSet<>(names.get(n));
			if (name.size() == 1) {
				Set<String> neighbour = null;
				for (int m = n + 1; m < names.size() && neighbour == null; m++) {
					neighbour = names.get(m).size() > 1 ? names.get(m) : null;
				}
				for (int m = n - 1; m >= 0 && neighbour == null; m--) {
					neighbour = names.get(m).size() > 1 ? names.get(m) : null;
				}
				if (neighbour != null) {
					name.addAll(neighbour);
				}
			}
			result.add(name);
		}
		return result;
	}

	private static void add(List<Set<String>> names, String text) {
		Set<String> words = new LinkedHashSet<>(words(text));
		if (!words.isEmpty()) {
			names.add(words);
		}
	}

	/** The words of a name in normal form, without titles. */
	static List<String> words(String text) {
		List<String> result = new ArrayList<>();
		if (text == null) {
			return result;
		}
		for (String word : text.trim().split("[\\s.,]+")) {
			String normal = BookingTexts.normalize(word);
			if (!normal.isEmpty() && !TITLES.contains(normal)) {
				result.add(normal);
			}
		}
		return result;
	}
}
