/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.agent;

import java.time.Instant;

import junit.framework.TestCase;

/**
 * An upload address admits one request, and none after its time. In the package of the tested class:
 * the tickets are nobody else's business.
 */
@SuppressWarnings("javadoc")
public class TestUploadTickets extends TestCase {

	private static final Instant NOW = Instant.parse("2031-09-12T10:00:00Z");

	public void testOnce() {
		UploadTickets tickets = new UploadTickets();
		String secret = tickets.issue(null, "a.pdf", null, true, NOW);
		assertNull(tickets.redeem("other", NOW));
		assertEquals("a.pdf", tickets.redeem(secret, NOW).fileName());
		assertNull(tickets.redeem(secret, NOW));
	}

	public void testExpiry() {
		UploadTickets tickets = new UploadTickets();
		String secret = tickets.issue(null, "a.pdf", null, false, NOW);
		assertNull(tickets.redeem(secret, NOW.plus(UploadTickets.VALIDITY).plusSeconds(1)));
	}
}
