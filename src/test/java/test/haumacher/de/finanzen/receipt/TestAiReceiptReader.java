/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.receipt;

import java.util.List;

import junit.framework.Test;
import junit.framework.TestSuite;

import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialPdf;

import test.com.top_logic.TestPersonSetup;
import test.com.top_logic.basic.module.ServiceTestSetup;
import test.com.top_logic.knowledge.KBSetup;

import com.top_logic.ai.core.agent.AgentApplicationService;
import com.top_logic.ai.core.agent.AgentPolicyService;
import com.top_logic.ai.core.agent.AgentRuntimeService;
import com.top_logic.ai.core.execution.AgentExecutionStore;
import com.top_logic.ai.core.message.AssistantMessage;
import com.top_logic.ai.core.message.ContentPart;
import com.top_logic.ai.core.message.Message;
import com.top_logic.ai.core.message.PdfContent;
import com.top_logic.ai.core.message.TextContent;
import com.top_logic.ai.core.message.UserMessage;
import com.top_logic.ai.core.provider.LLMProviderService;
import com.top_logic.ai.core.provider.ProviderException;
import com.top_logic.ai.core.provider.ProviderRequest;
import com.top_logic.ai.core.provider.ResponseFormat;
import com.top_logic.ai.core.provider.ScriptedModel.Reply;
import com.top_logic.ai.core.provider.ScriptedModel.Script;
import com.top_logic.ai.core.provider.ScriptedProvider;
import com.top_logic.ai.core.provider.ScriptedProviderOverride;
import com.top_logic.ai.core.security.AiToolAccessService;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.io.binary.BinaryDataFactory;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.knowledge.wrap.person.PersonManager;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.util.TLContext;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.drafting.DraftException;
import haumacher.de.finanzen.drafting.ParserDrafts;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;
import haumacher.de.finanzen.receipt.AiReceiptReader;
import haumacher.de.finanzen.receipt.ReceiptFacts;
import haumacher.de.finanzen.receipt.ReceiptReadException;
import haumacher.de.finanzen.receipt.ReceiptReader.Identifier;
import haumacher.de.finanzen.receipt.ReceiptReader.KnownAccount;
import haumacher.de.finanzen.receipt.ReceiptReader.Reading;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * Test of {@link AiReceiptReader}: the model call for a receipt on the engine's scripted provider -
 * no model, no key. Everything between the reader and the provider is real: the script function
 * <code>aiChat</code>, the routing of the provider service, the run limits and the recording of the
 * run.
 */
@SuppressWarnings("javadoc")
public class TestAiReceiptReader extends AbstractFinanzenTest {

	private static final String MODEL = "scripted-model";

	private static final String ANSWER = "{\"date\": \"2031-09-02\", \"total\": 432.10, \"currency\": \"EUR\","
		+ " \"counterparty\": \"Werkstatt Beispiel GmbH\", \"purpose\": \"Inspektion\", \"invoiceNumber\": \"RE-1\","
		+ " \"identifiers\": [\"X-QZ 4711\"], \"suggestedAccount\": null, \"problem\": null}";

	private static final List<KnownAccount> ACCOUNTS =
		List.of(new KnownAccount("Auto", "Expense", List.of(new Identifier("Kennzeichen", "X-QZ 4711"))));

