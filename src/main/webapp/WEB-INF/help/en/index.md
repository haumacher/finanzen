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
3. **Upload the statement of the start date** in the view of its account or depot: the depot
   statement, and for a bank account a statement that states its balance. It is *Inconsistent* at
   first, because the books are still empty.
4. **Take it over as opening balance.** Choose *Take over as opening balance* on the document
   (*Documents*). The application books, dated on the day of the statement and with the kind
   *Opening*, what the books lack to the statement:
   - for each position of a depot one transaction with the number of shares and their value on
     that day; it creates the position accounts (sub-accounts of the depot) on the way;
   - for a bank account one transaction with the difference between the stated balance and what
     is booked up to that day. If the statement states the balance after each line (account
     statement export), it is the balance before its first line, dated on the day before.

   The other side is the account "Opening balances" (type *Equity*), created the first time; you
   may rename it. The note on the document says what was booked.
5. **Check.** The statement is no longer *Inconsistent* afterwards: the books match what the bank
   stated. You may repeat the command; it books only what is still missing, so nothing the second
   time. The opening balances also stay when you import the statement again.
6. **From then on** upload every document dated after the start date. A statement uploaded later
   checks the books again.

Things to watch:

- If you start without opening balances, bookings work, but every statement of your bank will
  differ from the books and stay in the inbox.
- The **cost basis** of a security taken over is its value on the day of the statement, because
  the statement states nothing else: gains count from that day. If you know your purchase costs,
  enter them in the opening transaction (*Transactions*): the value of both postings, on the
  position and with the opposite sign on "Opening balances". If you change only one, the
  transaction shows up in the inbox as not balanced.
- If you take over a **later** statement, the difference to the books is booked. That makes the
  statement agree, but hides what is missing in between: a buy that was never imported becomes
  an opening balance. Use the command for the start date and upload the documents for the time
  after it.
- If the books hold **more** than the statement states, nothing is booked for that position: a
  sale or a depot transfer is missing. The note on the document names the position, and the
  statement stays *Inconsistent*.
