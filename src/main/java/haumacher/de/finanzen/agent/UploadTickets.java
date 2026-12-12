/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.agent;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import com.top_logic.knowledge.wrap.person.Person;
import com.top_logic.model.TLObject;

/**
 * The permissions to send one file to the application, given out by
 * {@link FinanceTools#prepareUpload} and redeemed by {@link UploadServlet}.
 *
 * <p>
 * A ticket is a random secret that admits one request within {@link #VALIDITY} and acts as the
 * account it was issued to. It is kept in memory only: a restart voids it.
 * </p>
 */
final class UploadTickets {

	/** How long a ticket can be redeemed. */
	static final Duration VALIDITY = Duration.ofMinutes(15);

	/** The tickets of the application. */
	static final UploadTickets INSTANCE = new UploadTickets();

	/**
	 * What a ticket admits.
	 *
	 * @param person
	 *        The account the file is uploaded as.
	 * @param fileName
	 *        The name of the file.
	 * @param account
	 *        The <code>finanzen:Account</code> the document belongs to, <code>null</code> for none.
	 * @param receipt
	 *        Whether the file is a receipt.
	 * @param expires
	 *        The time the ticket ends.
	 */
	record Ticket(Person person, String fileName, TLObject account, boolean receipt, Instant expires) {
		// Pure data.
	}

	private final SecureRandom _random = new SecureRandom();

	private final Map<String, Ticket> _tickets = new HashMap<>();

	/**
	 * Issues a ticket.
	 *
	 * @return Its secret.
	 */
	synchronized String issue(Person person, String fileName, TLObject account, boolean receipt, Instant now) {
		_tickets.values().removeIf(ticket -> ticket.expires().isBefore(now));
		byte[] bytes = new byte[32];
		_random.nextBytes(bytes);
		String secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		_tickets.put(secret, new Ticket(person, fileName, account, receipt, now.plus(VALIDITY)));
		return secret;
	}

	/**
	 * Redeems a ticket: it is void afterwards.
	 *
	 * @return The ticket, <code>null</code> if it does not exist, was redeemed or has ended.
	 */
	synchronized Ticket redeem(String secret, Instant now) {
		Ticket ticket = _tickets.remove(secret);
		return ticket == null || ticket.expires().isBefore(now) ? null : ticket;
	}
}
