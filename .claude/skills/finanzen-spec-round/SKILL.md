---
name: finanzen-spec-round
description: A specification round for the Finanzen app — the user proposes features one by one, the session looks up the evidence in the model, the configuration, the README and the parser spikes, asks only the questions that change the design, and files precise GitHub issues (no implementation or builds; records are kept); optionally it supervises an implementing agent in another session, answering its design questions from the round's decisions. Use when the user asks for a "specification round", wants to "only discuss features and file tickets", or asks to keep an implementing agent going.
---

# Specification round

A round turns the user's feature ideas into issues an implementing agent can work through without
coming back. The session **discusses and files; it does not implement**: no code edits, no
builds, no tests. It does keep the records: an engine gap found on the way gets its TL ticket and
its `doc/tl-todo.md` entry (`finanzen-workflow` §8), a decided roadmap change is written into
`README.md`, and both are committed like any record. Read the skill `finanzen-workflow` for the
product context and the doctrines; every proposal is checked against them.

## 1. The loop per proposal

1. **Look up the evidence before answering.** Find how it works today: the model
   (`WEB-INF/model/finanzen.model.xml`), the access rights and services
   (`conf/finanzen.conf.config.xml`), the labels (`conf/resources/model.finanzen.messages_*.properties`),
   the README (architecture, "Plausibilität als Sicherheitsnetz", roadmap phase, design
   principles), and for anything about parsing the spikes (`java-spike/.../parser/PageText.java`,
   `Region.java`, `IngKaufParser.java`, `parse_ing_*.py`). For what the engine offers, read its
   developer article (`list_docs`, `read_doc`) instead of recalling it. Quote the evidence with
   `file:line`. Never design from memory: a recalled attribute or type name is checked first.
2. **"It already exists."** If what the user asks for seems to exist already (an attribute, an
   engine feature that does it out of the box), show where with `file:line` and ask what is
   missing. **Never file a different feature in its place.**
3. **Answer with what exists, then a short list of numbered questions or suggestions**, each with
   a recommendation the user can just accept ("(a) ... — I'd do X because Y"). Ask only what
   changes the design: a conventional default is stated as the default, not asked. Point out what
   the user forgot: migration of existing data, access rights for a new top-level type, labels in
   both languages, what happens when a check fails (the inbox), the second bank.
   - **Concrete examples.** Explain a term ("unbalanced transaction", "position") with a table of
     postings — accounts, `amount`, `value` — in invented numbers, not in the abstract.
   - **Structure over heuristics.** Prefer a structural rule (an anchor and a region, a balance
     that must hold) to rules on names and guessed formats. When the user says "too complicated",
     drop the heuristics; don't add more.
   - **Precise words.** Say what is stored and what is computed from the postings; a vague word
     gets misread.
4. **The user's answer is the design.** Take their words literally and quote them in the issue;
   don't re-argue a decision once made. If an answer opens a new gap, ask that one follow-up.
5. **Consensus before filing.** Restate the design in a few numbered points and file only after
   the user's explicit agreement ("ok", "agreed"). An open point is not agreed by silence. A
   plain technical defect found on the way (a missing label, a build message) is filed directly;
   agreement is for product and design choices.
6. **File** (§2), report, and continue with the next proposal.
7. **Put off, not filed.** A proposal the user defers or that stays undecided goes into
   `doc/ideas.md` (create it with the first entry; not an issue, so no implementing agent takes
   it): the user's words, today's evidence with `file:line`, the open questions with the
   proposals made. When it is agreed and filed, remove the entry.

## 2. Issues

- **Separate issues for separable things** (a parser building block versus the document type
  that uses it; the model change versus the view on it; a spike versus the decision it informs),
  with dependencies stated ("depends on #12") and listed in a comment on the parent. Name the
  roadmap phase of `README.md` the issue belongs to; when a filed issue covers a roadmap line,
  the roadmap keeps the line and gains the issue number.
- **Body** — write it to a file in the scratchpad and pass `--body-file`:
  - *Motivation*: the user's words, quoted.
  - *Today*: the evidence with `file:line`.
  - *Design*: the decisions of the discussion, each as a statement — types and attributes with
    their English identifiers and both labels, what is stored and what is derived, the checks and
    what the inbox shows when one fails, access rights, migration of existing data.
  - *Rejected alternatives*, with the reason.
  - *Acceptance*: what proves it done — unit tests with exact values (the postings, Σ `value` =
    0, the snapshot balance reproduced), a second layout variant for a parser block, a browser
    check for a view.
  - *Out of scope*.
- **No personal financial data in an issue.** The repository is on GitHub: no account or depot
  number, name, real amount or excerpt of a real document. Describe the layout and use invented
  values; say which fixture file on the user's machine shows the case, by name only.
- **Product, not one household.** The user's own documents and banks are evidence of a need,
  never the specification: a design holds for a second bank and a second user, or it says why
  not.
- **Cross-check before filing.** Compare the written body with the agreed points and remove
  anything the user did not agree to. What came up but was not decided goes under *Out of scope*
  as "not decided", never into the design.
- **The report after filing** gives the issue's number and link and its content in plain words:
  what it does, in a few points, not just the title.
- Labels: the repository's existing ones only (`enhancement`, `bug`, `question`,
  `documentation`); don't invent new ones.
- Reread each body before filing; fix a slip right after filing with `gh issue edit`.

## 3. Supervising the implementing agent

When the user asks to "keep an eye on" an implementing session (another Claude session on this
machine):

- **Address it** by the `from` of its messages (or the name `ListAgents` shows); its transcript
  is `~/.claude/projects/-home-haui-devel-finanzen/<session-id>.jsonl`. Read the tail of the
  transcript with a short `python3 -I` filter (last assistant texts and tool calls) instead of
  guessing what it is doing.
- **Answer design questions from the round's decisions**: the issues, their decision comments,
  the README. Check the code before answering. Answer with a numbered decision per question and
  the reason; then record the same decisions as a comment on the issue, so they survive both
  sessions.
- **When you cannot decide** (it is genuinely the user's call): tell the agent to note the
  question in the issue, park only the part that depends on it, and continue with work that does
  not; then bring the question to the user.
- Status notices that need nothing get no message; just keep watching.
- When it reports its queue empty: check `gh issue list`, and report to the user what was
  delivered (with commits), what waits on the user, and any discrepancy in its report (an issue
  number that does not match the issue's title).

## 4. Standing constraints

Never delete outside the scratchpad, and never `tmp/` (the developer database). A real bank
document is analyzed in the scratchpad only and never committed. "No confirmation question at the
end of a turn" holds for everything except filing: an issue waits for the user's agreement
(§1.5); the question then is the design question, with a recommendation, never "shall I file it?"
alone.
