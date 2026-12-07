/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.assign;

import junit.framework.TestCase;

import haumacher.de.finanzen.assign.RuleMatching;
import haumacher.de.finanzen.assign.RuleMatching.Conditions;
import haumacher.de.finanzen.assign.RuleMatching.Line;

/**
 * The conditions of a booking rule: normalized "contains", direction, amount range, the account of
 * the line, and the rule without condition. All values are invented.
 */
@SuppressWarnings("javadoc")
public class TestRuleMatching extends TestCase {

	private static final Line ATM = new Line("GELDAUTOMAT Musterstadt Süd", "Bargeldauszahlung 12.09. 14:03",
		"Bargeldauszahlung", -150.00);

	private static Conditions counterparty(String text) {
		return new Conditions(false, false, text, null, null, null, null, null);
	}

	public void testCounterpartyContainsIgnoresCaseSpacingAndPunctuation() {
		assertTrue(RuleMatching.matches(counterparty("geldautomat"), ATM));
		assertTrue(RuleMatching.matches(counterparty("Geld-Automat  Musterstadt"), ATM));
		assertFalse(RuleMatching.matches(counterparty("Kartenzahlung"), ATM));
	}

	public void testUmlautsAreTransliterated() {
		Line bakery = new Line("Bäckerei Müller & Söhne", null, null, -8.40);
		assertTrue(RuleMatching.matches(counterparty("BAECKEREI MUELLER"), bakery));
		assertTrue(RuleMatching.matches(counterparty("bäckerei müller"), bakery));
		Line upper = new Line("BAECKEREI MUELLER SOEHNE", null, null, -8.40);
		assertTrue("A format that transliterates states the same counterparty.",
			RuleMatching.matches(counterparty("Bäckerei Müller"), upper));
		Line street = new Line("Straßenverkehrsamt", null, null, -30);
		assertTrue(RuleMatching.matches(counterparty("STRASSENVERKEHRSAMT"), street));
	}

	public void testPurposeAndBookingText() {
		assertTrue(RuleMatching.matches(new Conditions(false, false, null, "bargeldauszahlung", null, null, null, null),
			ATM));
		assertTrue(RuleMatching.matches(new Conditions(false, false, null, null, "Bargeld", null, null, null), ATM));
		assertFalse("All conditions must hold.", RuleMatching
			.matches(new Conditions(false, false, "Geldautomat", "Miete", null, null, null, null), ATM));
		assertFalse("A line without the text does not contain it.", RuleMatching.matches(
			new Conditions(false, false, null, "Miete", null, null, null, null), new Line("X", null, null, -1)));
	}

	public void testDirection() {
		Line incoming = new Line("Erika Mustermann", "Geburtstag", null, 50.00);
		Conditions in = new Conditions(false, false, "Mustermann", null, null, RuleMatching.INCOMING, null, null);
		Conditions out = new Conditions(false, false, "Mustermann", null, null, RuleMatching.OUTGOING, null, null);
		Conditions any = new Conditions(false, false, "Mustermann", null, null, "Any", null, null);
		assertTrue(RuleMatching.matches(in, incoming));
		assertFalse(RuleMatching.matches(out, incoming));
		assertTrue(RuleMatching.matches(any, incoming));
		Line outgoing = new Line("Erika Mustermann", "Rückzahlung", null, -50.00);
		assertFalse(RuleMatching.matches(in, outgoing));
		assertTrue(RuleMatching.matches(out, outgoing));
		assertTrue(RuleMatching.matches(any, outgoing));
	}

	public void testAmountRangeIsInclusiveAndWithoutSign() {
		Conditions range =
			new Conditions(false, false, null, null, null, null, Double.valueOf(100), Double.valueOf(150));
		assertTrue("The upper bound is included; the sign does not count.", RuleMatching.matches(range, ATM));
		assertTrue(RuleMatching.matches(range, new Line(null, null, null, 100.00)));
		assertFalse(RuleMatching.matches(range, new Line(null, null, null, -99.99)));
		assertFalse(RuleMatching.matches(range, new Line(null, null, null, -150.01)));
		Conditions from = new Conditions(false, false, null, null, null, null, Double.valueOf(1000), null);
		assertTrue(RuleMatching.matches(from, new Line(null, null, null, 2500)));
		assertFalse(RuleMatching.matches(from, ATM));
	}

	public void testAccountOfTheLine() {
		assertTrue(RuleMatching.matches(new Conditions(true, true, null, null, null, null, null, null), ATM));
		assertFalse(RuleMatching.matches(new Conditions(true, false, "Geldautomat", null, null, null, null, null), ATM));
	}

	public void testRuleWithoutConditionMatchesNothing() {
		assertFalse(RuleMatching.matches(new Conditions(false, false, null, null, null, null, null, null), ATM));
		assertFalse("Punctuation only is no condition.",
			RuleMatching.matches(new Conditions(false, false, " - ", "...", null, "Any", null, null), ATM));
	}
}
