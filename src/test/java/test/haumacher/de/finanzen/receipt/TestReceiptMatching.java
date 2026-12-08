/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.receipt;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import junit.framework.TestCase;

import haumacher.de.finanzen.receipt.ReceiptFacts;
import haumacher.de.finanzen.receipt.ReceiptMatching;
import haumacher.de.finanzen.receipt.ReceiptMatching.Decision;
import haumacher.de.finanzen.receipt.ReceiptMatching.Payment;
import haumacher.de.finanzen.receipt.ReceiptReadException;

/**
 * Test of the pure rules for receipts: which open payment is the payment of a receipt
 * ({@link ReceiptMatching#payment}), which account its identifiers name
 * ({@link ReceiptMatching#accounts}), and how the answer of the assistant is read
 * ({@link ReceiptFacts#parse}). All data is invented.
 */
@SuppressWarnings("javadoc")
public class TestReceiptMatching extends TestCase {

	private static final LocalDate INVOICE = LocalDate.of(2031, 9, 2);

	private static final String WORKSHOP = "Werkstatt Beispiel GmbH";

	private static Payment payment(int day, String amount, String counterparty, String purpose) {
		return new Payment(List.of(INVOICE.withDayOfMonth(1).plusDays(day - 1)), Double.parseDouble(amount), counterparty,
			purpose);
	}

	private static Decision decide(Payment... payments) {
		return ReceiptMatching.payment(INVOICE, 432.10, WORKSHOP, "RE-2031-0815", List.of(payments));
	}

	public void testThePaymentWithTheAmountInTheWindow() {
		Decision decision = decide(payment(5, "-19.99", "Buchladen", null), payment(5, "-432.10", WORKSHOP, null));

		assertEquals(1, decision.match());
		assertTrue(decision.byText());
		assertFalse(decision.ambiguous());
	}

	public void testAmountMustBeTheNegatedTotal() {
		assertFalse(decide(payment(5, "432.10", WORKSHOP, null)).matched());
		assertFalse(decide(payment(5, "-432.11", WORKSHOP, null)).matched());
		assertFalse(decide().matched());
	}

	public void testWindow() {
		// The invoice is of the 2nd: seven days before and sixty days after it.
		assertTrue(decide(new Payment(List.of(INVOICE.minusDays(7)), -432.10, null, null)).matched());
		assertFalse(decide(new Payment(List.of(INVOICE.minusDays(8)), -432.10, null, null)).matched());
		assertTrue(decide(new Payment(List.of(INVOICE.plusDays(60)), -432.10, null, null)).matched());
		assertFalse(decide(new Payment(List.of(INVOICE.plusDays(61)), -432.10, null, null)).matched());
		// One of the days of the payment is enough.
		assertTrue(decide(new Payment(List.of(INVOICE.plusDays(70), INVOICE.plusDays(3)), -432.10, null, null)).matched());
	}

	public void testWithoutDateNothingMatches() {
		assertFalse(
			ReceiptMatching.payment(null, 432.10, WORKSHOP, null, List.of(payment(5, "-432.10", WORKSHOP, null))).matched());
	}

	public void testAmountAndDateAloneCarryASinglePayment() {
		Decision decision = decide(payment(5, "-432.10", "Kartenzahlung", "Einkauf"));

		assertEquals(0, decision.match());
		assertFalse("The texts do not name the receipt.", decision.byText());
	}

	public void testTextsDecideBeforeTheDay() {
		// The nearer payment names somebody else; the later one names the invoice number.
		Decision decision = decide(payment(3, "-432.10", "Moebelhaus Muster", "Kauf"),
			payment(20, "-432.10", "Sammelueberweisung", "Rechnung RE 2031 0815 vielen Dank"));

		assertEquals(1, decision.match());
		assertTrue(decision.byText());
	}

	public void testNearestInTimeAmongEqualTexts() {
		// A monthly bill of the same amount: the payment after the invoice, not the one a month later.
		Decision decision = decide(payment(40, "-432.10", WORKSHOP, null), payment(6, "-432.10", WORKSHOP, null));

		assertEquals(1, decision.match());
	}

