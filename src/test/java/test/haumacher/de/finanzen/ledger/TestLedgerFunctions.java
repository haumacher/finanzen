/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.ledger;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import junit.framework.Test;

import test.com.top_logic.basic.module.ServiceTestSetup;
import test.com.top_logic.knowledge.KBSetup;
import test.haumacher.de.finanzen.AbstractFinanzenTest;

import com.top_logic.basic.config.ConfigurationException;
import com.top_logic.knowledge.gui.WrapperResourceProvider;
import com.top_logic.knowledge.service.PersistencyLayer;
import com.top_logic.knowledge.service.Transaction;
import com.top_logic.layout.provider.LabelProviderService;
import com.top_logic.model.TLModel;
import com.top_logic.model.TLObject;
import com.top_logic.model.search.expr.config.ExprFormat;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.model.search.expr.query.QueryExecutor;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.importer.Fin;
import haumacher.de.finanzen.ledger.Accounts;
import haumacher.de.finanzen.ledger.LedgerFunctions;
import haumacher.de.finanzen.ledger.Positions;

/**
 * Test of what is displayed of accounts, depots and positions without being stored
 * ({@link Accounts}, {@link Positions}), also as the TL-Script functions {@link LedgerFunctions},
 * as the computed attributes and as the labels of the model. All data is invented.
 *
 * <p>
 * The test starts the knowledge base and the model service, which takes some seconds.
 * </p>
 */