	private ScriptedProviderOverride _override;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		// A model call acts as an account: the user who uploads the receipt.
		TLContext.getContext().setPerson(TestPersonSetup.getTestPerson());
		_override = ScriptedProviderOverride.install(MODEL, List.of(MODEL));
	}

	@Override
	protected void tearDown() throws Exception {
		_override.restore();
		// The books are emptied while the context still has its account.
		super.tearDown();
	}

	private static BinaryData invoice() {
		byte[] pdf = new ArtificialPdf().text(70, 100, "Werkstatt Beispiel GmbH")
			.text(70, 130, "Rechnungsbetrag 432,10 EUR").toPdf();
		// As an upload that reports no content type stores it.
		return BinaryDataFactory.createBinaryData(pdf, BinaryData.CONTENT_TYPE_OCTET_STREAM, "rechnung.pdf");
	}

	public void testTheReceiptGoesToTheModelAsDocumentWithTheSchema() throws ReceiptReadException {
		ScriptedProvider.install(Script.of(Reply.text(ANSWER)));

		Reading reading = new AiReceiptReader().read(invoice(), ACCOUNTS);

		assertEquals(ANSWER, reading.answer());
		assertTrue(reading.reader(), reading.reader().startsWith(AiReceiptReader.READER_PREFIX));
		assertTrue(reading.reader(), reading.reader().endsWith(MODEL));
		assertEquals("X-QZ 4711", ReceiptFacts.parse(reading.answer()).identifiers().get(0));

		ProviderRequest request = single(ScriptedProvider.requests());
		assertTrue("The exchange has no tools: the model cannot change anything.", request.tools().isEmpty());
		assertTrue(request.systemPrompt(), request.systemPrompt().contains("You only extract"));
		ResponseFormat format = request.responseFormat();
		assertEquals(ResponseFormat.Kind.JSON_SCHEMA, format.kind());
		assertEquals(ReceiptFacts.schema(), format.schema());
		assertTrue(format.strict());

		Message message = single(request.messages());
		List<ContentPart> content = ((UserMessage) message).content();
		assertEquals(2, content.size());
		String text = ((TextContent) content.get(0)).text();
		assertTrue(text, text.contains("- \"Auto\" (Expense): Kennzeichen = X-QZ 4711"));
		// The file itself, as a document.
		assertEquals("application/pdf", ((PdfContent) content.get(1)).mediaType());
	}

	public void testARefusingProviderIsAReason() {
		ScriptedProvider.install((request, turn) -> {
			throw new ProviderException(ProviderException.Kind.INVALID_REQUEST, 400,
				"This model does not support document input.");
		});

		try {
			new AiReceiptReader().read(invoice(), ACCOUNTS);
			fail("Read.");
		} catch (ReceiptReadException ex) {
			assertTrue(ex.getMessage(), ex.getMessage().contains("This model does not support document input."));
		}
	}

	/** A draft of a parser cut off at the output limit is a round without answer, not the end of the drafting. */
	public void testACutOffDraftIsAskedAgain() {
		DocumentImporter importer = new DocumentImporter(new Receipts((file, accounts) -> {
			throw new ReceiptReadException("No assistant in this step.");
		}));
		TLObject document = importer.upload("unbekannt.pdf", "application/pdf",
			new ArtificialPdf().text(70, 100, "Mitteilung der Bank Beispiel").text(70, 130, "Betrag 12,34 EUR").toPdf());
		ScriptedProvider.install((request, turn) -> new Reply(List.of(), AssistantMessage.FINISH_MAX_TOKENS,
			Reply.text("").usage()));
		int[] rounds = { 0 };

		try {
			new ParserDrafts().create(document, (round, problem) -> rounds[0] = Math.max(rounds[0], round));
			fail("Drafted.");
		} catch (DraftException ex) {
			assertEquals(ex.getMessage(), 8, rounds[0]);
		}
	}

	/** The whole way with the real reader: upload, model call, proposal, acceptance. */
	public void testUploadedReceiptBecomesAProposalAndIsBookedOnAcceptance() {
		TLObject car = account("Auto", "Expense", null, null);
		try (Transaction tx = begin()) {
			TLObject identifier = Fin.create("AccountIdentifier");
			identifier.tUpdateByName("kind", Fin.classifier("IdentifierKind", "Custom"));
			identifier.tUpdateByName("kindName", "Kennzeichen");
			identifier.tUpdateByName("value", "X-QZ 4711");
			car.tUpdateByName("identifiers", List.of(identifier));
			tx.commit();
		}
		ScriptedProvider.install(Script.of(Reply.text(ANSWER)));
		byte[] pdf = new ArtificialPdf().text(70, 100, "Werkstatt Beispiel GmbH")
			.text(70, 130, "Rechnungsbetrag 432,10 EUR").toPdf();

		TLObject document = new DocumentImporter().upload("rechnung.pdf", "application/pdf", pdf);

		assertEquals((String) document.tValueByName("parseError"), "Proposed", status(document, "parseStatus"));
		assertEquals(car, document.tValueByName("account"));
		assertEquals(AiReceiptReader.READER_PREFIX + MODEL,
			((String) document.tValueByName("parserVersion")).replaceAll(":.*/", ":"));
		assertEquals(0, Fin.all("Transaction").size());
		// The model is told the account with its identifier, and nothing about bank accounts.
		String text = ((TextContent) ((UserMessage) single(single(ScriptedProvider.requests()).messages())).content()
			.get(0)).text();
		assertTrue(text, text.contains("- \"Auto\" (Expense): Kennzeichen = X-QZ 4711"));

		Receipts.accept(document, null, false);

		assertEquals("Parsed", status(document, "parseStatus"));
		TLObject transaction = single(PostingSources.transactionsOf(document));
		assertEquals(car, postings(transaction).get(0).tValueByName("account"));
		assertEquals(432.10, number(postings(transaction).get(0), "value"), 0.0);
	}

	private static <T> T single(List<T> list) {
		assertEquals(list.toString(), 1, list.size());
		return list.get(0);
	}

	public static Test suite() {
		return KBSetup.getSingleKBTest(TestAiReceiptReader.class,
			ServiceTestSetup.createStarterFactoryForModules(TestPersonSetup.wrap(TestSuite::new),
				SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE,
				PersonManager.Module.INSTANCE,
				LLMProviderService.Module.INSTANCE, AgentRuntimeService.Module.INSTANCE,
				AgentApplicationService.Module.INSTANCE, AgentPolicyService.Module.INSTANCE,
				AiToolAccessService.Module.INSTANCE, AgentExecutionStore.Module.INSTANCE));
	}
}
