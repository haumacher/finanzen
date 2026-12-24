/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.top_logic.ai.core.agent.AgentRuntimeService;
import com.top_logic.ai.core.provider.LLMProviderService;
import com.top_logic.ai.core.scripting.AIScriptFunctions;
import com.top_logic.ai.core.scripting.I18NConstants;
import com.top_logic.basic.Logger;
import com.top_logic.basic.exception.I18NFailure;
import com.top_logic.basic.io.binary.BinaryData;
import com.top_logic.basic.util.ResKey;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.knowledge.wrap.person.Person;
import com.top_logic.model.TLObject;
import com.top_logic.util.TLContext;

import haumacher.de.finanzen.drafting.ParserDrafter.Draft;
import haumacher.de.finanzen.drafting.ParserDrafter.Model;
import haumacher.de.finanzen.drafting.ParserDrafter.Progress;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.parser.DocumentParseException;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.DocumentText;
import haumacher.de.finanzen.parser.ParserScripts;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.receipt.Receipts;

/**
 * The drafted parsers in the books: creating a draft for a document, approving, rejecting and
 * switching off. A draft is used for nothing before its approval.
 *
 * <p>
 * Each method opens its own transactions and must not be called inside another one.
 * </p>
 */
public class ParserDrafts {

	private final Model _model;

	private final DocumentImporter _importer;

	/** Creates {@link ParserDrafts} with the language model of the application. */
	public ParserDrafts() {
		this(new ChatModel(), new DocumentImporter());
	}

	/**
	 * Creates {@link ParserDrafts}.
	 *
	 * @param model
	 *        Writes the scripts.
	 * @param importer
	 *        Imports a document after the approval.
	 */
	public ParserDrafts(Model model, DocumentImporter importer) {
		_model = model;
		_importer = importer;
	}

	/**
	 * Why no parser can be drafted for the document, <code>null</code> if one can.
	 */
	public static String refusal(TLObject document) {
		if (document == null || document.tValueByName("originalFile") == null) {
			return Texts.text("noFile", "The document has no file.");
		}
		if (Receipts.marked(document) || Receipts.booked(document)) {
			return Texts.text("receipt", "The document is a receipt, the assistant reads each one on its own.");
		}
		String type = Fin.text(document, "documentType");
		if (type != null && !Receipts.DOCUMENT_TYPE.equals(type)) {
			return Texts.text("known", "There is a parser for this document: {0}.", type);
		}
		return null;
	}

	/**
	 * Lets the model write a parser for the document and stores it as draft. An earlier draft for the
	 * document is replaced.
	 *
	 * @return The <code>finanzen:ParserScript</code>.
	 * @throws DraftException
	 *         If there is no draft, with the reason.
	 */
	public TLObject create(TLObject document, Progress progress) {
		String refusal = refusal(document);
		if (refusal != null) {
			throw new DraftException(refusal);
		}
		Set<String> usedTypes = new HashSet<>(ParserScripts.documentTypes());
		for (TLObject script : Fin.all("ParserScript")) {
			if (!isDraftFor(script, document)) {
				usedTypes.add(Fin.text(script, "documentType"));
			}
		}
		byte[] content = content(document);
		String fileName = Fin.text(document, "fileName");
		Draft draft = new ParserDrafter(_model, (parser, type) -> fitsOther(parser, type, document)).draft(content, fileName,
			usedTypes, progress);

		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			for (TLObject script : new ArrayList<>(Fin.all("ParserScript"))) {
				if (isDraftFor(script, document)) {
					script.tDelete();
				}
			}
			TLObject script = Fin.create("ParserScript");
			script.tUpdateByName("documentType", draft.documentType());
			script.tUpdateByName("state", Fin.classifier("ParserScriptState", "Draft"));
			script.tUpdateByName("script", draft.script());
			script.tUpdateByName("sample", document);
			script.tUpdateByName("summary", DraftSummary.of(DocumentText.read(content, fileName), draft.result()));
			script.tUpdateByName("author", _model.name());
			script.tUpdateByName("createdAt", new Date());
			tx.commit();
			return script;
		} catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static boolean isDraftFor(TLObject script, TLObject document) {
		return isDraft(script) && document.equals(script.tValueByName("sample"));
	}

