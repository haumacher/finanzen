# Examples of short parser scripts

Scripts for PDF documents of a bank that does not exist. They go to the language model that drafts a
parser (`haumacher.de.finanzen.drafting.ParserDrafter`) and are run by the test `TestDraftExamples`.

## A statement of a depot: one snapshot

```
doc -> {
	page = $doc.finPage(0);
	title = $page.finAnchorPrefix("Depotübersicht per ");
	depot = $page.finValue(["Depot-Nr."]);
	day = $title.finText().finDate();
	// The total is the number below the table that is the sum of the values.
	table = $doc.finPages().finRoleTable({"quantity": ["Bestand"], "security": ["Papier"], "price": ["Kurs"], "value": ["Wert"]});
	total = finRequire($table["total"], "the total below the table").finNumber();
	positions = $table["rows"].map(row -> {
		"isin": finRequire($row["security"].finFindIsin(), "the ISIN of a position"),
		"name": $row["security"].finLines().firstElement(),
		"quantity": $row["quantity"].finNumber(),
		"price": $row["price"] == null ? null : $row["price"].finNumber(),
		"value": $row["value"] == null ? null : $row["value"].finNumber()
	});
	{
		"fields": {"depotId": $depot, "statementDate": $day, "holder": $page.finValue(["Inhaber"])},
		"snapshots": [{"account": {"depot": $depot}, "snapshotDate": $day, "totalValue": $total, "positions": $positions}],
		"checks": [
			finCheckNear("sum of positions = total",
				"sum of positions", round($positions.map(p -> $p["value"] == null ? 0 : $p["value"]).sum(), 2),
				"total", $total, 0.01)
		]
	}
}
```

## A settlement: one balanced transaction

The values of the postings sum up to 0. For a sale all signs are the other way round, and the kind is `Sell`.

```
doc -> {
	page = $doc.finPage(0);
	title = $page.finAnchorPrefix("Abrechnung Wertpapierkauf");
	depot = $page.finValue(["Depot-Nr."]);
	isin = $page.finValue(["ISIN"]);
	name = $page.finValue(["Papier"]);
	day = $page.finValue(["Handelstag"]).finDate();
	quantity = $page.finValue(["Menge"]).finNumber();
	price = $page.finValue(["Ausführungskurs"]).finNumber();
	gross = $page.finValue(["Summe"]).finNumber();
	fee = $page.finValue(["Gebühr"]).finNumber();
	total = $page.finValue(["Zu Ihren Lasten"]).finNumber();
	iban = $page.finValue(["Konto"]).finIban();
	{
		"fields": {"title": $title.finText(), "tradeDate": $day, "grossValue": $gross, "total": $total},
		"transactions": [{
			"executedAt": $day,
			"kind": "Buy",
			"description": $title.finText() + " " + $name,
			"postings": [
				{"account": {"depot": $depot, "isin": $isin, "name": $name}, "amount": $quantity, "value": $gross, "price": $price},
				{"account": {"category": "fee", "label": "Gebühr"}, "amount": $fee, "value": $fee},
				{"account": {"iban": $iban}, "amount": -$total, "value": -$total, "valueDate": $page.finValue(["Valuta"]).finDate()}
			]
		}],
		"checks": [
			finCheckNear("quantity * price = sum", "quantity * price", round($quantity * $price, 2), "sum", $gross, 0.01),
			finCheckNear("sum + fee = total", "sum + fee", round($gross + $fee, 2), "total", $total, 0.01)
		]
	}
}
```

## A statement of an account: one transaction per line, two snapshots

The opening balance is the snapshot of the day before the period. `finKeyRows` and `finNumberRows` give
each line the identity that keeps it from being booked twice.

```
doc -> {
	page = $doc.finPage(0);
	period = $page.finAnchorPrefix("Auszug für die Zeit vom ").finText().finDates();
	iban = $page.finValue(["IBAN"]).finIban();
	opening = $page.finValue(["Stand zu Beginn"]).finNumber();
	lastPage = $doc.finPages().lastElement();
	closing = $lastPage.finValue(["Stand am Ende"]).finNumber();
	rows = $doc.finPages()
		.finRoleTable({"date": ["Buchungstag"], "text": ["Art"], "counterparty": ["Wer"], "value": ["Betrag"]})["rows"]
		.finKeyRows(["date", "text", "counterparty", "value"], $iban)
		.finNumberRows(false);
	{
		"fields": {"iban": $iban, "from": $period[0], "to": $period[1], "openingBalance": $opening, "closingBalance": $closing},
		"transactions": $rows.map(row -> {
			day = $row["date"].finDate();
			amount = $row["value"].finNumber();
			{
				"executedAt": $day,
				"description": $row["counterparty"],
				"postings": [{
					"account": {"iban": $iban}, "amount": $amount, "value": $amount, "bookingDate": $day,
					"bookingText": $row["text"], "counterparty": $row["counterparty"],
					"sourceLineHash": $row["rowKey"], "sourceLine": $row["rowNumber"]
				}]
			}
		}),
		"snapshots": [
			{"account": {"iban": $iban}, "snapshotDate": $period[0].finAddDays(-1), "totalValue": $opening},
			{"account": {"iban": $iban}, "snapshotDate": $period[1], "totalValue": $closing}
		],
		"checks": [
			finCheck("IBAN check digits", $iban.finIbanValid(), $iban),
			finCheckNear("opening balance + lines = closing balance",
				"opening balance + lines", round($opening + $rows.map(row -> $row["value"].finNumber()).sum(), 2),
				"closing balance", $closing, 0.005)
		]
	}
}
```
