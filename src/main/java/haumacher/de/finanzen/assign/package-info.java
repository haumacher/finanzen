/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
/**
 * Categorizing statement lines: the counter posting that balances a one-sided transaction.
 *
 * <p>
 * {@link haumacher.de.finanzen.assign.Assignments} writes: the command assigning a counter account
 * to many transactions at once, taking over proposals, the automatic rules of the import, merging
 * the two halves of a transfer between own accounts, and the undo of all of it.
 * {@link haumacher.de.finanzen.assign.Suggestions} reads: the proposal for an open line, from a
 * booking rule ({@link haumacher.de.finanzen.assign.RuleMatching}) or from earlier bookings.
 * {@link haumacher.de.finanzen.assign.AssignFunctions} offers both to the views as TL-Script.
 * Everything works on the attributes of postings, never on the format a line was read from.
 * </p>
 */
package haumacher.de.finanzen.assign;
