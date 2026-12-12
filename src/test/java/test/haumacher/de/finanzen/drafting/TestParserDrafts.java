/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.drafting;

import static test.haumacher.de.finanzen.drafting.ArtificialBank.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialBuySettlement;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.drafting.DraftException;
import haumacher.de.finanzen.drafting.ParserDrafter;
import haumacher.de.finanzen.drafting.ParserDrafter.Model;
import haumacher.de.finanzen.drafting.ParserDrafts;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.receipt.ReceiptReadException;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * Test of {@link ParserDrafts}: a parser written by a (scripted) language model, from the document no
 * parser fits to the documents it reads after the approval.
 */
@SuppressWarnings("javadoc")
public class TestParserDrafts extends AbstractFinanzenTest {

	/** Answers with the given texts, the last one again and again, and keeps what it was asked. */
	private static class ScriptedModel implements Model {

		final List<List<Map<String, Object>>> _requests = new ArrayList<>();

		private final List<String> _answers;

		ScriptedModel(String... answers) {
			_answers = List.of(answers);
		}

		@Override
		public String answer(List<Map<String, Object>> messages) {
			_requests.add(messages);
			return _answers.get(Math.min(_requests.size(), _answers.size()) - 1);
		}

		@Override
		public String name() {
			return "scripted";
		}

		/** The report about the previous round in the given request. */
		String report(int request) {
			List<Map<String, Object>> messages = _requests.get(request);
			return (String) messages.get(messages.size() - 1).get("content");
		}
	}

	private static final String TYPE = "Nordlicht:Depotauszug";

	private final DocumentImporter _importer = new DocumentImporter(new Receipts((file, accounts) -> {
		throw new ReceiptReadException("No assistant in this test.");
	}));

	private TLObject upload(String name, byte[] content) {
		return _importer.upload(name, "application/pdf", content);
	}

	private TLObject draft(TLObject document, Model model) {
		return new ParserDrafts(model, _importer).create(document, (round, problem) -> {
			// No progress.
		});
	}

	private ParserDrafts drafts() {
		return new ParserDrafts(new ScriptedModel(""), _importer);
	}

	private static void refused(String reason, Runnable action) {
		try {
			action.run();
			fail("Not refused: " + reason);
		} catch (DraftException ex) {
			assertTrue(ex.getMessage(), ex.getMessage().contains(reason));
		}
	}

	public void testFromUnknownDocumentToApprovedParser() {
		account("Depot", "Asset", "DepotNumber", ArtificialBank.DEPOT);
		TLObject document = upload("a.pdf", holdings("30.09.2031").toPdf());
		assertEquals("Failed", status(document, "parseStatus"));

		ScriptedModel model = new ScriptedModel(answer(TYPE, HOLDINGS_SCRIPT));
		TLObject script = draft(document, model);

		assertEquals("Draft", status(script, "state"));
		assertEquals(TYPE, script.tValueByName("documentType"));
		assertEquals("scripted", script.tValueByName("author"));
		assertEquals(document, script.tValueByName("sample"));
		String summary = (String) script.tValueByName("summary");
		for (String part : List.of("30.09.2031", ArtificialBank.DEPOT, "2.640,09 EUR", "12,5 × Artificial Tech Fund (XX000TEST010)")) {
			assertTrue(summary, summary.contains(part));
		}
		String request = (String) model._requests.get(0).get(1).get("content");
		assertTrue(request, request.contains("\"Vermögensübersicht zum 30.09.2031\""));

		// A draft is used for nothing.
		TLObject later = upload("b.pdf", holdings("31.12.2031").toPdf());
		assertEquals("Failed", status(later, "parseStatus"));
		assertTrue(Fin.all("Snapshot").isEmpty());

		assertEquals(document, drafts().approve(script));
		assertEquals("Active", status(script, "state"));
		assertEquals("Snapshot", script.tValueByName("approvedKinds"));
		assertEquals(TYPE, document.tValueByName("documentType"));
		assertEquals(1, Fin.all("Snapshot").size());

		// The next document of the kind needs neither model nor user.
		_importer.importDocument(later);
		assertEquals(TYPE, later.tValueByName("documentType"));
		assertEquals(2, Fin.all("Snapshot").size());

		refused("", () -> drafts().approve(script));
		assertNotNull(ParserDrafts.refusal(document));

		drafts().setActive(script, false);
		TLObject last = upload("c.pdf", holdings("31.03.2032").toPdf());
		assertEquals("Failed", status(last, "parseStatus"));
		drafts().setActive(script, true);
		_importer.importDocument(last);
		assertEquals(TYPE, last.tValueByName("documentType"));
	}

