# Parser scripts

A parser is **one TL-Script expression per `Document.documentType`**. It only extracts: it reads the
text of a document and returns a result of one fixed structure. It never creates or changes an
object; booking the result is the job of the generic booking step in Java.

The scripts are part of the application. They are shipped with it and change **by redeploy only**.

## Where a script lives

The document type `<institution>:<type>` is parsed by the file

```
WEB-INF/parsers/<institution>/<type>.tlscript        (UTF-8)
```

e.g. `ING:Wertpapierabrechnung` → `WEB-INF/parsers/ING/Wertpapierabrechnung.tlscript`. Both names
consist of letters, digits, `_`, `-` and single dots. A document type without such a file has no
parser (`DocumentParseException.Reason.UNKNOWN_DOCUMENT_TYPE`).

Java API: `haumacher.de.finanzen.parser.DocumentParser.getInstance().parse(documentType, pdfBytes)`
returns a `ParseResult`; `parserVersion(documentType)` returns the version identifier of the script
(`sha256:` + hash of the script text, independent of the line separator), which is also
`ParseResult.parserVersion()`. Every change of the script text is a new version. The caller needs an
interaction context (a session thread has one).

## What a script is

A function of the document that returns the result dictionary:

```
doc -> {
	page = $doc.finPage(0);
	title = $page.finAnchor("Wertpapierabrechnung");
	...
	{
		"fields": { ... },
		"transactions": [ ... ],
		"checks": [ ... ]
	}
}
```

A script is free of side effects and deterministic. This is enforced when the script is loaded: it
may use only the operators and literals of the language, `filter`, the parser blocks below and the
pure built-in functions on texts, numbers, lists and dictionaries listed in
`DocumentParser.ALLOWED_BUILTINS` (`map`, `concat`, `sum`, `join`, `round`, `stringStartsWith`,
`regexReplace`, ...). Creating, changing, deleting or searching objects,
attribute access, the session, the current user, the time, random values, logging and `throw` are
rejected (`Reason.INVALID_SCRIPT`). The only input is the text of the document.

## Result structure

Validated strictly by `haumacher.de.finanzen.parser.result.ParseResultReader`: a missing mandatory
entry, a wrong type or an unknown entry is a parse failure (`Reason.MALFORMED_RESULT`) naming the
place, e.g. `transactions[0].postings[1].value: number expected, found text`.

```
{
	"fields":       { "<name>": <plain data>, ... },      mandatory
	"transactions": [ <transaction>, ... ],                optional
	"snapshots":    [ <snapshot>, ... ],                   optional
	"checks":       [ <check>, ... ]                       mandatory, names unique
}

<transaction> = {
	"executedAt":  <date>,                                 mandatory
	"valueDate":   <date>,
	"kind":        "<classifier of finanzen:TransactionKind, e.g. Buy>",
	"description": "<text>",
	"postings":    [ <posting>, ... ]                      mandatory, at least one
}

<posting> = {
	"account": <account>,                                  mandatory
	"amount":  <number>,                                   mandatory, in the commodity of the account
	"value":   <number>,                                   mandatory, in EUR
	"memo":    "<text>"
}

<account> = { "iban": "<IBAN without spaces>" }                              a cash account
          | { "depot": "<depot number>" }                                    a depot as a whole
          | { "depot": "<depot number>", "isin": "...", "wkn": "...", "name": "..." }
                                                                             a security in a depot
          | { "category": "fee" | "tax" | ..., "label": "<label in the document>" }
                                                                             income or expense

<snapshot> = {
	"account":      <account>,                             mandatory
	"snapshotDate": <date>,                                mandatory
	"totalValue":   <number>,
	"positions":    [ { "isin": "...", "wkn": "...", "name": "...",
	                    "quantity": <number>, "price": <number>, "value": <number> }, ... ]
}                                                          per position: isin and quantity mandatory

<check> = { "name": "<name>", "passed": true | false, "message": "<the compared values>" }
```

