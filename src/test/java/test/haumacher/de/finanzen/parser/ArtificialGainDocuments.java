/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.parser;

import static test.haumacher.de.finanzen.parser.ArtificialSettlementLayout.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The artificial documents of one depot with which the gains are tested through the import: two
 * buys, a sale that states its gain, a dividend, a second security that is bought and sold
 * completely, and a depot statement with a price. All values are invented.
 *
 * <p>
 * The numbers by hand, for the security <code>XX000GAIN019</code>:
 * </p>
 * <ul>
 * <li>10.01.2031: buy 10 @ 100,00 = 1.000,00, commission 5,00: a lot of 10 costing 1.005,00.</li>
 * <li>10.02.2031: buy 5 @ 120,00 = 600,00, commission 5,00: a lot of 5 costing 605,00.</li>
 * <li>10.03.2032: sale 8 @ 130,00 = 1.040,00, commission 6,00, taxes 50,00 + 2,75; proceeds
 * 1.034,00, cost 8 * 100,50 = 804,00, realized 230,00 - which is what the settlement states.</li>
 * <li>Left: 2 * 100,50 + 605,00 = 806,00 cost basis for 7 shares.</li>
 * <li>15.05.2032: dividend 7 * 1,00 = 7,00, taxes 1,75 + 0,09.</li>
 * <li>31.12.2032: statement with 7 shares @ 125,00 = 875,00: unrealized 69,00.</li>
 * </ul>
 * <p>
 * The security <code>XX000GAIN027</code>: 05.01.2031 buy 4 @ 50,00 = 200,00, 05.06.2031 sale 4 @
 * 60,00 = 240,00: realized 40,00, nothing held.
 * </p>
 * <p>
 * Depot, all time: cost basis 806,00, realized 270,00, unrealized 69,00, income 7,00, costs 16,00,
 * taxes 54,59, result 346,00. Year 2031: realized 40,00, costs 10,00, result 40,00. Year 2032:
 * realized 230,00, income 7,00, costs 6,00, taxes 54,59, result 237,00.
 * </p>
 */
@SuppressWarnings("javadoc")
public final class ArtificialGainDocuments {

	/** The ISIN of the security that stays in the depot. */
	public static final String HELD = "XX000GAIN019";

	/** The ISIN of the security that is sold completely. */
	public static final String CLOSED = "XX000GAIN027";

	private static final String NAME = "Artificial Gain Corp.";

	private ArtificialGainDocuments() {
		// Static functions only.
	}

	public static ArtificialSettlementLayout firstBuy() {
		return order("Kauf", "Stück", "10,00", "EUR", "100,00", "10.01.2031").security(HELD, "TEST02", NAME).eur("Kurswert", "1.000,00")
			.eur("Provision", "5,00").end("Endbetrag zu Ihren Lasten", "1.005,00", "12.01.2031");
	}

	public static ArtificialSettlementLayout secondBuy() {
		return order("Kauf", "Stück", "5,00", "EUR", "120,00", "10.02.2031").security(HELD, "TEST02", NAME).eur("Kurswert", "600,00")
			.eur("Provision", "5,00").end("Endbetrag zu Ihren Lasten", "605,00", "12.02.2031");
	}

	/**
	 * The sale of 8 shares.
	 *
	 * @param statedGain
	 *        The gain the settlement states as printed, <code>null</code> for none.
	 */
	public static ArtificialSettlementLayout sale(String statedGain) {
		ArtificialSettlementLayout layout = order("Verkauf", "Stück", "8,00", "EUR", "130,00", "10.03.2032")
			.security(HELD, "TEST02", NAME).eur("Kurswert", "1.040,00").eur("Provision", "6,00").eur("Kapitalertragsteuer", "50,00")
			.eur("Solidaritätszuschlag", "2,75").end("Endbetrag zu Ihren Gunsten", "981,25", "12.03.2032");
		return statedGain == null ? layout : layout.note("Veräußerungsgewinn EUR " + statedGain);
	}

	public static ArtificialSettlementLayout dividend() {
		return income("Dividendengutschrift", "7,00").security(HELD, "TEST02", NAME).row("Zins-/Dividendensatz", "EUR", "1,00")
			.row("Zahltag", "15.05.2032", null).eur("Brutto", "7,00").eur("Kapitalertragsteuer 25,00 %", "1,75")
			.eur("Solidaritätszuschlag 5,50 %", "0,09").end("Gesamtbetrag zu Ihren Gunsten", "5,16", "15.05.2032");
	}

	public static ArtificialSettlementLayout closedBuy() {
		return order("Kauf", "Stück", "4,00", "EUR", "50,00", "05.01.2031")
			.security(CLOSED, "TEST03", "Artificial Closed Corp.").eur("Kurswert", "200,00")
			.end("Endbetrag zu Ihren Lasten", "200,00", "07.01.2031");
	}

	public static ArtificialSettlementLayout closedSale() {
		return order("Verkauf", "Stück", "4,00", "EUR", "60,00", "05.06.2031")
			.security(CLOSED, "TEST03", "Artificial Closed Corp.").eur("Kurswert", "240,00")
			.end("Endbetrag zu Ihren Gunsten", "240,00", "07.06.2031");
	}

	/** The statement of the depot at 31.12.2032: 7 shares @ 125,00. */
	public static ArtificialDepotStatement statement() {
		return new ArtificialDepotStatement("08.01.2033", "31.12.2032", "1234567890",
			List.of("Erika Mustermann", "Max Mustermann"),
			List.of(new ArtificialDepotStatement.Position("7", List.of(NAME, "Reg.Shares (Test)"),
				HELD, "TEST02", "125,00 EUR", "875,00 EUR")),
			1, null, "1", "875,00 EUR");
	}

	/** All documents by file name, for the given depot and settlement account. */
	public static Map<String, byte[]> files(String depot, String iban) {
		Map<String, byte[]> files = new LinkedHashMap<>();
		files.put("gewinntest-1-kauf.pdf", firstBuy().accounts(depot, iban).toPdf());
		files.put("gewinntest-2-kauf.pdf", secondBuy().accounts(depot, iban).toPdf());
		files.put("gewinntest-3-verkauf.pdf", sale("230,00").accounts(depot, iban).toPdf());
		files.put("gewinntest-4-dividende.pdf", dividend().accounts(depot, iban).toPdf());
		files.put("gewinntest-5-kauf-b.pdf", closedBuy().accounts(depot, iban).toPdf());
		files.put("gewinntest-6-verkauf-b.pdf", closedSale().accounts(depot, iban).toPdf());
		ArtificialDepotStatement statement = statement();
		files.put("gewinntest-7-depotauszug.pdf",
			new ArtificialDepotStatement(statement.documentDate(), statement.statementDate(), depot, statement.holders(),
				statement.positions(), statement.firstPage(), statement.carryOver(), statement.count(), statement.total())
					.toPdf());
		return files;
	}

	/**
	 * Writes the documents into a directory, to upload them by hand.
	 *
	 * @param args
	 *        The directory, the depot number and the IBAN of the settlement account.
	 */
	public static void main(String[] args) throws IOException {
		Path directory = Path.of(args[0]);
		Files.createDirectories(directory);
		for (Map.Entry<String, byte[]> file : files(args[1], args[2]).entrySet()) {
			Files.write(directory.resolve(file.getKey()), file.getValue());
		}
	}
}
