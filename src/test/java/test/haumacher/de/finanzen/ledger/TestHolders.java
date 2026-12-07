/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.util.ArrayList;
import java.util.List;

import junit.framework.Test;

import test.haumacher.de.finanzen.AbstractFinanzenTest;

import test.com.top_logic.basic.module.ServiceTestSetup;
import test.com.top_logic.knowledge.KBSetup;

import com.top_logic.base.security.device.interfaces.AuthenticationDevice;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.knowledge.wrap.person.Person;
import com.top_logic.knowledge.wrap.person.PersonManager;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Accounts;

/**
 * The holders of an account: its own, or else those of the nearest account above it that has some,
 * as rule and as computed attribute of the model. The users are invented.
 *
 * <p>
 * The test starts the knowledge base, the model service and the person manager, which takes some
 * seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestHolders extends AbstractFinanzenTest {

	private TLObject _giro;

	private TLObject _extra;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_giro = account("Giro", "Asset", null, null);
		_extra = account("Extra", "Asset", null, null);
	}

	private static void set(TLObject object, String attribute, Object value) {
		try (Transaction tx = begin()) {
			object.tUpdateByName(attribute, value);
			tx.commit();
		}
	}

	public void testHoldersAreInheritedFromTheNearestAccountAbove() {
		List<TLObject> persons = new ArrayList<>();
		try (Transaction tx = begin()) {
			for (String name : List.of("holder-a", "holder-b")) {
				persons.add(Person.create(PersistencyLayer.getKnowledgeBase(), name, (AuthenticationDevice) null));
			}
			tx.commit();
		}
		try {
			assertHoldersInherited(persons);
		} finally {
			try (Transaction tx = begin()) {
				for (TLObject account : Fin.all("Account")) {
					account.tUpdateByName("holders", List.of());
				}
				for (TLObject person : persons) {
					person.tDelete();
				}
				tx.commit();
			}
		}
	}

	private void assertHoldersInherited(List<TLObject> persons) {
		TLObject person = persons.get(0);
		TLObject child = account("Unterkonto", "Asset", null, null);
		TLObject grandchild = account("Position", "Asset", null, null);
		try (Transaction tx = begin()) {
			child.tUpdateByName("parent", _giro);
			grandchild.tUpdateByName("parent", child);
			tx.commit();
		}
		assertEquals(List.of(), Accounts.holders(grandchild));
		assertEquals(List.of(), new ArrayList<>(Fin.list(grandchild, "effectiveHolders")));

		set(_giro, "holders", List.of(person));
		assertEquals(List.of(person), Accounts.holders(_giro));
		assertEquals(List.of(person), Accounts.holders(grandchild));
		assertEquals("The computed attribute of the model.", List.of(person),
			new ArrayList<>(Fin.list(grandchild, "effectiveHolders")));
		assertEquals(List.of(), Accounts.holders(_extra));

		set(child, "holders", List.of(persons.get(1)));
		assertEquals("The nearest account with holders decides.", List.of(persons.get(1)),
			Accounts.holders(grandchild));
		assertEquals(List.of(person), Accounts.holders(_giro));
	}

	public static Test suite() {
		return KBSetup.getSingleKBTest(TestHolders.class, ServiceTestSetup.createStarterFactoryForModules(
			SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE, PersonManager.Module.INSTANCE));
	}
}
