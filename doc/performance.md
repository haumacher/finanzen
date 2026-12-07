# Performance with a long account history

Measured on 2026-12-08 for issue #14 with invented books: one current account with 50,000 one-sided
statement lines over 50 years (the newest 10,000 state the balance of the bank), a second account with
5,000 lines, a depot with 30 positions and 3,000 buy/sell transactions, 201 documents, 20 booking
rules, 2,000 lines balanced by a counter posting. That is 58,000 transactions, 63,000 postings and
58,000 posting sources; 53,000 transactions are open lines of the inbox. The database file (H2) has
530 MB.

## How to measure

- **Generator**: `test.haumacher.de.finanzen.scale.ScaleData` (test scope). `ScaleData.FULL` is the
  size above, `ScaleData.SMALL` the same shape with 600 lines for the normal tests
  (`TestScaleEquivalence`).
- **Probe**: `mvn test -DskipTests=false -Dtest=TestScaleProbe -Dfinanzen.scale=true` generates the
  books in the test database (H2 in memory) and prints the table of the operations behind the views
  and the import. It takes about three minutes and is not part of the normal suite: without the
  system property the class contains no test.
- **In the browser**: `test.haumacher.de.finanzen.scale.ScaleApp` starts the application like the
  launch configuration "Start Finanzen" and fills an *empty* database with the same books (class path:
  the application with its test classes and `tl-ide-jetty`; arguments `-port <port> -contextPath
  /finanzen`). Never start it on a database with real data.

"cold" is the first call after the knowledge base dropped its objects (after a start; the probe
empties the cache before every measurement), "warm" the call after it.

## Results

Probe (milliseconds, cold / warm):

| Operation | before | after |
|---|---:|---:|
| Ledger: all 50,000 postings of the account in ledger order with both sums | 8,801 / 1,457 | 9,026 / 308 |
| Ledger of the default period (992 lines) with carry-forward and running balance | – | 800 / 10 |
| Ledger: first view after any commit (the lines of the account are read again) | – | 322 / 223 |
| Ledger: another year | – | 141 / 6 |
| Inbox: unbalanced transactions (53,000) | 1,652 / 139 | 338 / 61 |
| Inbox: transactions of a status no transaction has | (same scan) | 1 / 0 |
| Inbox: documents to check | 28 / 1 | 2 / 0 |
| Inbox: open lines for "Apply suggestions" | 5,505 / 215 | 4,114 / 209 |
| Inbox: proposal for 50 open lines | 13,269 / 369 | 12,009 / 216 |
| Inbox: "Apply suggestions" finds the 34,269 lines that have a proposal | 157,803 / 148,921 | 9,219 / 2,719 |
| Journal: all 58,000 transactions with their day | 788 / 65 | 807 / 92 |
| Depots page: 30 positions with quantity, booked value and difference | 571 / 51 | 341 / 32 |
| Import of a statement of 30 new lines | 19,794 / – | 2,347 / 758 |
| Import of the same statement again | 10,088 / 576 | 980 / 386 |
| Row key index, first use after a start (all sources read once) | – | 989 / 111 |

Browser (milliseconds; "first" is the first display after a start of the application):

| Action | before | after |
|---|---:|---:|
| Start-up until "up and running" (empty database: 9 s) | 8,000 | 8,000 |
| Select the account with 50,000 lines: first / again | 6,429 / 1,700 | 2,449 / 150–210 |
| Select the account with 5,000 lines | 180–250 | 120–280 |
| Ledger: another year | – | 130–240 |
| Ledger: period "All" (50,000 rows) | (= select) | 2,705 |
| Inbox as first page after login / again | 24,822 / 2,900–3,500 | 22,609 / 1,350 |
| "Apply suggestions" until the confirmation | about 300,000 (twice the probe value, not clicked) | 6,370 |
| Transactions page: first / again | 4,242 / 813 | 3,599 / 869 |
| Depots page / positions of the depot | 918 / 226 | 420 / 214 |
| Upload of a statement of 30 lines into the big account | 8,899 | 2,324 |
| Heap in use after all pages were shown (after a GC) | 590 MB | 540 MB |

Targets set after the first measurement: a page that was shown before answers within 1.5 s, the
default ledger within 0.5 s; an import of 30 lines within 3 s. They are met. Not met and not changed:
the first display after a start, see below.

## What was slow, and why

1. **Proposals** (149 s for all open lines). For every open line the whole history of its account
   was filtered, and for every earlier case the line posting of the open line was read again:
   53,000 lines x 2,000 cases. Now the cases of an account are grouped by direction and counterparty
   once per commit, the rules are read once, and whether an account can be a counter account is
   decided once per account (`Suggestions`).
