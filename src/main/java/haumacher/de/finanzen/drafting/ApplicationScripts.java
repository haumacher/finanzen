/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package haumacher.de.finanzen.drafting;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.top_logic.model.TLObject;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.parser.DocumentParser;
import haumacher.de.finanzen.parser.ParserScripts;
import haumacher.de.finanzen.parser.result.CheckResult;
import haumacher.de.finanzen.parser.result.ParseResult;
import haumacher.de.finanzen.parser.result.ProposedTransaction;

/**
 * The parser scripts the import uses: the ones shipped with the application
 * ({@link ParserScripts}), and the ones the assistant drafted and the user approved
 * (<code>finanzen:ParserScript</code> in the state <code>Active</code>). A shipped script wins over a
 * stored one of the same type.
 */
public final class ApplicationScripts implements DocumentParser.ScriptSource {

	/** The only instance, the scripts are read when they are needed. */
	public static final ApplicationScripts INSTANCE = new ApplicationScripts();

	/**
	 * The check that fails for a result of a kind the user has not seen from that parser yet.
	 */
	public static final String KIND_CHECK = "application: kind of result approved";

	/** The kind of a result with a snapshot, beside the kinds of transactions. */
	private static final String SNAPSHOT = "Snapshot";

	/** The kind of a transaction for which the script states none. */
	private static final String OTHER = "Other";

	private ApplicationScripts() {
		// Singleton constructor.
	}

	@Override
	public String script(String documentType) throws IOException {
		String shipped = ParserScripts.INSTANCE.script(documentType);
		if (shipped != null) {
			return shipped;
		}
		TLObject stored = active(documentType);
		return stored == null ? null : Fin.text(stored, "script");
	}

	/** The document types there is a script for. */
	public static List<String> documentTypes() {
		List<String> result = new ArrayList<>(ParserScripts.documentTypes());
		for (TLObject script : Fin.all("ParserScript")) {
			String type = Fin.text(script, "documentType");
			if (isActive(script) && !result.contains(type)) {
				result.add(type);
			}
		}
		return result;
	}

	/** Whether the script of the given type is shipped with the application. */
	public static boolean isShipped(String documentType) {
		return ParserScripts.documentTypes().contains(documentType);
	}

	/** The approved script that reads documents of the given type, <code>null</code> if there is none. */
	public static TLObject active(String documentType) {
		for (TLObject script : Fin.all("ParserScript")) {
			if (isActive(script) && documentType.equals(Fin.text(script, "documentType"))) {
				return script;
			}
		}
		return null;
	}

	private static boolean isActive(TLObject script) {
		return Fin.classifier("ParserScriptState", "Active") == script.tValueByName("state");
	}

	/**
	 * The result with a failed check, if it was read by a drafted parser and is of a kind the user has
	 * not approved for it: the parts of a drafted script no document went through are untested.
	 */
	public static ParseResult review(ParseResult result) {
		if (isShipped(result.documentType())) {
			return result;
		}
		TLObject script = active(result.documentType());
		if (script == null) {
			return result;
		}
		Set<String> unseen = kinds(result);
		unseen.removeAll(kinds(Fin.text(script, "approvedKinds")));
		if (unseen.isEmpty()) {
			return result;
		}
		return result.withChecks(List.of(new CheckResult(KIND_CHECK, false,
			"first document of the kind " + String.join(", ", unseen) + " for the parser " + result.documentType()
				+ ": compare the fields with the document, then use \"Approve kind\"")));
	}

	/** The kinds of what a result books or compares. */
	static Set<String> kinds(ParseResult result) {
		Set<String> kinds = new TreeSet<>();
		for (ProposedTransaction transaction : result.transactions()) {
			kinds.add(transaction.kind() == null ? OTHER : transaction.kind());
		}
		if (!result.snapshots().isEmpty()) {
			kinds.add(SNAPSHOT);
		}
		return kinds;
	}

	/** The kinds in the attribute <code>approvedKinds</code>. */
	static Set<String> kinds(String text) {
		Set<String> kinds = new TreeSet<>();
		if (text != null) {
			for (String kind : text.split(",")) {
				kinds.add(kind.strip());
			}
		}
		return kinds;
	}
}
