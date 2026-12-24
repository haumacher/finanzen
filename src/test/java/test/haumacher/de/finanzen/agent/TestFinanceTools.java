/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.agent;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import junit.framework.Test;

import test.com.top_logic.basic.module.ServiceTestSetup;
import test.com.top_logic.knowledge.KBSetup;
import test.haumacher.de.finanzen.AbstractFinanzenTest;
import test.haumacher.de.finanzen.parser.ArtificialIbanAccountCsv;

import com.top_logic.ai.core.agent.AgentPolicyService;
import com.top_logic.ai.core.agent.AgentRuntimeService;
import com.top_logic.ai.core.agent.AgentApplicationService;
import com.top_logic.ai.core.agent.ToolContext;
import com.top_logic.ai.core.agent.TopLogicAgentDefinitions;
import com.top_logic.ai.core.execution.model.AgentFile;
import com.top_logic.ai.core.security.AiToolAccessService;
import com.top_logic.ai.core.security.CredentialScope;
import com.top_logic.ai.tool.api.AnnotatedTools;
import com.top_logic.ai.tool.api.Tool;
import com.top_logic.ai.tool.api.ToolMode;
import com.top_logic.ai.tool.api.ToolResult;
import com.top_logic.base.security.device.TLSecurityDeviceManager;
import com.top_logic.base.services.InitialGroupManager;
import com.top_logic.base.services.InitialRolesManager;
import com.top_logic.basic.io.binary.BinaryDataFactory;
import com.top_logic.basic.json.JSON;
import com.top_logic.basic.thread.ThreadContext;
import com.top_logic.basic.util.ResKey;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.tool.boundsec.wrap.Group;
import com.top_logic.knowledge.wrap.person.Person;
import com.top_logic.knowledge.wrap.person.PersonManager;
import com.top_logic.layout.provider.LabelProviderService;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.model.security.SecurityConfigurationService;
import com.top_logic.tool.boundsec.manager.AccessManager;
import com.top_logic.util.TLContextManager;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.agent.FinanceTools;
import haumacher.de.finanzen.importer.DocumentImporter;
import haumacher.de.finanzen.importer.Fin;

/**
 * The tools of an external agent, called as the MCP endpoint calls them: by name with JSON
 * arguments, objects named by the identifiers earlier answers gave, as a normal account with the
 * access checks on. All data is invented. The test starts the security services beside the knowledge
 * base, which takes some seconds.
 */
@SuppressWarnings("javadoc")
public class TestFinanceTools extends AbstractFinanzenTest {

	private final Map<String, Tool> _tools = new HashMap<>();

	private Person _user;

	private Person _stranger;

