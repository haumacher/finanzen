/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.agent;

import java.io.IOException;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;

import com.top_logic.base.discovery.DiscoveryContext;

/**
 * Keeps the address a client of the MCP endpoint reaches the application at while its request is
 * served, so that {@link FinanceTools#prepareUpload} can answer an absolute one.
 *
 * <p>
 * The endpoint runs a tool in an interaction without request, but on the thread of the request:
 * the address is bound to that thread. Nothing is kept beyond the request - an address one client
 * sent must never be given to another. The address is the configured public one
 * (<code>tl_host</code>), if there is one.
 * </p>
 */
public class AgentAddressFilter implements Filter {

	private static final ThreadLocal<DiscoveryContext> ADDRESS = new ThreadLocal<>();

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		ADDRESS.set(DiscoveryContext.fromRequest((HttpServletRequest) request));
		try {
			chain.doFilter(request, response);
		} finally {
			ADDRESS.remove();
		}
	}

	/** The address of the application for the request served on this thread. */
	static DiscoveryContext address() {
		DiscoveryContext address = ADDRESS.get();
		return address != null ? address : DiscoveryContext.current();
	}
}
