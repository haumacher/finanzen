---
description: How to work with Finanzen in a few steps - upload bank documents, clear the inbox, look at accounts and depots.
order: 10
---

# Working with Finanzen

Finanzen is a double-entry bookkeeping for your private finances. It is fed by the documents of
your bank: you upload them, the application reads them and books what they say. Every booking has
two sides (where the money comes from, where it goes), and the values of a booking sum to zero.

## The usual round

1. **Upload documents.** Open *Documents* and upload the files of your bank (security settlements,
   depot statements, account statements as CSV). Each file is read and booked at once. The same
   file is never imported twice.
2. **Clear the inbox.** *Inbox* lists what needs your attention:
   - *Documents* that could not be booked or do not fit the books, with the reason.
   - *Transactions* that are not balanced, for example the lines of an account statement, which
     know only the side of your account.
3. **Look at the result.** *Accounts* shows the account tree with the ledger and balance of each
   account, *Transactions* the journal, *Snapshots* the balances your bank stated.

## When a document is not booked

The reason is shown in the inbox and on the document.

| Status | Meaning | What to do |
|--------|---------|------------|
| Failed, unknown bank account or depot | The document names an account the application does not know. | In *Accounts*, create the account (type Asset) or open an existing one, add the identifier named in the reason (IBAN or depot number) and choose *Import / re-parse* on the document. |
| Failed, no parser fits | The kind of document is not supported yet. | Nothing is booked; the document stays in the inbox. |
| Inconsistent | The numbers of the document do not add up, or a statement of your bank differs from what is booked. | Read the reason: it names the check and both values. A depot statement differs until the opening balances are booked. |

Securities and their position accounts below a depot, and accounts for fees, are created
automatically.

## Completing a transaction

A line of an account statement is booked on your account only and is *Unbalanced*. Open it in
*Transactions*, add a posting on the other side (an expense or income account, or another account
of yours for a transfer) with the opposite value and save. When the values sum to zero, the
transaction is *Balanced* and leaves the inbox.

## Accounts

Every account has a type: *Asset* (bank account, depot, a single security position), *Liability*
(loan, credit card), *Income*, *Expense* (categories such as fees or rent) and *Equity* (opening
balances). A balance is never stored: it is the sum of the postings on the account. For a security
position the amount counts shares and the value is in EUR.

## Asking Albert or an external agent

*Albert* answers questions about your data and changes it only after you approve. An external
agent connects through *Settings > Connected applications*.