	private TLObject _groceries;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		for (Tool tool : AnnotatedTools.from(new FinanceTools())) {
			_tools.put(tool.name(), tool);
		}
		try (Transaction tx = begin()) {
			_user = person("agentUser");
			Group users = Group.getGroupByName(PersistencyLayer.getKnowledgeBase(), "user");
			if (!users.getMembers().contains(_user)) {
				users.addMember(_user);
			}
			_stranger = person("agentStranger");
			tx.commit();
		}
		// A new account joins the group "user" by itself.
		try (Transaction tx = begin()) {
			Group users = Group.getGroupByName(PersistencyLayer.getKnowledgeBase(), "user");
			users.removeMember(_stranger);
			tx.commit();
		}
		assertFalse(Group.getGroupByName(PersistencyLayer.getKnowledgeBase(), "user").getMembers().contains(_stranger));
		_groceries = account("Lebensmittel", "Expense", null, null);
	}

	@Override
	protected void tearDown() throws Exception {
		super.tearDown();
		try (Transaction tx = begin()) {
			_user.tDelete();
			_stranger.tDelete();
			tx.commit();
		}
	}

	private static Person person(String name) {
		return Person.create(PersistencyLayer.getKnowledgeBase(), name,
			TLSecurityDeviceManager.getInstance().getAuthenticationDevice("dbSecurity"));
	}

	/** Calls a tool as the MCP endpoint does: a writing one in a transaction committed after it. */
	private ToolResult call(Person person, String name, Map<String, Object> arguments) {
		Tool tool = _tools.get(name);
		assertNotNull(name, tool);
		return as(person, () -> {
			ToolContext context = ToolContext.forBackgroundRun(person, CredentialScope.UNRESTRICTED);
			try {
				boolean writes = tool.mode(arguments).writesApplicationState();
				if (writes) {
					context.transaction().begin();
				}
				ToolResult result = tool.execute(arguments, context);
				if (writes) {
					context.transaction().commit(ResKey.text("test"));
				}
				return result;
			} catch (RuntimeException ex) {
				throw ex;
			} catch (Exception ex) {
				throw new RuntimeException(ex);
			} finally {
				context.transaction().close();
			}
		});
	}

	private static <T> T as(Person person, Supplier<T> computation) {
		List<T> result = new ArrayList<>();
		ThreadContext.withSecurityChecks(true,
			() -> result.add(TLContextManager.inPersonContext(person, computation::get)));
		return result.get(0);
	}

	private Map<?, ?> ok(String name, Map<String, Object> arguments) {
		ToolResult result = call(_user, name, arguments);
		assertFalse(result.text(), result.failed());
		String text = result.text();
		try {
			return (Map<?, ?>) JSON.fromString(text.substring(text.indexOf('{'), text.lastIndexOf('}') + 1));
		} catch (JSON.ParseException ex) {
			throw new AssertionError(text, ex);
		}
	}

	private String refused(Person person, String name, Map<String, Object> arguments) {
		ToolResult result = call(person, name, arguments);
		assertTrue(result.text(), result.failed());
		return result.text();
	}

	private static List<?> list(Map<?, ?> answer, String key) {
		return answer.get(key) == null ? List.of() : (List<?>) answer.get(key);
	}

	private static String id(Object entry) {
		return (String) ((Map<?, ?>) entry).get("id");
	}

	private TLObject upload() {
		return as(_user, () -> new DocumentImporter().upload("export.csv", "text/csv",
			ArtificialIbanAccountCsv.EXPORT.toBytes()));
	}

	public void testModes() {
		assertEquals(15, _tools.size());
		for (Tool tool : _tools.values()) {
			boolean reads = List.of("inbox", "accounts", "ledger", "document").contains(tool.name());
			assertEquals(tool.name(), reads, tool.mode() == ToolMode.READ);
			assertEquals(tool.name(), reads ? "data.read" : "data.write", tool.group());
		}
	}

	/** From a document without account to a categorized line and back. */
	public void testImportAndCategorize() {
		upload();

		Map<?, ?> inbox = ok("inbox", Map.of());
		assertEquals(1, list(inbox, "documents").size());
		assertEquals(0, list(inbox, "openLines").size());
		String document = id(list(inbox, "documents").get(0));

		Map<?, ?> details = ok("document", Map.of("document", document));
		assertEquals(1, list(details, "missingIdentifiers").size());

		Map<?, ?> imported = ok("createDocumentAccounts", Map.of("document", document));
		assertEquals(String.valueOf(imported), "Parsed", imported.get("status"));
		assertEquals(0, list(imported, "missingIdentifiers").size());

		// Paging: every line once, the total on each page.
		Map<?, ?> first = ok("inbox", Map.of("limit", 2));
		assertEquals(0, list(first, "documents").size());
		assertEquals(2, list(first, "openLines").size());
		int total = ((Number) first.get("total")).intValue();
		Map<?, ?> rest = ok("inbox", Map.of("offset", 2, "limit", 200));
		assertEquals(total - 2, list(rest, "openLines").size());

		Map<?, ?> found = ok("inbox", Map.of("text", "testmarkt"));
		assertEquals(1, found.get("total") instanceof Number n ? n.intValue() : -1);
		String line = id(list(found, "openLines").get(0));

		Map<?, ?> assigned = ok("assignCounterAccount", Map.of("transactions", List.of(line), "account",
			_groceries.tId().asString(), "remember", true));
		assertNotNull(assigned.get("rule"));
		assertEquals(1, Fin.all("BookingRule").size());
		Map<?, ?> transaction = (Map<?, ?>) list(assigned, "transactions").get(0);
		assertEquals("Balanced", transaction.get("balanceStatus"));
		assertEquals(total - 1, ((Number) ok("inbox", Map.of()).get("total")).intValue());

		// Balanced already: refused, nothing changed.
		assertTrue(refused(_user, "assignCounterAccount",
			Map.of("transactions", List.of(line), "account", _groceries.tId().asString())).length() > 0);

		// The ledger of the category closes with the amount; the list of accounts agrees.
		Map<?, ?> ledger = ok("ledger", Map.of("account", _groceries.tId().asString(), "period", "all"));
		assertEquals(1, list(ledger, "postings").size());
		Map<?, ?> row = (Map<?, ?>) list(ok("accounts", Map.of("type", "Expense")), "accounts").get(0);
		assertEquals(((Number) ledger.get("closingValue")).doubleValue(), ((Number) row.get("value")).doubleValue(), 0);
		assertTrue(((Number) row.get("value")).doubleValue() > 0);

		// Undone, the rule suggests the account, and the suggestion can be taken over.
		ok("undoAssignment", Map.of("transactions", List.of(line)));
		Map<?, ?> open = (Map<?, ?>) list(ok("inbox", Map.of("text", "testmarkt")), "openLines").get(0);
		assertEquals(_groceries.tId().asString(), id(((Map<?, ?>) open.get("suggestion")).get("account")));
		assertEquals(1, ((Number) ok("applySuggestions", Map.of("transactions", List.of(line))).get("changed")).intValue());

		// Importing again books nothing twice and keeps the assignment.
		ok("importAgain", Map.of("documents", List.of(document)));
		assertEquals(total - 1, ((Number) ok("inbox", Map.of()).get("total")).intValue());
	}

	/** An account outside of the group "user" changes nothing, whatever the credential admits. */
	public void testNoRights() {
		TLObject document = upload();
		ToolResult result;
		try {
			result = call(_stranger, "createDocumentAccounts", Map.of("document", document.tId().asString()));
			assertTrue(result.text(), result.failed());
		} catch (RuntimeException ex) {
			// The identifier is not resolved for an account that may not read the object.
		}
		String file = agentFile(_stranger, "export.csv", ArtificialIbanAccountCsv.EXPORT.toBytes());
		assertTrue(refused(_stranger, "importDocument", Map.of("file", file)).contains("Permission denied"));
		assertEquals(1, Fin.all("Account").size());
	}

	public void testWrongArguments() {
		TLObject document = upload();
		String id = document.tId().asString();
		refused(_user, "ledger", Map.of("account", id));
		refused(_user, "ledger", Map.of("account", _groceries.tId().asString(), "period", "yesterday"));
		refused(_user, "accounts", Map.of("type", "Nothing"));
		refused(_user, "applySuggestions", Map.of("transactions", List.of()));
		refused(_user, "applySuggestions", Map.of("transactions", List.of(id)));
		refused(_user, "acceptReceipt", Map.of("document", id));
		refused(_user, "importDocument", Map.of("file", agentFile(_user, "empty.csv", new byte[0])));
		assertEquals(1, Fin.all("Document").size());
	}

	/** The file a client uploaded is imported once, into the given account, and belongs to its owner only. */
	public void testImportDocument() {
		byte[] content = ArtificialIbanAccountCsv.EXPORT.toBytes();
		String file = agentFile(_user, "export.csv", content);

		Map<?, ?> first = ok("importDocument", Map.of("file", file));
		assertEquals(Boolean.FALSE, first.get("alreadyKnown"));
		Map<?, ?> document = (Map<?, ?>) first.get("document");
		assertEquals(1, list(document, "missingIdentifiers").size());
		TLObject stored = Fin.all("Document").iterator().next();
		assertEquals("export.csv", stored.tValueByName("fileName"));
		assertEquals("text/csv", stored.tValueByName("mimeType"));

		// The same content under another name is the same document.
		Map<?, ?> second = ok("importDocument", Map.of("file", agentFile(_user, "copy.csv", content)));
		assertEquals(Boolean.TRUE, second.get("alreadyKnown"));
		assertEquals(document.get("id"), id(second.get("document")));
		assertEquals(1, Fin.all("Document").size());

		// The file of another account does not exist for this one.
		String foreign = agentFile(_stranger, "other.csv", "a;b".getBytes(StandardCharsets.UTF_8));
		try {
			ToolResult result = call(_user, "importDocument", Map.of("file", foreign));
			assertTrue(result.text(), result.failed());
		} catch (RuntimeException ex) {
			// The identifier is not resolved.
		}
		assertEquals(1, Fin.all("Document").size());
	}

	/** A file as the upload address of the endpoint stores it; its identifier. */
	private String agentFile(Person owner, String name, byte[] content) {
		String type = name.endsWith(".csv") ? "text/csv" : "application/pdf";
		try (Transaction tx = begin()) {
			AgentFile file =
				AgentFile.create(owner, name, BinaryDataFactory.createBinaryData(content, type, name), null);
			tx.commit();
			return file.tId().asString();
		}
	}

	public static Test suite() {
		return KBSetup.getSingleKBTest(TestFinanceTools.class, ServiceTestSetup.createStarterFactoryForModules(
			SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE, PersonManager.Module.INSTANCE,
			LabelProviderService.Module.INSTANCE, TLSecurityDeviceManager.Module.INSTANCE,
			InitialRolesManager.Module.INSTANCE, InitialGroupManager.Module.INSTANCE, AccessManager.Module.INSTANCE,
			SecurityConfigurationService.Module.INSTANCE, AiToolAccessService.Module.INSTANCE,
			TopLogicAgentDefinitions.Module.INSTANCE, AgentApplicationService.Module.INSTANCE,
			AgentPolicyService.Module.INSTANCE, AgentRuntimeService.Module.INSTANCE));
	}
}