2. **Import** (20 s cold, 9 s in the browser). Every import read all posting sources of the books to
   find row keys (`Fin.all("PostingSource")`), and sorted all postings of the account in the full
   order of the ledger - twice (candidates for lines of another format, other halves of
   transfers). Now: row keys come from `RowKeyIndex`; of the postings of the account only the amounts
   are read, and only the postings with the amount of a line are looked at further and ordered
   (`BookingStep.Booked`).
3. **Ledger** (1.5 s warm, 6.4 s first). All postings of the account were sorted with a comparator
   that reads date, sources and document of both postings for every comparison, and the view built
   50,000 rows. Now `PostingOrder.sorted` reads each key once, and the view shows a period: the lines
   of the account are read once per commit with day, amount and value only (`Ledger.lines`), and only
   the lines of the period are put into the full order.
4. **Inbox** (3 s warm). Both tables filtered all objects of their type; now they ask for the
   objects pointing to the status (`Transactions.unbalanced`, `documentsToCheck`), which the
   knowledge base answers from the index of the reference. With the invented books nearly all
   transactions are open, so the list itself stays long; the gain is the proposal column and, in real
   books where most transactions are balanced, that the balanced ones are not read at all.
5. **Transfer partner** (`Assignments.partner`): sorted all postings of the counter account for every
   assigned line; now it filters by value first and orders the few that remain.

Not slow, not changed: start-up, the Depots page, the Transactions page (0.8 s for 58,000 rows; a
period selector there was cut, see below), finding a document by its content hash and an account by
its identifier (scans over hundreds of objects, 1 ms).

## Lookup structures in memory (caches, nothing stored)

| Structure | Content | Built | Brought up to date |
|---|---|---|---|
| `Ledger.lines(account)` | The postings of an account with day, amount and value, ordered by day | On first use per account: one pass over its postings (0.2-0.3 s for 50,000) | Dropped as a whole when the revision of the session changes, that is with every commit. A thread with uncommitted changes never uses it and reads the postings as its transaction sees them. |
| `RowKeyIndex` | Row key (`PostingSource.lineHash`) → identifiers of the sources | On first use after a start: one scan of all sources (1 s for 58,000 in memory) | By every commit through an `UpdateListener`: created, changed and deleted sources are taken over, nothing is rebuilt. Every lookup asks the source found again for its key and its posting in the session of the caller. The import uses the index only if its transaction started without changes, otherwise it scans. |
| `Suggestions.shared()` | Rules and the earlier cases of an account by direction and counterparty | On first use per account | A new instance when the revision of the session changes (as before). |

## Limits of the persistence layer (TopLogic 8.0.0-rc1)

- **No index on attribute values.** The application declares no table of its own
  (`WEB-INF/kbase/finanzenMeta.xml` is empty), so every attribute of the model is a row of the
  generic table `FLEX_DATA`, whose only key is `(IDENTIFIER, ATTR, REV_MAX)` (engine article
  `persistency/table-layout`, "The FLEX_DATA primary key"; `persistency/type-systems`, "Column or
  FLEX_DATA"). A query by a value (row key, content hash, booking date) or a sum by account in the
  database would read that whole table. References are different: the objects pointing to an object
  are found through an index (`TLObject.tReferers`), which is what the ledger, the inbox and the
  history use.
- **Cold reads.** The knowledge base holds loaded objects by soft references
  (`DBKnowledgeBase.IDReference`). After a start, and whenever memory was short, objects are read
  again from the database; showing 53,000 open lines as the first page costs 22 s. The tables of the
  view layer render only the visible rows, but the list of rows and its order are computed for all
  rows on the server.
- **Uncommitted changes.** There is no public way to ask a transaction what it changed; only
  whether it changed something (`DBKnowledgeBase.hasUncommittedChanges()`). That is why the caches
  above are bypassed as a whole by a thread with changes. The engine's own mechanism for derived
  values that follow a transaction (`KBCache`, `SimpleKBCache`) was not used.

## Not done

- **Stored cache of intermediate balances** (carry-forward per account and month): not needed. Reading
  the 50,000 lines of the account again after a commit takes 0.2-0.3 s.
- **Tables with indexed columns** for `Posting` (account, booking date, amount, value) and
  `PostingSource` (row key): a schema change with a migration of the existing data. It would remove
  what remains: the first ledger after a start (2.4 s), the one scan for the row key index (1 s) and
  the pass over the account after each commit (0.2-0.3 s), and the import would no longer read the
  amounts of the account it books on. Proposed, not done.
- **Period selector on the Transactions page**: cut. The page takes 0.8 s for 58,000 rows, and a
  period there needs an answer for transactions opened from another page that lie outside the period.
- **First display after a start** with tens of thousands of open lines (inbox 22 s): unchanged; it
  is the time to load the objects.
