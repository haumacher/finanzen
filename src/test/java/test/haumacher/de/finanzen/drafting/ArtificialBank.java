/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.drafting;

import test.haumacher.de.finanzen.parser.ArtificialPdf;

/**
 * Documents of a bank that does not exist, and scripts for them as a language model would write them.
 * All data is invented.
 */
@SuppressWarnings("javadoc")
final class ArtificialBank {

	static final String DEPOT = "5566778899";

	/** Reads {@link #holdings(String)}. */
	static final String HOLDINGS_SCRIPT = """
		// Depot statement of the bank.
		doc -> {
			page = $doc.finPage(0);
			title = $page.finAnchorPrefix("Vermögensübersicht zum");
			label = $page.finLabel(["Depotkonto"]);
			next = $page.finLabel(["Erstellt am"]);
			depot = $page.finRegion(left: $label.finRight() + 2, right: $next.finLeft() - 2,
				top: $label.finTop() - 3, bottom: $label.finBottom() + 3).finText();
			day = $page.finRegion(top: $title.finTop() - 3, bottom: $title.finBottom() + 3).finText().finDate();
			table = $doc.finPages().finRoleTable({"quantity": ["Anteile"], "security": ["Titel"], "price": [], "value": []});
			total = finRequire($table["total"], "the total").finAmount();
			positions = $table["rows"].map(row -> {
				isin = regex("[A-Z]{2}[A-Z0-9]{9}[0-9]").regexSearch($row["security"])[0].regexGroup();
				{
					"isin": $isin,
					"name": $row["security"].finLines().firstElement(),
					"quantity": $row["quantity"].finDecimal(),
					"price": $row["price"].finAmount()["amount"],
					"value": $row["value"].finAmount()["amount"]
				}
			});
			{
				"fields": {"depotId": $depot, "statementDate": $day},
				"snapshots": [{"account": {"depot": $depot}, "snapshotDate": $day, "totalValue": $total["amount"],
					"positions": $positions}],
				"checks": [finCheckNear("positions = total", "positions",
					round($positions.map(p -> $p["value"]).sum(), 2), "total", $total["amount"], 0.01)]
			}
		}
		""";

	/** Reads {@link #notice(String, String, String)}: the kind of the transaction depends on the title. */
	static final String NOTICE_SCRIPT = """
		doc -> {
			page = $doc.finPage(0);
			title = $page.finAnchorPrefix("Mitteilung: ");
			fields = $page.finRegion(top: $title.finBottom()).finText().finFields(["Depotkonto", "ISIN", "Anteile", "Tag"]);
			quantity = $fields["Anteile"].finDecimal();
			split = $title.finLeft() > 0 && $page.finFindAnchor("Mitteilung: Split") != null;
			{
				"fields": {"title": $title.finLeft()},
				"transactions": [{
					"executedAt": $fields["Tag"].finDate(),
					"kind": $split ? "Split" : "Transfer",
					"postings": [{"account": {"depot": $fields["Depotkonto"], "isin": $fields["ISIN"]},
						"amount": $quantity, "value": 0}]
				}],
				"checks": [finCheck("ISIN", $fields["ISIN"].finIsinValid(), $fields["ISIN"])]
			}
		}
		""";

	private ArtificialBank() {
		// Static functions only.
	}

	/** A depot statement: 1.000,00 + 1.004,00 + 636,09 = 2.640,09. */
	static ArtificialPdf holdings(String day) {
		ArtificialPdf pdf = new ArtificialPdf().text(50, 60, "Nordlicht Testbank").text(50, 100, "Vermögensübersicht zum " + day);
		pdf.text(50, 120, "Depotkonto").text(150, 120, DEPOT).text(330, 120, "Erstellt am").text(430, 120, "02.10.2031");
		pdf.text(50, 170, "Titel").right(330, 170, "Anteile").right(420, 170, "Tageskurs").right(540, 170, "Marktwert");
		float y = 190;
		for (String[] row : new String[][] { { "Artificial Tech Fund", "XX000TEST010", "12,5", "80,00 EUR", "1.000,00 EUR" },
			{ "Artificial World ETF", "XX000TEST028", "40", "25,10 EUR", "1.004,00 EUR" },
			{ "Artificial Health Fund", "XX000TEST051", "3", "212,03 EUR", "636,09 EUR" } }) {
			pdf.text(50, y, row[0]).right(330, y, row[2]).right(420, y, row[3]).right(540, y, row[4]);
			pdf.text(50, y + 11, "ISIN: " + row[1]);
			y += 32;
		}
		pdf.text(50, y + 10, "Gesamtvermögen Wertpapiere").right(540, y + 10, "2.640,09 EUR");
		return pdf;
	}

	static ArtificialPdf notice(String title, String quantity, String day) {
		ArtificialPdf pdf = new ArtificialPdf().text(50, 60, "Nordlicht Testbank").text(50, 100, "Mitteilung: " + title);
		pdf.text(50, 120, "Depotkonto").text(150, 120, DEPOT).text(50, 134, "ISIN").text(150, 134, "XX000TEST010");
		return pdf.text(50, 148, "Anteile").text(150, 148, quantity).text(50, 162, "Tag").text(150, 162, day);
	}

	/** An answer in the required form. */
	static String answer(String type, String script) {
		return "TYPE: " + type + "\n```\n" + script + "\n```";
	}
}
