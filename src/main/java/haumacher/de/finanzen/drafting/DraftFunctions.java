/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import com.top_logic.basic.config.annotation.Mandatory;
import com.top_logic.basic.util.ResKey;
import com.top_logic.layout.view.job.JobMonitor;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.operations.ScriptPrefix;
import com.top_logic.model.search.expr.config.operations.SideEffectFree;
import com.top_logic.model.search.expr.config.operations.TLScriptFunctions;

/**
 * Parsers drafted by the assistant, as TL-Script functions for the commands of the views: see
 * {@link ParserDrafts}. The functions that change something commit by themselves: call them outside of
 * <code>&lt;with-transaction&gt;</code>.
 */
@ScriptPrefix(DraftFunctions.PREFIX)
public class DraftFunctions extends TLScriptFunctions {

	/** The prefix of the functions. */
	public static final String PREFIX = "finDraft";

	/**
	 * Lets the assistant write a parser for the document. Takes up to some minutes: run it as job.
	 *
	 * @param document
	 *        The <code>finanzen:Document</code> no parser fits.
	 * @param job
	 *        The monitor of the job, for progress and cancelling.
	 * @return The draft, a <code>finanzen:ParserScript</code>.
	 */
	public static TLObject create(@Mandatory TLObject document, @Mandatory JobMonitor job) {
		return new ParserDrafts().create(document, (round, problem) -> {
			job.checkCancelled();
			job.progress(round - 1, ParserDrafter.MAX_ROUNDS);
			job.message(ResKey.text(round == 1 ? Texts.text("first", "The assistant writes the parser …")
				: Texts.text("again", "Attempt {0} of {1}: the assistant corrects the parser …", Integer.valueOf(round),
					Integer.valueOf(ParserDrafter.MAX_ROUNDS))));
		});
	}

	/**
	 * Why no parser can be drafted for the document, nothing if one can.
	 *
	 * @param document
	 *        The document, nothing if none is selected.
	 */
	@SideEffectFree
	public static String refusal(TLObject document) {
		return ParserDrafts.refusal(document);
	}

	/**
	 * The name of the AI model the content of the document is sent to.
	 */
	@SideEffectFree
	public static String model() {
		return ParserDrafts.modelName();
	}

	/**
	 * Approves a draft and imports its sample document.
	 *
	 * @param script
	 *        The draft.
	 * @return The sample document.
	 */
	public static TLObject approve(@Mandatory TLObject script) {
		return new ParserDrafts().approve(script);
	}

	/**
	 * Deletes a draft.
	 *
	 * @param script
	 *        The draft.
	 * @return The document type of the deleted draft.
	 */
	public static String reject(@Mandatory TLObject script) {
		String type = (String) script.tValueByName("documentType");
		new ParserDrafts().reject(script);
		return type;
	}

	/**
	 * Switches an approved parser on or off.
	 *
	 * @param script
	 *        The parser.
	 * @param active
	 *        Whether it reads documents from now on.
	 * @return The parser.
	 */
	public static TLObject setActive(@Mandatory TLObject script, boolean active) {
		new ParserDrafts().setActive(script, active);
		return script;
	}

	/**
	 * Whether the document waits for the approval of a kind of result its parser had not shown before.
	 *
	 * @param document
	 *        The document, nothing if none is selected.
	 */
	@SideEffectFree
	public static boolean hasNewKind(TLObject document) {
		return ParserDrafts.hasNewKind(document);
	}

	/**
	 * Approves the kind of result the document shows for its parser, and imports it again.
	 *
	 * @param document
	 *        The document.
	 * @return The document.
	 */
	public static TLObject approveKind(@Mandatory TLObject document) {
		return new ParserDrafts().approveKind(document);
	}
}