	private static boolean isDraft(TLObject script) {
		return Fin.classifier("ParserScriptState", "Draft") == script.tValueByName("state");
	}

	/**
	 * The type of a document read by another script that the parser fits, too; <code>null</code> if
	 * there is none. Such a document would be ambiguous from now on.
	 */
	private static String fitsOther(DocumentParser parser, String type, TLObject sample) {
		List<TLObject> documents = new ArrayList<>(Fin.all("Document"));
		documents.sort(Comparator.comparing((TLObject document) -> (Date) document.tValueByName("uploadedAt")).reversed());
		for (TLObject document : documents) {
			String other = Fin.text(document, "documentType");
			if (document.equals(sample) || other == null || other.equals(type) || Receipts.DOCUMENT_TYPE.equals(other)
				|| document.tValueByName("originalFile") == null) {
				continue;
			}
			try {
				parser.parse(type, content(document), Fin.text(document, "fileName"));
				return other;
			} catch (DocumentParseException ex) {
				// Does not fit, as it should be.
			}
		}
		return null;
	}

	/**
	 * Approves a draft: from now on it parses documents like a shipped script, and its sample
	 * document is imported at once. The script is run again before, the books may have changed since
	 * the draft.
	 *
	 * @return The sample document, <code>null</code> if it was deleted.
	 * @throws DraftException
	 *         If the script is no draft or does not pass any more.
	 */
	public TLObject approve(TLObject script) {
		if (!isDraft(script)) {
			throw new DraftException(Texts.text("noDraft", "The parser is no draft (any more)."));
		}
		TLObject sample = (TLObject) script.tValueByName("sample");
		String type = Fin.text(script, "documentType");
		if (sample == null) {
			throw new DraftException(Texts.text("noSample", "The document the parser was drafted for was deleted."));
		}
		if (ApplicationScripts.documentTypes().contains(type)) {
			throw new DraftException(Texts.text("typeUsed", "There is another parser for the type {0} by now.", type));
		}
		DocumentParser parser = new DocumentParser(any -> Fin.text(script, "script"));
		ParseResult result;
		try {
			result = parser.parse(type, content(sample), Fin.text(sample, "fileName"));
		} catch (DocumentParseException ex) {
			throw new DraftException(ex.getMessage());
		}
		if (!ScriptReview.incomplete(result).isEmpty()) {
			throw new DraftException(String.join("\n", ScriptReview.incomplete(result)));
		}
		String other = fitsOther(parser, type, sample);
		if (other != null) {
			throw new DraftException(Texts.text("fitsOther", "The parser also fits a document of the type {0}.", other));
		}
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			script.tUpdateByName("state", Fin.classifier("ParserScriptState", "Active"));
			script.tUpdateByName("approvedAt", new Date());
			script.tUpdateByName("approvedBy", user());
			script.tUpdateByName("approvedKinds", String.join(", ", ApplicationScripts.kinds(result)));
			tx.commit();
		}
		_importer.importDocument(sample);
		return sample;
	}

	/** Deletes a draft. */
	public void reject(TLObject script) {
		if (!isDraft(script)) {
			throw new DraftException(Texts.text("noDraft", "The parser is no draft (any more)."));
		}
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			script.tDelete();
			tx.commit();
		}
	}

	/** Switches an approved parser on or off. What it booked stays. */
	public void setActive(TLObject script, boolean active) {
		if (isDraft(script)) {
			throw new DraftException(Texts.text("notApproved", "A draft is approved first."));
		}
		if (active && ApplicationScripts.documentTypes().contains(Fin.text(script, "documentType"))) {
			throw new DraftException(Texts.text("typeUsed", "There is another parser for the type {0} by now.",
				Fin.text(script, "documentType")));
		}
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			script.tUpdateByName("state", Fin.classifier("ParserScriptState", active ? "Active" : "Inactive"));
			tx.commit();
		}
	}

	/** Whether the last import stopped because the kind of the result is new for its parser. */
	public static boolean hasNewKind(TLObject document) {
		String reason = document == null ? null : Fin.text(document, "parseError");
		return reason != null && reason.contains(ApplicationScripts.KIND_CHECK);
	}

	/**
	 * Approves the kinds of results a document shows for the parser that read it, and imports the
	 * document again.
	 */
	public TLObject approveKind(TLObject document) {
		String type = Fin.text(document, "documentType");
		TLObject script = type == null ? null : ApplicationScripts.active(type);
		if (script == null) {
			throw new DraftException(Texts.text("noParser", "The document was not read by a drafted parser."));
		}
		Set<String> kinds;
		try {
			kinds = ApplicationScripts.kinds(new DocumentParser(ApplicationScripts.INSTANCE).parse(type, content(document),
				Fin.text(document, "fileName")));
		} catch (DocumentParseException ex) {
			throw new DraftException(ex.getMessage());
		}
		try (Transaction tx = PersistencyLayer.getKnowledgeBase().beginTransaction()) {
			kinds.addAll(ApplicationScripts.kinds(Fin.text(script, "approvedKinds")));
			script.tUpdateByName("approvedKinds", String.join(", ", kinds));
			tx.commit();
		}
		_importer.importDocument(document);
		return document;
	}

	private static String user() {
		Person person = TLContext.currentUser();
		return person == null ? null : person.getName();
	}

	private static byte[] content(TLObject document) {
		try (InputStream in = ((BinaryData) document.tValueByName("originalFile")).getStream()) {
			return in.readAllBytes();
		} catch (IOException ex) {
			throw new DraftException(Texts.text("unreadable", "The file cannot be opened."));
		}
	}

	/** The name of the default model of the application. */
	private static String modelName() {
		try {
			return String.valueOf(AgentRuntimeService.getInstance().defaultTarget());
		} catch (RuntimeException ex) {
			return Texts.text("noModel", "no AI model is set up");
		}
	}

	/** The default model of the application, one exchange without tools per call. */
	private static class ChatModel implements Model {

		@Override
		public String answer(List<Map<String, Object>> messages) {
			if (!LLMProviderService.Module.INSTANCE.isActive() || !AgentRuntimeService.Module.INSTANCE.isActive()) {
				throw new DraftException(Texts.text("noAi", "The AI services of the application are not running."));
			}
			try {
				return AIScriptFunctions.chat(new ArrayList<>(messages), null, null, null, null);
			} catch (RuntimeException ex) {
				if (withoutAnswer(ex)) {
					return "";
				}
				Logger.info("The assistant did not draft a parser: " + ex.getMessage(), ParserDrafts.class);
				throw new DraftException(Texts.text("aiFailed", "The AI service did not answer: {0}", ex.getMessage()));
			}
		}

		/** Whether the model answered nothing or was cut off: another round may succeed. */
		private static boolean withoutAnswer(RuntimeException ex) {
			if (ex instanceof I18NFailure failure) {
				ResKey reason = failure.getErrorKey().plain();
				if (reason.equals(I18NConstants.ERROR_OUTPUT_LIMIT_REACHED__TOKENS.fill(null).plain())
					|| reason.equals(I18NConstants.ERROR_MODEL_OUTPUT_LIMIT_REACHED.plain())) {
					return true;
				}
			}
			return String.valueOf(ex.getMessage()).contains("NO_ANSWER");
		}

		@Override
		public String name() {
			return modelName();
		}
	}
}
