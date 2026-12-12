/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen;

import java.util.ArrayList;
import java.util.List;

import junit.framework.Test;

import test.com.top_logic.basic.BasicTestCase;
import test.com.top_logic.basic.module.ServiceTestSetup;
import test.com.top_logic.knowledge.KBSetup;

import com.top_logic.knowledge.service.KBUtils;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.model.TLClassifier;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.PostingSources;

/**
 * Base class of tests working with objects of the model <code>finanzen</code>: every test starts and
 * ends with empty books. All data is invented.
 */
@SuppressWarnings("javadoc")
public abstract class AbstractFinanzenTest extends BasicTestCase {

	/** The IBAN the artificial fixtures print, in its printed groups. */
	protected static final String IBAN = "DE43 1234 5678 9012 3456 78";

	/** The depot number the artificial fixtures print. */
	protected static final String DEPOT = "1234567890";

	private static final String[] TYPES = { "ParserScript", "Transaction", "Posting", "PostingSource", "Snapshot", "SnapshotPosition",
		"Document", "MissingIdentifier", "PossibleDuplicate", "BookingRule", "Account", "AccountIdentifier", "Instrument",
		"Institution" };

	@Override
	protected void tearDown() throws Exception {
		try (Transaction tx = begin()) {
			for (String type : TYPES) {
				KBUtils.deleteAll(new ArrayList<>(Fin.all(type)));
			}
			tx.commit();
		}
		super.tearDown();
	}

	protected static Transaction begin() {
		return PersistencyLayer.getKnowledgeBase().beginTransaction();
	}

	/** Creates an account in a transaction of its own. */
	protected static TLObject account(String name, String accountType, String identifierKind, String identifier) {
		try (Transaction tx = begin()) {
			TLObject account = Fin.create("Account");
			account.tUpdateByName("name", name);
			account.tUpdateByName("accountType", Fin.classifier("AccountType", accountType));
			if (identifierKind != null) {
				TLObject id = Fin.create("AccountIdentifier");
				id.tUpdateByName("kind", Fin.classifier("IdentifierKind", identifierKind));
				id.tUpdateByName("value", identifier);
				account.tUpdateByName("identifiers", List.of(id));
			}
			tx.commit();
			return account;
		}
	}

	/** The document a posting was booked from: the one of its first source. */
	protected static TLObject sourceDocument(TLObject posting) {
		return PostingSources.firstDocument(posting);
	}

	/** The position of the line of a posting in the document it was booked from. */
	protected static int sourceLine(TLObject posting) {
		return PostingSources.firstLine(posting).intValue();
	}

	/** The row key of a posting in the document it was booked from, <code>null</code> if it has none. */
	protected static String sourceKey(TLObject posting) {
		TLObject source = PostingSources.first(posting);
		return source == null ? null : (String) source.tValueByName("lineHash");
	}

	/** The documents stating a posting, in the order they were recorded. */
	protected static List<TLObject> sourceDocuments(TLObject posting) {
		return PostingSources.of(posting).stream().map(s -> (TLObject) s.tValueByName("document")).toList();
	}

	protected static List<TLObject> postings(TLObject transaction) {
		return new ArrayList<>(Fin.list(transaction, "postings"));
	}

	protected static String status(TLObject object, String attribute) {
		Object value = object.tValueByName(attribute);
		return value == null ? null : ((TLClassifier) value).getName();
	}

	protected static double number(TLObject object, String attribute) {
		return ((Number) object.tValueByName(attribute)).doubleValue();
	}

	protected static Test suite(Class<? extends AbstractFinanzenTest> test) {
		return KBSetup.getSingleKBTest(test, ServiceTestSetup.createStarterFactoryForModules(
			SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE));
	}
}
