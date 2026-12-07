/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.time.LocalDate;

import junit.framework.TestCase;

import haumacher.de.finanzen.ledger.Lots;

/**
 * Review probe for the FIFO arithmetic with what a savings plan produces: fractions of shares, a
 * sale that ends inside a lot, a split in between. Invariants: selling in pieces gains the same as
 * selling at once, and after selling everything the gains are proceeds minus all that was paid.
 */
@SuppressWarnings("javadoc")
public class TestLotsProbe extends TestCase {

	private static final LocalDate DAY = LocalDate.of(2031, 1, 1);

	private static Lots plan() {
		Lots lots = new Lots();
		lots.open("a", DAY, 2.5, 100.00);
		lots.open("b", DAY.plusMonths(1), 2.5, 110.00);
		lots.open("c", DAY.plusMonths(2), 1.25, 60.00);
		return lots;
	}

	public void testSaleEndingInsideALot() {
		Lots lots = plan();
		// 3 shares: the whole first lot (100) and 0,5 of the second (22).
		Lots.Disposal sale = lots.sell("s", DAY.plusMonths(3), 3, 150.00);

		assertEquals(28.0, sale.gain(), 1e-9);
		assertEquals(3.25, lots.quantity(), 1e-9);
		assertEquals(88.0 + 60.0, lots.costBasis(), 1e-9);
		assertEquals(0.0, lots.uncovered(), 0.0);
	}

	public void testPiecesGainTheSameAsTheWhole() {
		Lots whole = plan();
		double atOnce = whole.sell("s", DAY.plusMonths(3), 3, 150.00).gain();

		Lots pieces = plan();
		double first = pieces.sell("s1", DAY.plusMonths(3), 1, 50.00).gain();
		double second = pieces.sell("s2", DAY.plusMonths(3), 2, 100.00).gain();

		assertEquals(atOnce, first + second, 1e-9);
		assertEquals(whole.costBasis(), pieces.costBasis(), 1e-9);
	}

	public void testSplitThenSellEverything() {
		Lots lots = plan();
		double gains = lots.sell("s", DAY.plusMonths(3), 3, 150.00).gain();
		// A split 1:2 doubles the 3,25 shares left and leaves what was paid for them.
		assertTrue(lots.split("x", DAY.plusMonths(4), 3.25));
		assertEquals(6.5, lots.quantity(), 1e-9);
		assertEquals(148.0, lots.costBasis(), 1e-9);

		gains += lots.sell("t", DAY.plusMonths(5), 6.5, 200.00).gain();

		assertEquals(0.0, lots.quantity(), 1e-9);
		assertEquals(0.0, lots.costBasis(), 1e-9);
		// Everything received minus everything paid.
		assertEquals(150.0 + 200.0 - 270.0, gains, 1e-9);
		assertEquals(0.0, lots.uncovered(), 0.0);
	}
}