- **Plain data** in `fields`: text, number, boolean, date (`finDate`), date-time (`finFindDateTime`),
  nothing, and lists and dictionaries of them.
- **Accounts are named by bank-side identifiers**, never by an application object. Resolving them
  to `Account` objects is the job of the booking step.
- **Sign convention**: a positive `amount`/`value` increases what the account holds (securities or
  money received, an expense paid); a negative one decreases it (money paid, securities delivered,
  a discount received). `amount` is in the commodity of the account (number of shares on a security
  position, EUR otherwise), `value` always in EUR. The `value`s of the postings of a transaction
  must sum up to exactly 0 (`ProposedTransaction.balanced()`); the booking step checks this for every
  parser. A script takes the amounts as printed in the document instead of computing a balancing
  amount, so that an inconsistent document does not balance.
- **Numbers** are `double` in TL-Script and become `BigDecimal` in the result with the shortest
  decimal text of the `double`, so a number read from a document keeps the digits printed there.
- **Checks** are data: a document that fails a check still has a result, with the check marked as
  failed and both compared values in its message. A result with a failed check must not be booked.
- A document that does not fit the script at all (a missing anchor or mandatory field, a text that
  is no number) is a parse failure (`Reason.EVALUATION_FAILED`) naming what was not found.

## Parser blocks

All blocks are TL-Script functions with the prefix `fin`, implemented in
`haumacher.de.finanzen.parser.ParserFunctions`. Coordinates are PDF points from the top left corner
of the page. A block that does not find what it is asked for fails; only the `finFind...` blocks
return nothing instead, for the optional parts of a layout.

| Function | Result |
|---|---|
| `finPageCount(doc)` | Number of pages. |
| `finPage(doc, index)` | The page with the zero-based index. |
| `finPageWidth(page)`, `finPageHeight(page)` | Size of the page. |
| `finAnchor(page, text, after)` | First text run with exactly this text; with `after` only runs below that anchor. |
| `finAnchorPrefix(page, prefix, after)` | First text run starting with the prefix. |
| `finFindAnchor(page, text, after)` | Like `finAnchor`, but nothing if there is none. |
| `finLeft(run)`, `finRight(run)`, `finTop(run)`, `finBottom(run)` | Edges of a text run, to compute region edges with a padding. |
| `finRegion(page, left, top, right, bottom)` | Rectangular region; an edge not given is the page edge. |
| `finColumn(region, left, right)` | The region narrowed to a column. |
| `finText(region)` | Text of the region: runs of a line joined by a space, lines by a newline. |
| `finLines(text)` | The non-empty, trimmed lines of a text. |
| `finFields(text, labels, multiline)` | Dictionary label → value of the lines starting with a label (longest label wins); the fields named in `multiline` continue on lines without label. |
| `finField(fields, label)` | Value of a mandatory field; an optional one is read with `$fields["label"]`. |
| `finDecimal(text)` | German decimal number: `1.267,10`, `- 7,87`. |
| `finMoney(text)` | `EUR 1.267,10` → `{"amount", "currency"}`. |
| `finQuantity(text)` | `Stück 1,80072` → `{"amount", "unit"}`. |
| `finDate(text)` | First date `dd.MM.yyyy` in the text. |
| `finFindDateTime(text)` | First date with the time of day following it; nothing if there is no time. |
| `finIsinWkn(text)` | `ISIN (WKN)` → `{"isin", "wkn"}`. |
| `finIban(text)` | IBAN without the spaces of its printed groups. |
| `finCheck(name, passed, message)` | A named check. |
| `finCheckNear(name, leftLabel, left, rightLabel, right, tolerance)` | A named check that two numbers are equal up to a tolerance; the message names both values. |

A new block is a public static method in `ParserFunctions`, annotated `@SideEffectFree`, with unit
tests on at least two layouts.

## Tests

Every script has regression tests against **artificial fixtures**: PDFs generated at test time that
reproduce the layout with invented values (`src/test/java/test/haumacher/de/finanzen/parser/`). No
data of a real document belongs into a script, a test or a comment.
