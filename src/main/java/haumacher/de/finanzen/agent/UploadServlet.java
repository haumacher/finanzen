/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.top_logic.basic.Logger;
import com.top_logic.basic.json.JSON;
import com.top_logic.model.TLObject;
import com.top_logic.util.TLContextManager;

import haumacher.de.finanzen.agent.UploadTickets.Ticket;
import haumacher.de.finanzen.importer.DocumentImporter;

/**
 * Takes the file an agent sends to the address {@link FinanceTools#prepareUpload} gave it, and
 * imports it: the request body is the file, the answer the document as JSON.
 *
 * <p>
 * The last segment of the path is the secret of the {@link UploadTickets ticket}, the only
 * credential of the request. The import runs as the account the ticket was issued to.
 * </p>
 */
public class UploadServlet extends HttpServlet {

	/** The path of the servlet below the context path. */
	public static final String PATH = "/agent-upload";

	/** The largest file taken. */
	static final int MAX_BYTES = 25 * 1024 * 1024;

	@Override
	protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
		doPut(request, response);
	}

	@Override
	protected void doPut(HttpServletRequest request, HttpServletResponse response) throws IOException {
		String path = request.getPathInfo();
		Ticket ticket = path == null ? null : UploadTickets.INSTANCE.redeem(path.substring(1), Instant.now());
		if (ticket == null) {
			error(response, HttpServletResponse.SC_NOT_FOUND,
				"This upload address does not exist, was used already or has ended. Ask for a new one.");
			return;
		}
		byte[] content = request.getInputStream().readNBytes(MAX_BYTES + 1);
		if (content.length > MAX_BYTES) {
			error(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
				"The file is larger than " + MAX_BYTES / (1024 * 1024) + " MB. Nothing was imported.");
			return;
		}
		if (content.length == 0) {
			error(response, HttpServletResponse.SC_BAD_REQUEST, "The request has no content. Nothing was imported.");
			return;
		}
		Map<String, Object> result;
		try {
			result = TLContextManager.inPersonContext(ticket.person(), () -> upload(ticket, content));
		} catch (RuntimeException ex) {
			Logger.error("The upload of an agent failed.", ex, UploadServlet.class);
			error(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
				"The import failed, see the log of the application.");
			return;
		}
		answer(response, HttpServletResponse.SC_OK, result);
	}

	/** Imports the file in the context of the account of the ticket. */
	static Map<String, Object> upload(Ticket ticket, byte[] content) {
		DocumentImporter importer = new DocumentImporter();
		boolean known = importer.findByContent(content) != null;
		TLObject document =
			importer.upload(ticket.fileName(), mimeType(ticket.fileName()), content, ticket.account(), ticket.receipt());
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("alreadyKnown", Boolean.valueOf(known));
		result.put("document", Answers.document(document));
		return result;
	}

	/** The content type by the extension: a client such as curl sends none that says anything. */
	static String mimeType(String fileName) {
		String name = fileName.toLowerCase();
		if (name.endsWith(".pdf")) {
			return "application/pdf";
		}
		if (name.endsWith(".csv")) {
			return "text/csv";
		}
		if (name.endsWith(".png")) {
			return "image/png";
		}
		if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
			return "image/jpeg";
		}
		return null;
	}

	private static void error(HttpServletResponse response, int status, String message) throws IOException {
		answer(response, status, Map.of("error", message));
	}

	private static void answer(HttpServletResponse response, int status, Map<String, Object> result)
			throws IOException {
		response.setStatus(status);
		response.setContentType("application/json");
		response.setCharacterEncoding(StandardCharsets.UTF_8.name());
		response.setHeader("Cache-Control", "no-store");
		response.setHeader("X-Content-Type-Options", "nosniff");
		response.getWriter().write(JSON.toString(result));
	}
}
