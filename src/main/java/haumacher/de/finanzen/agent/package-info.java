/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
/**
 * The application's own tools for an external agent, published by the MCP endpoint
 * <code>/mcp</code>.
 *
 * <p>
 * {@link haumacher.de.finanzen.agent.FinanceTools} offers what the pages of the application do -
 * the inbox, the import, categorizing, receipts - with the same rules: it calls the same code as
 * the commands of the views and decides nothing itself. A file does not travel through the model:
 * {@link haumacher.de.finanzen.agent.UploadTickets} gives out an address that takes one file, and
 * {@link haumacher.de.finanzen.agent.UploadServlet} imports what is sent there.
 * </p>
 */
package haumacher.de.finanzen.agent;