- Opening balances can still be booked by hand: a transaction of the kind *Opening* with one
  posting on the account or position account and one on an account of type *Equity*.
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

   The ledger shows a *period*: at first the last 12 months (for an account without movement in
   that time its last year with postings); every year with postings and *All* can be chosen. The
   first line is the balance *carried forward*, the sum of all postings before the period; the
   column *Balance* states the balance after each line, and the *closing balance of the period* is
   the carry-forward plus the lines. The balance of the account above it is always the sum of all
   postings, whichever period is chosen.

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
| Proposal | No parser fits the document; the assistant read it as a receipt and proposes a booking. | Check the proposal at the document and accept or reject it, see [Receipts](#receipts-invoices-and-vouchers). Nothing is booked until then. |
| Failed, no parser fits | The kind of document is not supported, and the assistant did not read it: no AI provider is set up or reachable, the model cannot read the file, or the file is no receipt. The reason of the assistant is in the last line. | Nothing is booked; the document stays in the inbox. Once the cause is fixed, choose *Import / re-parse*. |
| Inconsistent | The numbers of the document do not add up, or a statement of your bank differs from what is booked. | Read the reason: it names the check and both values. A depot statement differs until the opening balances are booked. *Take over as opening balance* on the document books them (see [Getting started](#getting-started)). For a bank account, "Balance of ..." compares the sum of your postings with the balance the bank states; "opening difference ... before ..." means that the account has no bookings (or opening balance) for the time before the statement; "Stated balance ... on ..." names the day from which the books and the bank differ. |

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
with a fee already has the fee as a posting of its own, and the gross amount is open. The other
side is the **counter account**: an expense or income category, cash, or another account of yours.
You assign it in the *Inbox*, without opening each line:

- **Many lines at once.** Tick the lines that belong to the same account and choose *Assign counter
  account…*. Each line gets one counter posting that balances it; either all of them are assigned
  or none. You may add a kind and a memo. *New account…* in the dialog creates a missing account.
- **One line.** Choose the account directly in the column *Counter account* of the line. It is
  balanced at once.
- **Suggestions.** The column *Suggestion* names the account the application proposes and why: a
  rule by its name, or *as before* - the account you used most often for earlier lines of the same
  counterparty on this account. *Apply suggestions* takes them over for the ticked lines, or for
  all lines when none is ticked (it asks first and names the number).

A balanced line leaves the inbox. A line that belongs to several accounts is split in
*Transactions*: add a posting per account there. For an account holding money you only enter the
amount, the value follows.

The description is a title you may change freely: the import fills it once from counterparty and
purpose and never overwrites it. What the bank states is shown with the posting of your account
and cannot be edited.

### Rules for recurring lines

A cash withdrawal, the rent, a present from the same person: tick *Remember as rule* when you
assign the account, and the application creates a rule from the line - its counterparty as
condition, the account as counter account. The page *Rules* lists the rules. A rule can ask for a
text in the counterparty, the purpose or the booking text (case, umlauts and punctuation do not
count), for incoming or outgoing lines, an amount range and the account of the line; all
conditions it states must hold. If several rules match, the one with the smallest priority number
decides. The tab *Matching open lines* shows which open lines a rule matches.

A rule only proposes. With *Automatic at import* it balances matching lines as soon as they are
imported. Nothing is assigned invisibly: the transaction names the rule, the filters *Assigned
automatically* and *Assigned* in *Transactions* list such transactions, and *Undo assignment*
there removes the counter posting again - the line is back in the inbox. A rule acts only when a
line is booked for the first time, so a line you took back stays open.

### Transfers between your own accounts

A transfer appears in the statements of both accounts. Assign the other account as counter
account of the line: if its statement is already imported, the application finds the other half
(the opposite amount within three days), lists it in the dialog and makes one transaction of the
two. If the statement of the other account arrives later, the import recognizes the line and adds
nothing. Either way the transfer is one transaction and both balances stay right.

## Gains in the depot

The page *Depots* computes for every position what it has brought. Nothing of it is booked or
stored: the numbers are computed from the transactions whenever they are shown, and a buy that is
entered later changes all of them consistently.

- **Cost basis**: every buy is a *lot* with its quantity and its price including the costs of the
  purchase. A sale takes the oldest lots first (FIFO, the way your bank computes for the tax). The
  cost basis is what the lots that are not sold yet have cost.
- **Realized**: proceeds of the sales after their costs minus the cost of the lots sold.
- **Unrealized**: market value of the shares held minus the cost basis. The price comes from the
  latest depot statement or holdings view you uploaded; the column *Price date* names its day.
  Without such a document the field stays empty.
- **Income**: dividends, distributions and interest of the security (accrued interest of a bond
  counts here). **Taxes** have a column of their own and are never part of cost basis or proceeds.
  **Costs** names all fees; those of buys and sales are contained in cost basis and realized gain
  already.
- **Result** (before taxes): realized + income − other costs, for all time plus the unrealized
  gain.

Above the table are the totals of the depot; they include the closed positions (the switch *Also
closed positions* shows them in the table). *Year* limits realized gain, income, costs and taxes to
one year; cost basis and unrealized gain stay the state of today. Further columns (Realized,
Income, Costs, Taxes, Result after taxes, Price date) are shown through *Columns*. The tabs *Lots*
and *Sales* explain the numbers of the selected position lot by lot.

Two columns point at gaps in the books:

- *Difference to the gain stated by the bank*: if the settlement of a sale states its gain, the
  computed one is compared with it. A difference mostly means that an earlier buy is missing or the
  cost of an opening balance is wrong.
- *Sold without holding* appears when more was sold than the books held: a buy, an opening balance
  or a depot transfer is missing.

Special transactions are entered by hand (*Transactions*, *New transaction*) with their kind:
*Opening* for an opening balance (the shares and, as value, what they cost; *Take over as opening
balance* books it from a statement, see [Getting started](#getting-started)), *Transfer* for a depot
transfer (the shares leave or arrive at their cost, without a gain), *Split* for a changed number
of shares without value. Dividend and income settlements are uploaded into the depot like other
documents; this document type was built without a real sample - if your document does not fit,
the inbox states the reason.

## Receipts: invoices and vouchers

The statements, settlements and exports of your bank are read by fixed rules, without AI and
without leaving your machine. A single invoice - of the workshop, the craftsman, the online shop -
has no fixed format. Such a document is read by the **assistant**: a language model that reads the
date, the total, the issuer, the receipt number and the identifiers of your accounts from it. The
assistant books nothing. What it read becomes a **proposal** you accept or reject.

> **The content of the receipt is sent to the AI provider that is set up**, together with the names
> of your income and expense accounts and your own identifiers (e.g. a licence plate). IBANs,
> account and depot numbers and your bookings are not sent. A document a parser fits is never sent.
> Without a provider nothing is sent: the document stays in the inbox with that hint.

How a receipt gets into the books:

1. **Upload.** *Upload receipt* (under *Documents*, or in the view of an account in the tab
   *Documents*) hands the file to the assistant directly. A file you bring with the normal *Upload*
   that no parser fits is read by the assistant as well; a document that exists already is handed
   over with *Read as receipt*.
2. **Check the proposal.** The document has the status *Proposal* and is in the inbox. The group
   *Receipt proposal* shows receipt date, receipt total, issuer, subject and receipt number, the
   field *Account* the account that is booked on, *Proposed payment* the payment that is completed.
   The *Import note* says how account and payment were found. Everything can be corrected before
   accepting.
3. **Accept or reject.** *Accept proposal* books; *Reject proposal* books nothing, the document gets
   the status *Proposal rejected*. *Import / re-parse* lets the assistant read again as long as the
   proposal is not accepted.

**The payment is completed, not booked anew.** A receipt is usually paid already: the debit is an
open line from the account statement in the inbox. The application looks for it among the open
transactions - the same amount, at most 7 days before and 60 days after the receipt date; if the
text of the payment names the issuer or the receipt number, that counts first, otherwise the
smallest distance to the receipt date. On accepting, this transaction gets the counter posting on
the account of the receipt and the receipt as attachment; it is balanced then and leaves the inbox.
*Undo assignment* in the journal separates the two again.

- **Several payments fit equally well:** none is proposed. The tab *Receipt proposal* lists them;
  select one and choose *Accept: complete the selected payment*.
- **No payment fits** (not paid yet, or the statement is still missing): accepting books a new,
  one-sided transaction on the account of the receipt, with the receipt attached. It stays an open
  case in the inbox. When the payment arrives later with the statement, assign this account to it as
  counter account: the payment and the transaction of the receipt are merged (the same amount, the
  payment at most 7 days before and 60 days after the receipt date).
- *Accept proposal as new booking* books a new transaction in any case.

**The receipt finds its account by an identifier of your own.** Enter at the account (*Accounts* →
*Master data*, table *Identifiers*) an identifier of the kind *Own identifier*, with its name in
*Name of the kind* - for example the licence plate at the account "Car", the meter or contract
number at the account "Electricity". If a receipt names the value (spaces, hyphens and case do not
count), this account is proposed. If it names no identifier, the account you uploaded the receipt
into stays; otherwise the assistant suggests an account by its name, and the note says so. If
nothing leads to an account, the proposal has none: choose it in the field *Account* or with *Assign
account*; before that the proposal cannot be accepted.

A receipt in a foreign currency gets no receipt total: enter the amount paid in EUR.

## Accounts

Every account has a type: *Asset* (bank account, depot, a single security position), *Liability*
(loan, credit card), *Income*, *Expense* (categories such as fees or rent) and *Equity* (opening
balances). A balance is never stored: it is the sum of the postings on the account. For a security
position the amount counts shares and the value is in EUR.

An account can name its **institution** (the bank or broker, kept under *Institutions*). The
account tree and every list of accounts then show it together with the end of the IBAN or number,
so that accounts with similar names can be told apart. The positions of a depot show the
institution of their depot without an entry of their own.

An account has **holders**: the users it belongs to, several for a joint account (*Master data*).
Sub-accounts need no entry of their own, they show the holders of the account above them. The
account tree and the depots list show the holders; the filter *My accounts* (*My depots*) keeps
your own, the filter of the column *Holders* those of another person. When an account is created
from a document that names its holders, the users of these names are proposed. Everybody still
sees all accounts.

## Asking Albert or an external agent

*Albert* answers questions about your data and changes it only after you approve. An external
agent connects through *Settings > Connected applications*.
