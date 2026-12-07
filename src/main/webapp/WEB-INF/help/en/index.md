---
description: How to work with Finanzen in a few steps - upload bank documents, clear the inbox, look at accounts and depots.
order: 10
---

# Working with Finanzen

Finanzen is a double-entry bookkeeping for your private finances. It is fed by the documents of
your bank: you upload them, the application reads them and books what they say. Every booking has
two sides (where the money comes from, where it goes), and the values of a booking sum to zero.

## Getting started

You do not need the bookings since the beginning of time. Pick a **start date** and tell the
application what you owned on that day; everything after it comes from documents.

1. **Choose the start date.** Best a day for which your bank states the balances: the date of an
   annual depot statement (31 December) or of an account statement. Documents from before that day
   are not imported.
2. **Create your accounts** in *Accounts*, all of type *Asset*:
   - each bank account, with an identifier of kind *IBAN*;
   - each depot, with an identifier of kind *Depot number*.

   The identifiers are how an imported document finds its account. You need not type them: upload
   the first document of an account in the view of that account (*Accounts*, tab *Documents*), and
   the import adds the identifier the document names. See
   [Uploading documents in the view of the account](#uploading-documents-in-the-view-of-the-account).
3. **Create one account for opening balances**, type *Equity*, for example "Opening balances".
4. **Book the opening balances** as transactions dated on the start date (kind *Opening*):
   - Bank account: one posting on the account with its balance of that day (amount and value in
     EUR), and one on "Opening balances" with the opposite value.
   - Each security position: one posting on the position account with the number of shares as
     amount and their value in EUR on that day as value, and one on "Opening balances" with the
     opposite value. Upload the depot statement of the start date first: it creates the
     securities, and its reason lists the quantity of each position. For each of them create a
     sub-account of the depot (*New sub-account*) and select the security in it; that is the
     position account. A purchase imported later creates its position account by itself.
5. **Check.** Choose *Import / re-parse* on the statement of the start date. When the opening
   balances are right, it is no longer *Inconsistent*: the books match what the bank stated.
6. **From then on** upload every document dated after the start date. A statement uploaded later
   checks the books again.

Things to watch:

- If you start without opening balances, bookings work, but every statement of your bank will
  differ from the books and stay in the inbox.
- Use the value of the start date for securities, not what you once paid, unless you know your
  purchase costs: the value of a position is what later sales are compared with.
- An account statement may overlap with one you already imported; each line is booked once. That
  also holds when the same booking arrives in different formats, such as a CSV export and a PDF
  statement: it is booked once, and the posting remembers every document stating it. When a line
  arrives again, only what the bank says about it is completed; your description, kind and the
  postings you added stay.
- Several depots or bank accounts are simply several accounts. The same security in two depots
  has a position account in each.

## The usual round

1. **Upload documents.** The easiest way is where they belong: choose the account in *Accounts* (or
   *Depots*), open the tab *Documents* and choose *Upload into this account* (security settlements,
   depot statements, account statements as CSV, PayPal activities as CSV). *Documents* takes files
   that name their account themselves. Each file is read and booked at once. The same file is never
   imported twice.
2. **Clear the inbox.** *Inbox* lists what needs your attention:
   - *Documents* that could not be booked or do not fit the books, with the reason.
   - *Transactions* that are not balanced, for example the lines of an account statement, which
     know only the side of your account.
3. **Look at the result.** *Accounts* shows the account tree with the ledger and balance of each
   account, *Transactions* the journal, *Snapshots* the balances your bank stated.

   The ledger shows each line of your statements with the description of its transaction, its
   booking date, counterparty, purpose and amount. Everything else the bank states about a line -
   value date, booking text, reference, the balance after the line, the documents it came from - is
   kept as well: add these columns with the column selection in the header of the table.

   Inbox and journal show the account, the counterparty and the amount of each transaction: the
   inbox the open amount (for a statement line its amount with its sign), the journal the
   *Turnover* (how much the transaction moves) and under *Open* what is not balanced yet.

   *Depots* lists the securities of each depot: the number of shares and the value booked on each
   position, and beside them what the latest statement of your bank says. The difference is 0 when
   the books explain the statement. Opening a position leads to its ledger.

## Uploading documents in the view of the account

The tab *Documents* of an account (in *Accounts*, for a depot also in *Depots*) lists the documents
that belong to the account, with status and reason. *Upload into this account* tells the import
where the file belongs before it reads it:

- **A document that does not name its account** - the export of the PayPal activities contains no
  account number - is booked on this account.
- **A document that names its account**, and an account without an identifier of that kind yet: the
  import adds the IBAN or depot number of the document to the account and notes that on the
  document (*Import note*). A new account thus takes two steps: create it, upload its first
  document. For a security settlement uploaded into a depot that is the depot number; the
  settlement account must exist or is created with *Create account from document*.
- **If the document does not fit the account** - it names the identifier of another account, or the
  account already has another IBAN or depot number - nothing is booked, and the reason names both.

The document itself (*Documents*) shows its *Account*; *Assign account* changes it and imports
again.

## When a document is not booked

The reason is shown in the inbox and on the document.

| Status | Meaning | What to do |
|--------|---------|------------|
| Failed, unknown bank account or depot | The document names an account the application does not know. | Choose *Create account from document* on the document: the dialog lists the missing identifiers with a proposal for name, type and institution of the account (from the document, where it states them). Correct the proposal, or choose an account under *Existing account instead* that gets the identifier. *Create and import* creates the accounts and imports the document again; *Cancel* creates nothing. |
| Failed, the document does not name its account | The file contains no identifier of its account (PayPal export) and was uploaded in *Documents*. | Choose *Assign account* on the document, or upload the file again in the view of its account. |
| Failed, the document belongs to another account | The identifier in the document belongs to another account than the one it was uploaded into, or the account already has another identifier of that kind. | Choose the right account with *Assign account*. If an account really has two IBANs, add the second one in *Accounts* → *Master data*. |
| Failed, no parser fits | The kind of document is not supported yet. | Nothing is booked; the document stays in the inbox. |
| Inconsistent | The numbers of the document do not add up, or a statement of your bank differs from what is booked. | Read the reason: it names the check and both values. A depot statement differs until the opening balances are booked. For a bank account, "Balance of ..." compares the sum of your postings with the balance the bank states; "opening difference ... before ..." means that the account has no bookings (or opening balance) for the time before the statement; "Stated balance ... on ..." names the day from which the books and the bank differ. |

Securities and their position accounts below a depot, and accounts for fees, are created
automatically.

### Possible duplicate

The same booking often arrives from several sources of an account: from two overlapping exports,
as CSV and as PDF statement. The application recognizes it by account, amount and day and by its
text - also when a format cuts the text, writes it in upper case or transliterates umlauts - and
books it once. The posting then has each of the documents as a source.

Rarely a line stays undecided: postings of the same amount on the same day from another source
exist, none of the texts fits, and the number of lines on both sides differs. Then the line is
**neither booked nor merged**; the document is *Inconsistent* with the reason "Possible duplicate
...", which names the candidates. Open the tab *Possible duplicates* of the document, select the
line and decide:

- *Same booking as the selected candidate*: the line is not booked; the candidate gets the
  document as a further source and what it lacked.
- *Book as a separate booking*: the line is booked.

The import runs again at once. The balance the bank states stays the control: a line booked twice
or swallowed shows as a difference.

## Completing a transaction

A line of an account statement is booked on your account only and is *Unbalanced*; a PayPal line
with a fee already has the fee as a posting of its own, and the gross amount is open. Open it in
*Transactions*, add a posting on the other side (an expense or income account, or another account
of yours for a transfer) with the opposite value and save. When the values sum to zero, the
transaction is *Balanced* and leaves the inbox.

The description is a title you may change freely: the import fills it once from counterparty and
purpose and never overwrites it. What the bank states is shown with the posting of your account
and cannot be edited.

## Accounts

Every account has a type: *Asset* (bank account, depot, a single security position), *Liability*
(loan, credit card), *Income*, *Expense* (categories such as fees or rent) and *Equity* (opening
balances). A balance is never stored: it is the sum of the postings on the account. For a security
position the amount counts shares and the value is in EUR.

An account can name its **institution** (the bank or broker, kept under *Institutions*). The
account tree and every list of accounts then show it together with the end of the IBAN or number,
so that accounts with similar names can be told apart. The positions of a depot show the
institution of their depot without an entry of their own.

## Asking Albert or an external agent

*Albert* answers questions about your data and changes it only after you approve. An external
agent connects through *Settings > Connected applications*.