	public void testEquallyGoodPaymentsAreNotDecided() {
		Decision decision = decide(payment(5, "-432.10", WORKSHOP, null), payment(9, "-12.00", WORKSHOP, null),
			payment(5, "-432.10", WORKSHOP, null));

		assertFalse(decision.matched());
		assertEquals(List.of(Integer.valueOf(0), Integer.valueOf(2)), decision.candidates());
	}

	public void testNamesIssuer() {
		assertTrue(ReceiptMatching.namesIssuer(WORKSHOP, "WERKSTATT BEISPIEL GMBH", null));
		assertTrue("A bank cuts the name.", ReceiptMatching.namesIssuer(WORKSHOP, "Werkstatt Beispi", null));
		assertTrue("A card payment prints the shop with its town.",
			ReceiptMatching.namesIssuer("Autohaus Müller GmbH & Co. KG", "AUTOHAUS MUELLER//MUSTERSTADT/DE", null));
		assertTrue("The name is in the purpose.",
			ReceiptMatching.namesIssuer(WORKSHOP, "Zahlungsdienst", "Ihr Einkauf bei Werkstatt Beispiel"));
		assertFalse(ReceiptMatching.namesIssuer(WORKSHOP, "Baeckerei Muster GmbH", "Danke"));
		assertFalse("A legal form names nobody.", ReceiptMatching.namesIssuer("Alpha GmbH", "Omega GmbH", null));
		assertFalse(ReceiptMatching.namesIssuer(null, WORKSHOP, null));
	}

	public void testAccountsByIdentifier() {
		List<List<String>> identifiers = List.of(List.of("S-XY 1234"), List.of(), List.of("K 77/4711", "ZN-0042"));

		assertEquals(List.of(Integer.valueOf(0)), ReceiptMatching.accounts(List.of("s xy1234"), identifiers));
		assertEquals(List.of(Integer.valueOf(0), Integer.valueOf(2)),
			ReceiptMatching.accounts(List.of("SXY1234", "zn 0042"), identifiers));
		assertEquals(List.of(), ReceiptMatching.accounts(List.of("S-XY 1235", ""), identifiers));
		assertEquals(List.of(), ReceiptMatching.accounts(List.of(), identifiers));
	}

	public void testFactsOfAnAnswer() throws ReceiptReadException {
		ReceiptFacts facts = ReceiptFacts.parse("""
			{"date": "2031-09-02", "total": 432.10, "currency": "eur", "counterparty": "Werkstatt Beispiel GmbH",
			 "purpose": "Inspektion", "invoiceNumber": "RE-2031-0815", "identifiers": ["S-XY 1234"],
			 "suggestedAccount": null, "problem": null}""");

		assertEquals(INVOICE, facts.date());
		assertEquals(0, new BigDecimal("432.1").compareTo(facts.total()));
		assertEquals("EUR", facts.currency());
		assertEquals(WORKSHOP, facts.counterparty());
		assertEquals("RE-2031-0815", facts.invoiceNumber());
		assertEquals(List.of("S-XY 1234"), facts.identifiers());
		assertNull(facts.suggestedAccount());
		assertNull(facts.problem());
	}

	public void testAnswerIsReadLiberally() throws ReceiptReadException {
		ReceiptFacts facts = ReceiptFacts.parse("""
			Here is the result:
			```json
			{"date": "02.09.2031", "total": "1.432,10 EUR", "identifiers": "none", "suggestedAccount": "Auto"}
			```""");

		assertEquals(INVOICE, facts.date());
		assertEquals(0, new BigDecimal("1432.10").compareTo(facts.total()));
		assertEquals(List.of(), facts.identifiers());
		assertEquals("Auto", facts.suggestedAccount());
		assertNull(facts.counterparty());
	}

	public void testUnusableAnswers() {
		for (String answer : new String[] { null, "", "I cannot read this file.", "[1, 2]", "{\"date\": \"soon\"}",
			"{\"total\": \"many\"}", "{broken" }) {
			try {
				ReceiptFacts.parse(answer);
				fail("Accepted: " + answer);
			} catch (ReceiptReadException ex) {
				assertNotNull(ex.getMessage());
			}
		}
	}

	public void testSchemaIsClosed() {
		assertEquals(Boolean.FALSE, ReceiptFacts.schema().get("additionalProperties"));
		assertEquals(((java.util.Map<?, ?>) ReceiptFacts.schema().get("properties")).keySet().stream().toList(),
			ReceiptFacts.schema().get("required"));
	}
}