@SuppressWarnings("javadoc")
public class TestLedgerFunctions extends AbstractFinanzenTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 6, 15);

	private TLObject _cash;

	private TLObject _depot;

	private TLObject _etf;

	private TLObject _bond;

	@Override
	protected void setUp() throws Exception {
		super.setUp();
		_cash = account("Giro", "Asset", "IBAN", IBAN);
		_depot = account("Depot", "Asset", "DepotNumber", DEPOT);
		_etf = instrument("Test ETF Welt", "DE000TEST001");
		_bond = instrument("Test Anleihe", "DE000TEST002");
	}

	// Building the books.

	private static TLObject instrument(String name, String isin) {
		try (Transaction tx = begin()) {
			TLObject instrument = Fin.create("Instrument");
			instrument.tUpdateByName("name", name);
			instrument.tUpdateByName("isin", isin);
			tx.commit();
			return instrument;
		}
	}

	private static TLObject institution(String name) {
		try (Transaction tx = begin()) {
			TLObject institution = Fin.create("Institution");
			institution.tUpdateByName("name", name);
			tx.commit();
			return institution;
		}
	}

	private static void set(TLObject object, String attribute, Object value) {
		try (Transaction tx = begin()) {
			object.tUpdateByName(attribute, value);
			tx.commit();
		}
	}

	private static TLObject position(TLObject depot, TLObject instrument) {
		TLObject account = account((String) instrument.tValueByName("name"), "Asset", null, null);
		set(account, "parent", depot);
		set(account, "instrument", instrument);
		return account;
	}

	private static TLObject identifier(String kind, String value, LocalDate from, LocalDate until) {
		TLObject id = Fin.create("AccountIdentifier");
		id.tUpdateByName("kind", Fin.classifier("IdentifierKind", kind));
		id.tUpdateByName("value", value);
		id.tUpdateByName("validFrom", Fin.date(from));
		id.tUpdateByName("validUntil", Fin.date(until));
		return id;
	}

	private static TLObject accountWith(String name, Object[]... identifiers) {
		try (Transaction tx = begin()) {
			TLObject account = Fin.create("Account");
			account.tUpdateByName("name", name);
			account.tUpdateByName("accountType", Fin.classifier("AccountType", "Asset"));
			List<TLObject> ids = new ArrayList<>();
			for (Object[] id : identifiers) {
				ids.add(identifier((String) id[0], (String) id[1], (LocalDate) id[2], (LocalDate) id[3]));
			}
			account.tUpdateByName("identifiers", ids);
			tx.commit();
			return account;
		}
	}

	private static Object[] id(String kind, String value) {
		return new Object[] { kind, value, null, null };
	}

	private static Object[] id(String kind, String value, LocalDate from, LocalDate until) {
		return new Object[] { kind, value, from, until };
	}

	private static TLObject posting(TLObject account, double amount, double value) {
		TLObject posting = Fin.create("Posting");
		posting.tUpdateByName("account", account);
		posting.tUpdateByName("amount", Double.valueOf(amount));
		posting.tUpdateByName("value", Double.valueOf(value));
		return posting;
	}

	/** Buys (or, with a negative quantity, sells) shares for the given value, paid from the bank account. */
	private TLObject buy(TLObject position, LocalDate day, double quantity, double value) {
		try (Transaction tx = begin()) {
			TLObject transaction = Fin.create("Transaction");
			transaction.tUpdateByName("executedAt", Fin.date(day));
			transaction.tUpdateByName("description", "Kauf Test");
			transaction.tUpdateByName("postings", List.of(posting(position, quantity, value), posting(_cash, -value, -value)));
			tx.commit();
			return transaction;
		}
	}

	/** A snapshot of the account with one position per pair of instrument and quantity. */
	private static TLObject snapshot(TLObject account, LocalDate day, Double totalValue, Object... positions) {
		try (Transaction tx = begin()) {
			TLObject document = Fin.create("Document");
			document.tUpdateByName("fileName", "snapshot-" + account.tValueByName("name") + "-" + day + ".pdf");
			document.tUpdateByName("uploadedAt", new java.util.Date());
			document.tUpdateByName("contentHash", account.tValueByName("name") + "-" + day);
			document.tUpdateByName("category", Fin.classifier("DocumentCategory", "Source"));
			document.tUpdateByName("parseStatus", Fin.classifier("ParseStatus", "Parsed"));

			TLObject snapshot = Fin.create("Snapshot");
			snapshot.tUpdateByName("account", account);
			snapshot.tUpdateByName("snapshotDate", Fin.date(day));
			snapshot.tUpdateByName("totalValue", totalValue);
			snapshot.tUpdateByName("sourceDocument", document);
			List<TLObject> rows = new ArrayList<>();
			for (int n = 0; n < positions.length; n += 2) {
				double quantity = ((Number) positions[n + 1]).doubleValue();
				TLObject row = Fin.create("SnapshotPosition");
				row.tUpdateByName("instrument", positions[n]);
				row.tUpdateByName("quantity", Double.valueOf(quantity));
				row.tUpdateByName("price", Double.valueOf(100));
				row.tUpdateByName("value", Double.valueOf(quantity * 100));
				rows.add(row);
			}
			snapshot.tUpdateByName("positions", rows);
			tx.commit();
			return snapshot;
		}
	}

	private static LocalDate day(int month, int day) {
		return LocalDate.of(2026, month, day);
	}

	private static Object script(String script, Object... args) {
		TLModel model = ModelService.getApplicationModel();
		try {
			return QueryExecutor.compile(PersistencyLayer.getKnowledgeBase(), model,
				SearchBuilder.toSearchExpression(model, ExprFormat.INSTANCE.getValue("test", script))).execute(args);
		} catch (ConfigurationException ex) {
			throw new AssertionError(ex);
		}
	}

	private static void assertNumber(double expected, Object actual) {
		assertNotNull(actual);
		assertEquals(expected, ((Number) actual).doubleValue(), 0.0000001);
	}

	// Positions: quantity and booked value.

	public void testQuantityAndBookedValue() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200.50);
		buy(position, day(2, 10), 2.5, 260.25);
		buy(position, day(3, 10), -4, -410);

		assertNumber(10.5, Positions.quantity(position));
		assertNumber(1050.75, Positions.bookedValue(position));
		assertNumber(10.5, script("p -> finLedgerQuantity($p)", position));
		assertNumber(1050.75, script("p -> finLedgerBookedValue($p)", position));
		assertNull("No snapshot covers the position.", Positions.referenceSnapshot(position));
		assertNull(Positions.snapshotQuantity(position));
		assertNull(Positions.difference(position));
		assertNull(script("p -> finLedgerDifference($p)", position));
	}

	public void testFractionsDoNotLeaveNoise() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 0.1, 10);
		buy(position, day(1, 11), 0.2, 20);
		buy(position, day(1, 12), -0.3, -30);

		assertEquals("0.0", String.valueOf(Positions.quantity(position)));
		assertFalse("Sold completely and named by no snapshot.", Positions.isHeld(position));
	}

	// Positions: the reference snapshot.

	public void testDifferenceAgainstWholeDepotSnapshot() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200);
		TLObject snapshot = snapshot(_depot, day(1, 31), Double.valueOf(1000), _etf, 10);

		assertEquals(snapshot, Positions.referenceSnapshot(position));
		assertNumber(10, Positions.snapshotQuantity(position));
		assertNumber(2, Positions.difference(position));
		assertNumber(100, Positions.snapshotPrice(position));
		assertNumber(1000, Positions.snapshotValue(position));
		assertEquals(snapshot, script("p -> finLedgerReferenceSnapshot($p)", position));
		assertNumber(2, script("p -> finLedgerDifference($p)", position));
	}

	public void testReconciledPositionHasDifferenceZero() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200);
		buy(position, day(1, 20), 2.5, 250);
		snapshot(_depot, day(1, 31), null, _etf, 14.5);

		assertEquals("0.0", String.valueOf(Positions.difference(position)));
	}

	public void testDifferenceAgainstPositionSnapshot() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200);
		TLObject snapshot = snapshot(position, day(1, 31), null, _etf, 12.5);

		assertEquals(snapshot, Positions.referenceSnapshot(position));
		assertNumber(12.5, Positions.snapshotQuantity(position));
		assertNumber(-0.5, Positions.difference(position));
	}

	public void testNewerSnapshotWins() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200);
		TLObject whole = snapshot(_depot, day(1, 31), null, _etf, 11);
		TLObject own = snapshot(position, day(2, 28), null, _etf, 12);
		assertEquals("The snapshot of the position is newer.", own, Positions.referenceSnapshot(position));
		assertNumber(0, Positions.difference(position));

		TLObject newerWhole = snapshot(_depot, day(3, 31), null, _etf, 9);
		assertEquals("The snapshot of the depot is newer.", newerWhole, Positions.referenceSnapshot(position));
		assertNumber(3, Positions.difference(position));
		assertNotSame(whole, Positions.referenceSnapshot(position));

		TLObject sameDay = snapshot(position, day(3, 31), null, _etf, 12);
		assertEquals("At the same day, the snapshot of the position wins.", sameDay, Positions.referenceSnapshot(position));
	}

	public void testWholeDepotSnapshotNotListingThePosition() {
		TLObject position = position(_depot, _etf);
		TLObject other = position(_depot, _bond);
		buy(position, day(1, 10), 12, 1200);
		buy(other, day(1, 10), 3, 300);
		TLObject snapshot = snapshot(_depot, day(1, 31), null, _bond, 3);

		assertEquals(snapshot, Positions.referenceSnapshot(position));
		assertNumber(0, Positions.snapshotQuantity(position));
		assertNumber(12, Positions.difference(position));
		assertNull(Positions.snapshotPrice(position));
		assertNull(Positions.snapshotValue(position));
		assertNumber(0, Positions.difference(other));
	}

	public void testDepotSnapshotWithoutPositionsSaysNothingAboutAPosition() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200);
		TLObject valueOnly = snapshot(_depot, day(1, 31), Double.valueOf(1234.56));

		assertNull(Positions.referenceSnapshot(position));
		assertNull(Positions.difference(position));
		assertEquals("The newest snapshot of the depot states its value.", valueOnly, Positions.newestSnapshot(_depot));
		assertEquals(valueOnly, script("d -> finLedgerNewestSnapshot($d)", _depot));
	}

	public void testPostingsAfterTheSnapshotDay() {
		TLObject position = position(_depot, _etf);
		buy(position, day(1, 10), 12, 1200);
		buy(position, day(1, 31), 1, 100);
		buy(position, day(2, 1), 2.5, 250);
		snapshot(_depot, day(1, 31), null, _etf, 13);

		assertNumber(0, Positions.difference(position));
		assertNumber(15.5, Positions.quantity(position));
		assertNumber(1550, Positions.bookedValue(position));
	}

	public void testTwoDepotsHoldingTheSameInstrument() {
		TLObject second = account("Depot 2", "Asset", "DepotNumber", "9988776655");
		TLObject first = position(_depot, _etf);
		TLObject other = position(second, _etf);
		buy(first, day(1, 10), 12, 1200);
		buy(other, day(1, 10), 2.5, 250);
		TLObject snapshot = snapshot(second, day(1, 31), null, _etf, 2);

		assertNumber(12, Positions.quantity(first));
		assertNumber(2.5, Positions.quantity(other));
		assertNull("The snapshot of the other depot does not cover the position.", Positions.referenceSnapshot(first));
		assertEquals(snapshot, Positions.referenceSnapshot(other));
		assertNumber(0.5, Positions.difference(other));
		assertEquals(List.of(first), Positions.positions(_depot, false));
		assertEquals(List.of(other), Positions.positions(second, false));
		assertEquals(List.of(_depot, second), Positions.depots());
		assertEquals(List.of(_depot, second), script("finLedgerDepots()"));
		assertEquals(DEPOT, Positions.depotNumber(_depot));
		assertEquals("9988776655", script("d -> finLedgerDepotNumber($d)", second));
		assertNull("A bank account is no depot.", Positions.depotNumber(_cash));
	}

	public void testPositionsOfADepot() {
		TLObject held = position(_depot, _etf);
		TLObject sold = position(_depot, _bond);
		TLObject fees = account("Depotgebühren", "Asset", null, null);
		set(fees, "parent", _depot);
		buy(held, day(1, 10), 12, 1200);
		buy(sold, day(1, 10), 3, 300);
		buy(sold, day(1, 20), -3, -320);

		assertEquals("A sub-account without instrument is no position.", List.of(sold, held),
			Positions.positions(_depot, true));
		assertEquals(List.of(held), Positions.positions(_depot, false));
		assertEquals(List.of(held), script("d -> finLedgerPositions($d, false)", _depot));
		assertEquals(List.of(sold, held), script("d -> finLedgerPositions($d, true)", _depot));
		assertNumber(1180, Positions.depotBookedValue(_depot));
		assertNumber(1180, script("d -> finLedgerDepotBookedValue($d)", _depot));

		snapshot(_depot, day(1, 15), null, _etf, 12, _bond, 3);
		assertEquals("A position the reference snapshot lists is shown.", List.of(sold, held),
			Positions.positions(_depot, false));
	}

	// Accounts: institution, main identifier, label.

	public void testInstitutionInheritedFromTheAncestor() {
		TLObject bank = institution("Testbank");
		TLObject other = institution("Andere Bank");
		TLObject position = position(_depot, _etf);
		TLObject below = account("Unterkonto", "Asset", null, null);
		set(below, "parent", position);

		assertNull(Accounts.institution(position));
		assertNull(position.tValueByName("effectiveInstitution"));

		set(_depot, "institution", bank);
		assertEquals(bank, Accounts.institution(_depot));
		assertEquals(bank, Accounts.institution(position));
		assertEquals(bank, Accounts.institution(below));
		assertEquals("The computed attribute of the model.", bank, below.tValueByName("effectiveInstitution"));
		assertEquals(bank, script("a -> finLedgerInstitution($a)", position));
		assertNull("Only the stored value is the account's own.", position.tValueByName("institution"));
		assertNull(Accounts.institution(_cash));

		set(position, "institution", other);
		assertEquals("The nearest account wins.", other, Accounts.institution(below));
		assertEquals(bank, Accounts.institution(_depot));
	}

	public void testMainIdentifierPrecedence() {
		TLObject all = accountWith("Alle", id("Category", "fee"), id("DepotNumber", "5550001111"),
			id("AccountNumber", "5550002222"), id("IBAN", IBAN));
		assertEquals(IBAN, Accounts.mainIdentifier(all, TODAY));
		assertEquals("The computed attribute of the model.", IBAN, all.tValueByName("mainIdentifier"));
		assertEquals(IBAN, script("a -> finLedgerMainIdentifier($a)", all));

		TLObject numbers = accountWith("Nummern", id("DepotNumber", "5550001111"), id("AccountNumber", "5550002222"));
		assertEquals("5550002222", Accounts.mainIdentifier(numbers, TODAY));

		assertEquals(DEPOT, Accounts.mainIdentifier(_depot, TODAY));

		TLObject category = accountWith("Gebühren", id("Category", "fee"));
		assertNull("A category key is never shown.", Accounts.mainIdentifier(category, TODAY));
		assertNull(Accounts.mainIdentifier(accountWith("Ohne"), TODAY));
	}

	public void testMainIdentifierValidity() {
		TLObject changed = accountWith("Gewechselt",
			id("IBAN", "DE00 0000 0000 0000 0000 01", null, day(3, 31)),
			id("IBAN", "DE00 0000 0000 0000 0000 02", day(4, 1), null));
		assertEquals("DE00 0000 0000 0000 0000 02", Accounts.mainIdentifier(changed, TODAY));
		assertEquals("DE00 0000 0000 0000 0000 01", Accounts.mainIdentifier(changed, day(3, 31)));
		assertEquals("Both days of the validity are included.", "DE00 0000 0000 0000 0000 02",
			Accounts.mainIdentifier(changed, day(4, 1)));

		TLObject expiredIban = accountWith("Abgelaufen", id("IBAN", IBAN, null, day(3, 31)),
			id("AccountNumber", "5550002222"));
		assertEquals("A valid account number before an expired IBAN.", "5550002222",
			Accounts.mainIdentifier(expiredIban, TODAY));

		TLObject closed = accountWith("Geschlossen",
			id("AccountNumber", "5550002222", null, day(5, 31)),
			id("IBAN", "DE00 0000 0000 0000 0000 01", null, day(1, 31)),
			id("IBAN", "DE00 0000 0000 0000 0000 02", day(2, 1), day(3, 31)));
		assertEquals("Nothing valid today: the IBAN that was valid last.", "DE00 0000 0000 0000 0000 02",
			Accounts.mainIdentifier(closed, TODAY));
	}

	public void testAccountLabel() {
		TLObject plain = account("Bargeld", "Asset", null, null);
		assertEquals("Bargeld", Accounts.label(plain, TODAY));
		assertEquals("Giro (…5678)", Accounts.label(_cash, TODAY));

		TLObject bank = institution("Testbank");
		set(plain, "institution", bank);
		assertEquals("Bargeld (Testbank)", Accounts.label(plain, TODAY));

		set(_cash, "institution", bank);
		assertEquals("Giro (Testbank, …5678)", Accounts.label(_cash, TODAY));
		assertEquals("Giro (Testbank, …5678)", script("a -> finLedgerAccountLabel($a)", _cash));
		assertEquals("The label annotated in the model.", "Giro (Testbank, …5678)",
			WrapperResourceProvider.INSTANCE.getLabel(_cash));
		assertEquals("Giro (Testbank, …5678)", script("a -> $a.label()", _cash));

		TLObject category = accountWith("Gebühren", id("Category", "fee"));
		assertEquals("Gebühren", Accounts.label(category, TODAY));

		TLObject shortNumber = account("Kasse", "Asset", "AccountNumber", "123");
		assertEquals("Kasse (123)", Accounts.label(shortNumber, TODAY));
	}

	public void testLabelOfAPositionNamesItsDepot() {
		TLObject second = account("Depot 2", "Asset", "DepotNumber", "9988776655");
		TLObject first = position(_depot, _etf);
		TLObject other = position(second, _etf);
		set(_depot, "institution", institution("Testbank"));

		assertEquals("Test ETF Welt (Testbank, …7890)", Accounts.label(first, TODAY));
		assertEquals("Test ETF Welt (…6655)", Accounts.label(other, TODAY));
		assertNull("The main identifier is the account's own.", Accounts.mainIdentifier(first, TODAY));
	}

	public void testMask() {
		assertEquals("…5678", Accounts.mask(IBAN));
		assertEquals("1234", Accounts.mask("1234"));
		assertEquals("…2345", Accounts.mask("12345"));
	}

	// Labels of transactions, snapshots and postings.

	public void testLabelsOfTransactionSnapshotAndPosting() {
		TLObject position = position(_depot, _etf);
		TLObject transaction = buy(position, day(1, 10), 2.5, 1234.5);
		TLObject snapshot = snapshot(_depot, day(1, 31), null, _etf, 2.5);
		List<TLObject> postings = postings(transaction);

		assertEquals("10.01.2026 Kauf Test", Accounts.transactionLabel(transaction, Locale.GERMAN));
		assertEquals("Jan 10, 2026 Kauf Test", Accounts.transactionLabel(transaction, Locale.ENGLISH));
		assertEquals("Depot, 31.01.2026", Accounts.snapshotLabel(snapshot, Locale.GERMAN));
		assertEquals("Shares with the decimals they have.", "Test ETF Welt: 2,5",
			Accounts.postingLabel(postings.get(0), Locale.GERMAN));
		assertEquals("Giro: -1.234,50", Accounts.postingLabel(postings.get(1), Locale.GERMAN));
		assertEquals("Giro: -1,234.50", Accounts.postingLabel(postings.get(1), Locale.ENGLISH));

		set(transaction, "description", null);
		assertEquals("10.01.2026", Accounts.transactionLabel(transaction, Locale.GERMAN));

		// The labels annotated in the model, in the language of the test session.
		List<String> expected = Arrays.asList(Accounts.transactionLabel(transaction, Locale.GERMAN),
			Accounts.transactionLabel(transaction, Locale.ENGLISH));
		assertTrue(expected.contains(WrapperResourceProvider.INSTANCE.getLabel(transaction)));
		assertTrue(WrapperResourceProvider.INSTANCE.getLabel(snapshot).startsWith("Depot, "));
		assertTrue(WrapperResourceProvider.INSTANCE.getLabel(postings.get(0)).startsWith("Test ETF Welt: 2"));
	}

	public static Test suite() {
		// The label provider service resolves the labels annotated in the model.
		return KBSetup.getSingleKBTest(TestLedgerFunctions.class, ServiceTestSetup.createStarterFactoryForModules(
			SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE, LabelProviderService.Module.INSTANCE));
	}
}