	/** Every reason a script is sent back for, and what the model is told. */
	public void testCorrection() {
		TLObject document = upload("a.pdf", holdings("30.09.2031").toPdf());
		ScriptedModel model = new ScriptedModel(
			"I cannot do that.",
			answer(TYPE, "doc -> $doc.finPage(0).finAnchor(\"Depotauszug\")"),
			answer(TYPE, "doc -> { x = all(`finanzen:Account`); {\"fields\": {\"a\": 1}}; }"),
			answer(TYPE, "doc -> {\"fields\": {\"a\": 1}, \"checks\": []}"),
			// The number of the depot with the next label, as a real model did.
			answer(TYPE, HOLDINGS_SCRIPT.replace("right: $next.finLeft() - 2,", "")),
			answer(TYPE, HOLDINGS_SCRIPT.replace("left: $label.finRight() + 2", "left: 140")),
			answer(TYPE, HOLDINGS_SCRIPT.replace("{\"depotId\": $depot,", "{\"depotId\": \"" + ArtificialBank.DEPOT + "\",")),
			answer(TYPE, HOLDINGS_SCRIPT));

		TLObject script = draft(document, model);

		assertEquals(8, model._requests.size());
		String[] expected = { "required form", "Anchor not found: 'Depotauszug'", "must not use", "neither transactions",
			"is not a number", "fixed positions", "contains values of this document as texts: " + ArtificialBank.DEPOT };
		for (int n = 0; n < expected.length; n++) {
			assertTrue(model.report(n + 1), model.report(n + 1).contains(expected[n]));
		}
		// System, request, last answer and its report: the conversation does not grow.
		assertEquals(4, model._requests.get(7).size());
		assertFalse(((String) script.tValueByName("script")).contains(ArtificialBank.DEPOT));
	}

	public void testGivesUp() {
		TLObject document = upload("a.pdf", holdings("30.09.2031").toPdf());
		ScriptedModel model = new ScriptedModel(answer(TYPE, "doc -> {\"fields\": {\"a\": 1}}"));
		refused("8", () -> draft(document, model));
		assertEquals(ParserDrafter.MAX_ROUNDS, model._requests.size());
		assertTrue(Fin.all("ParserScript").isEmpty());
		assertEquals("Failed", status(document, "parseStatus"));
	}

	/** A script that also fits what another parser reads would make those documents ambiguous. */
	public void testMustNotFitOtherDocuments() {
		TLObject settlement = upload("kauf.pdf", ArtificialBuySettlement.SINGLE_ORDER.toPdf());
		assertEquals("ING:Wertpapierabrechnung", settlement.tValueByName("documentType"));
		TLObject document = upload("a.pdf", holdings("30.09.2031").toPdf());
		String greedy = """
			doc -> {"fields": {"a": 1}, "snapshots": [{"account": {"depot": "1"}, "snapshotDate": $doc.finPage(0).finRegion().finText().finDate(),
				"positions": []}], "checks": [finCheck("ok", true, "")]}
			""";
		ScriptedModel model = new ScriptedModel(answer(TYPE, greedy), answer(TYPE, HOLDINGS_SCRIPT));
		draft(document, model);
		assertTrue(model.report(1), model.report(1).contains("also fits a document of the type ING:Wertpapierabrechnung"));
	}

	/** The name of a shipped parser is not taken, a draft for the same document is replaced. */
	public void testNameAndReplacement() {
		TLObject document = upload("a.pdf", holdings("30.09.2031").toPdf());
		draft(document, new ScriptedModel(answer("ING:Jahresdepotauszug", HOLDINGS_SCRIPT)));
		assertEquals("ING:Jahresdepotauszug-2", Fin.all("ParserScript").get(0).tValueByName("documentType"));
		TLObject script = draft(document, new ScriptedModel(answer("Nordlicht:Depot/Auszug", HOLDINGS_SCRIPT)));
		assertEquals(List.of(script), Fin.all("ParserScript"));
		assertEquals("Nordlicht:Depot-Auszug", script.tValueByName("documentType"));
		drafts().reject(script);
		assertTrue(Fin.all("ParserScript").isEmpty());
	}

	/** A branch of the script no document went through is approved with its first document. */
	public void testNewKindStopsTheLine() {
		account("Depot", "Asset", "DepotNumber", ArtificialBank.DEPOT);
		TLObject transfer = upload("a.pdf", notice("Einbuchung", "10", "05.03.2031").toPdf());
		TLObject script = draft(transfer, new ScriptedModel(answer("Nordlicht:Mitteilung", NOTICE_SCRIPT)));
		drafts().approve(script);
		assertEquals("Transfer", script.tValueByName("approvedKinds"));
		assertEquals(1, Fin.all("Transaction").size());

		TLObject split = upload("b.pdf", notice("Split", "30", "06.03.2031").toPdf());
		assertEquals("Inconsistent", status(split, "parseStatus"));
		assertTrue(ParserDrafts.hasNewKind(split));
		assertEquals(1, Fin.all("Transaction").size());

		drafts().approveKind(split);
		assertFalse(ParserDrafts.hasNewKind(split));
		assertEquals("Split, Transfer", script.tValueByName("approvedKinds"));
		assertEquals(2, Fin.all("Transaction").size());
	}

	public void testRefusal() {
		assertNotNull(ParserDrafts.refusal(null));
		TLObject known = upload("kauf.pdf", ArtificialBuySettlement.SINGLE_ORDER.toPdf());
		assertTrue(ParserDrafts.refusal(known), ParserDrafts.refusal(known).contains("ING:Wertpapierabrechnung"));
		assertNull(ParserDrafts.refusal(upload("a.pdf", holdings("30.09.2031").toPdf())));
	}

	public static Test suite() {
		return suite(TestParserDrafts.class);
	}
}
