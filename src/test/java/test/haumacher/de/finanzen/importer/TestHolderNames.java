/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.importer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import junit.framework.TestCase;

import haumacher.de.finanzen.importer.HolderNames;

/**
 * The users a document names as holders: several names, "Last, First", titles, a common last name,
 * and names nobody has. All names are invented.
 */
@SuppressWarnings("javadoc")
public class TestHolderNames extends TestCase {

	private static final List<String[]> PERSONS = List.of(new String[] { "Max", "Mustermann" },
		new String[] { "Erika", "Mustermann" }, new String[] { "Jürgen", "Müller-Lüdenscheidt" },
		new String[] { null, null }, new String[] { "Erika", "Beispiel" });

	private static List<Integer> match(String... texts) {
		return HolderNames.match(List.of(texts), PERSONS);
	}

	public void testOneNamePerLine() {
		assertEquals(List.of(0, 1), match("Max Mustermann", "Erika Mustermann"));
		assertEquals(List.of(0), match("Herrn Dr. Max Mustermann"));
	}

	public void testSeveralNamesInOneText() {
		assertEquals(List.of(0, 1), match("Max Mustermann und Erika Mustermann"));
		assertEquals(List.of(0, 4), match("MAX MUSTERMANN / ERIKA BEISPIEL"));
		assertEquals(List.of(0, 1), match("Max Mustermann, Erika Mustermann"));
		assertEquals("Each name is compared by itself: nobody is mixed from two names.", List.of(0, 4),
			match("Max Mustermann und Erika Beispiel"));
	}

	public void testLastNameFirst() {
		assertEquals(List.of(0), match("Mustermann, Max"));
		assertEquals(List.of(0, 4), match("Mustermann, Max; Beispiel, Erika"));
		assertEquals(List.of(1), match("MUSTERMANN, ERIKA MARIA"));
	}

	public void testCommonLastName() {
		assertEquals(List.of(0, 1), match("Max und Erika Mustermann"));
		assertEquals(List.of(0, 1), match("Mustermann, Max und Erika"));
	}

	public void testUmlautsCaseAndDoubleNames() {
		assertEquals(List.of(2), match("JUERGEN MUELLER-LUEDENSCHEIDT"));
		assertEquals(List.of(2), match("Müller-Lüdenscheidt, Jürgen"));
	}

	public void testNoMatchProposesNobody() {
		assertEquals(List.of(), match("Erfundene Maschinenbau AG"));
		assertEquals("The last name alone is not a person.", List.of(), match("Familie Mustermann"));
		assertEquals(List.of(), match("Max Beispiel"));
		assertEquals(List.of(), match());
	}

	public void testFieldsOfAParseResult() {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("depotHolders", List.of("Max Mustermann", "Erika Mustermann"));
		fields.put("customer", "Beispiel, Erika");
		fields.put("bank", "Max Mustermann Bank");
		assertEquals(List.of("Max Mustermann", "Erika Mustermann", "Beispiel, Erika"), HolderNames.texts(fields));
		assertEquals(List.of(0, 1, 4), HolderNames.match(HolderNames.texts(fields), PERSONS));
		assertEquals(List.of(), HolderNames.texts(Map.of("bank", "Max Mustermann")));
	}
}
