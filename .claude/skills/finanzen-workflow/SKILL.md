---
name: finanzen-workflow
description: The working method for developing the Finanzen TopLogic app (double-entry bookkeeping fed by parsed bank documents) — the operating loop over the GitHub issues, reproduction before dispatch, sub-agent briefs, adversarial probe reviews, the verification gate (the full test run, which is skipped by default), the run loop against the local app with browser checks, the commit discipline, TopLogic-gap bookkeeping, and the model/parser/privacy doctrines. Load at the start of any session doing feature or bug work on this repository.
---

# The Finanzen working method

This skill is the meta-knowledge of how a session on this repository should run. It complements,
never duplicates, `CLAUDE.md` (build facts, architecture, conventions) and `README.md` (German:
vision, architecture, data model overview, roadmap, design principles). Read both first. The
GitHub issue tracker at `haumacher/finanzen` is the work queue (§1); the direction is the roadmap
in `README.md`. A roadmap item becomes work when it is an issue (skill `finanzen-spec-round`).

The product is the TopLogic app in the repository root. `java-spike/` and the Python scripts are
spikes (CLAUDE.md, "Scope"): their parser building blocks move into the app, the spikes themselves
are not extended.

## 1. The operating loop

Work is a pipeline, not a pile:

0. **Engine upgrade — only when the user asks for it.** Do not look for a newer TopLogic version
   at the start of a session. A requested upgrade is a package of its own, done with the skill
   `tl-claude-tools:tl-upgrade`; afterwards go through `doc/tl-todo.md` (§8, if it exists), undo
   the workarounds whose fix has shipped, re-run the gate with a clean build (§4), and tell the
   user which entries remain.
1. **Intake**: user reports (chat, screenshots, a parser result that is wrong, GitHub issues) and
   the open issues (`gh issue list`). Bugs outrank queued features. Triage every new issue with a
   diagnosis comment *before* fixing; use the repository's labels (`bug`, `enhancement`,
   `question`, `documentation` — the GitHub defaults; do not invent new ones without the user).
2. **Reproduce before dispatching.** A parser or booking report gets a headless reproduction
   first: a JUnit test against an artificial fixture (§8, "Personal financial data"). A UI or
   model report gets a look at the running app (§7) — a Playwright snapshot, not a guess from the
   XML. Know whether it is a real bug, an engine gap, or your own probe error before an agent
   burns tokens.
3. **Dispatch** one sub-agent per coherent package (§2) when the package is large enough to be
   worth a brief; a small change you do yourself. Sequential by default (§3).
4. **Review with a novel probe** (§4). Non-negotiable for anything that parses, books or computes.
5. **Gate** (§5), **commit and push** (§6), **restart the app and check it** (§7), close the issue with the
   fixing commit plus a summary comment naming the regression test.
6. **Loop back to step 1 — in the same turn.** A closed issue is the start of the next package.
   Re-read `gh issue list` and take the next actionable issue without waiting for the user.
   Anything you defer becomes an issue (or, for an engine gap, a TL ticket plus a
   `doc/tl-todo.md` entry), so a crashed session loses nothing.

**When a pass ends.** A pass ends only when the issue list holds nothing actionable. These are
*not* reasons to end the turn: a package was committed; the work "reached a good checkpoint"; the
session has run long (the context is summarized automatically); the next issue is large or touches
the model; a background agent is still running. An issue that needs a decision from the user gets
the question as a comment (the options and a recommendation); skip it and take the next one. If
the decision has a sensible default, take the default, say so in the issue, and implement it.

An issue is not actionable only if it waits on something outside the session: an answer the user
has to give (asked in the issue), an upstream TopLogic fix (recorded in `doc/tl-todo.md`), or a
real bank document only the user has. The final message of a pass lists every open issue that
remains with the one reason it is not actionable.

## 2. Agent briefs — what makes them work

Run agents in the background; you are notified. A brief that produces a good delivery contains,
in order:

- **Grounding**: "Read CLAUDE.md and the README sections <named>. Study <the specific model
  types, config files, classes and tests that are the behavioral contract>." Name where the work
  lives — `WEB-INF/model/finanzen.model.xml` (the model), `conf/finanzen.conf.config.xml`
  (bundles, migration module, access rights), `conf/resources/model.finanzen.messages_{de,en}.properties`
  (labels), `java-spike/src/main/java/de/haumacher/finanzen/parser` (the building blocks to move)
  — and **whether the model file is in scope**. For an engine feature the brief says: read the
  developer article first with the tl-mcp tools (`list_docs`, `read_doc`) and load the matching
  reference skill (`tl-model`, `tl-layout`, `tl-script`, `tl-data`).
- **The task as design intent**, not implementation orders, with the load-bearing decisions made:
  what the model stores versus what a derived attribute computes, what a parser extracts versus
  what a plausibility check verifies, what is booked versus what goes to the inbox. Quote the
  user's own words where they designed the feature.
- **Fixtures embedded verbatim** as required regression tests: the text of the document region,
  the expected postings, the expected balance. Artificial data only (§8).
- **Explicit acceptance tests** with exact values: the postings of a transaction and that Σ
  `value` = 0; `amount` versus `value` for a security posting; the snapshot balance the postings
  must reproduce; the labels in `de` and `en`. "Parse → book → sum the postings → equals the
  document's total" belongs in almost every parser brief; "a document that fails a check is not
  booked and shows up with its reason" in every brief that touches booking.
- **The build discipline block**:
  - The test gate is one command and fast: `mvn install -DskipTests=false`. **Without
    `-DskipTests=false` nothing runs and the build is green** (the TopLogic parent skips tests by
    default). Measured on 2026-12-07: `mvn test -DskipTests=false` takes 11 s for 14 tests, all
    of them engine conformance checks — the app has no tests of its own yet. Measure a new test
    against that; a test class over 5 s names the reason in its javadoc.
  - The suite is `test.TestAll` from the engine. Since 8.0.0-rc1 it collects every `TestCase`
    in the test tree (also the stub `haumacher.de.finanzen.TestApp`); new tests go under
    `src/test/java/test/...` (package `test.haumacher.de.finanzen...`).
  - While iterating, `-Dtest=<Class>` is fine; the gate before a commit is the full suite.
  - Unused imports fail the build (checkstyle runs in the `validate` phase of every build).
  - A run whose inputs did not change is not repeated "to be sure". Batch independent lookups.
- **The standing rules block**: all existing tests green; UTF-8 with umlauts written directly;
  the copyright header `Copyright (c) <creation year> haumacher.de. All Rights Reserved` in every
  Java file (`TestComment` checks it); English identifiers, every display text in both message
  bundles; enum-typed attributes are `<reference>`; generated code is never hand-edited; do NOT
  commit; **nothing half-done — cut whole items only and report every cut**; an engine limitation
  is not silently worked around: name it in the report (§8).
- **Ask for a report**: mechanism chosen and why, alternatives rejected, cuts, engine gaps hit,
  test count before/after. A vague report predicts a vague delivery.

**Reworks go back to the same agent** via SendMessage with the failing probe and the demand: *fix
it generally, not to the probe*. If several rework rounds fail, question the design, not the
tests.

**Stalled agents and crashes.** A quiet transcript with a busy `java` process is a TopLogic build
booting its service stack, not a stall. On real silence, nudge via SendMessage ("Resume exactly
where you left off: <last visible step>"); if it stays frozen, take the remainder over — its
uncommitted work is in the tree (`git status`, then run the tests before redoing anything). After
a crashed session, the transcripts are in `~/.claude/projects/-home-haui-devel-finanzen/`; the
app does not survive a crash (§7), and `gh issue list` may hold untriaged reports.

## 3. Concurrency — the rules

- **Never let two agents edit the same file.** When parallelizing, write an explicit FILE
  BOUNDARY paragraph into *both* briefs ("do not touch X, Y; if you must, STOP and report").
- **There is one model file and one of each message bundle.** Almost every feature touches them,
  so parallel work is rare here: the model has one writer per round, and that writer is in the
  main tree.
- **One tree means one `target/` and one `tmp/`.** Concurrent `mvn` runs in one tree collide.
  A second agent gets its own git worktree (`git worktree add -b <branch> <scratchpad>/wt-x HEAD`)
  and runs `mvn test -DskipTests=false` there, never `install`, so it cannot overwrite the
  artifact in `~/.m2`.
- A commit made while an agent has uncommitted work in the tree is **selective**
  (`git add <files>`, then check `git diff --cached --stat`).
- A merge is not gated by the commits it merges: run the gate on the merged tree.

## 4. The probe review (the quality mechanism)

After a delivery reports done and before committing: **write a test the agent never saw**,
composing the new feature with what exists — the same document parsed twice, a second layout
variant of the same document type, a transaction in a security account (`amount` in shares,
`value` in EUR), a snapshot that does not match, a label read in `de` and `en`, an account
without a parent. Good probes ask "is the mechanism general?" not "does the happy path work?".
Keep passing probes as permanent tests (`Test<Feature>Probe`, under `src/test/java/test/...`).

**Expect your own probes to be wrong first.** Check these before blaming the delivery:

- **Nothing ran.** `mvn test` without `-DskipTests=false` is green with zero tests. Read the
  `Tests run:` line, not the banner.
- **The test is not in the suite.** `TestAll` collects classes extending `TestCase` (§2); check
  the surefire report (`target/surefire-reports/TEST-test.TestAll.xml`) for the class name.
- **Hygiene failures look like feature failures.** `test.TestAll` runs the engine's conformance
  checks (switched on in `src/test/webapp/WEB-INF/conf/finanzen.test.config.xml`): the copyright
  comment, normalized layouts, JSP content. Fix the hygiene, then judge the feature.
- **A known build message.** `Resource check: Not normalized` for the two model bundles is
  haumacher/finanzen#1 (open): the build still succeeds, the bundles are hand-structured on
  purpose until that issue is decided. Do not run `tl:normalize` on them in passing.
- **Stale classes after an engine upgrade or a merge.** The incremental compile does not
  recompile a class whose dependency changed its signature; a `NoSuchMethodError` in a test is
  this trap. The gate after a version change or a merge is `mvn clean install -DskipTests=false`.
- **Access rights.** Access is deny-by-default (CLAUDE.md): an empty view for a non-admin user,
  or a derived attribute that reads as `null` without a person, is rights, not the feature.
- **The app shows the old state.** A running app does not pick up changed Java, model XML or
  configuration; rebuild and restart before probing the UI (§7).
- **TopLogic build output bypasses `-q`.** Filter with
  `grep -E "^\[ERROR\]|Tests run:|BUILD (SUCCESS|FAILURE)"` instead of `-q` or `tail`.
- **The Bash tool resets its working directory between calls.** Use absolute paths or one `cd`
  per command.

When a probe legitimately fails: send it back (§2). When it exposes something deeper than the
package (a model gap, a parser that loses information), fix small ones yourself with a regression
test, spawn a package for large ones, and when the cause is the engine, record it (§8). Two
classics to stay paranoid about: a document that is booked although a check failed, and a number
that is stored where it should be recomputed from the postings.

## 5. The verification gate (before every commit)

```bash
mvn -B install -DskipTests=false 2>&1 | grep -E "^\[ERROR\]|Tests run:|BUILD (SUCCESS|FAILURE)"
git status --short        # only the files of this change; nothing from fixtures/, tmp/, .playwright-mcp/
```

All green or no commit (the two `Not normalized` lines of #1 are the known exception). If the
model changed, also start the app once on the developer database (§7): the model upgrade at
startup is part of the proof. Never trust a green result from a tree with foreign uncommitted
edits; check `git status` first.

## 6. Committing

- **Commit and push every time** (standing directive of the user, 2026-12-07): every finished
  change is committed and pushed to `origin` in the same turn, without asking.
- **No pull requests; merge back to `master` when a job or issue is completed.** The user works
  alone on this repository, so the probe review (§4) and the gate (§5) are the review. A small
  job is committed on `master` directly. A job that leaves the tree broken for a while (an engine
  upgrade, a model rework) gets a short-lived branch, pushed as it goes; when it is done, merge it
  into `master` (fast-forward where possible), run the gate on the merged tree unless the merge
  was a fast-forward of a gated tree, and push `master`. `Closes #N` in the body closes the issue.
- House style, read from the log: a one-line title in the imperative naming the change ("Upgrade
  TopLogic 8.0.0-alpha13 -> 8.0.0-rc1"), then the why in prose or a short list of what was applied,
  with the TL ticket numbers where an engine change was the reason, ending with the
  Co-Authored-By line from the harness rules.
- There is no CI: the local gate is the only gate.
- The agents don't commit; you do, after review. A model change, its labels in both bundles and
  the README model overview ride the same commit (CLAUDE.md); once wrappers are generated, so do
  they.

## 7. The run loop

Start, stop and restart the app with the skill `tl-claude-tools:tl-app` (module path: the
repository root; it must run outside the sandbox). It picks a free port and prints the `url:` —
read it instead of assuming 8080, which another TopLogic app on this machine often holds. The
context path is `/finanzen`; the login on a fresh database is `root` / `root1234`.

- **`tmp/` is the developer database, and it is the user's** (`tmp/h2.mv.db`, `tmp/app-data`).
  It survives restarts, which is what you want. Never delete it. When a model change cannot be
  migrated, **ask first**, then move it aside (`mv tmp tmp.bak-<timestamp>`) so the old state
  stays restorable.
- The app does not hot-reload; after a change, rebuild and restart it.
- Delegate the browser interaction to a Playwright sub-agent with a self-contained brief (URL,
  login, path to the view, steps, expected outcome per step) and prefer `browser_snapshot` over
  screenshots, as the `tl-app` skill describes. The Playwright MCP writes into the repository
  root (`.playwright-mcp/`): add files to a commit by name, never `git add -A`.
- Check a UI change as `root` and, where it shows data, as a non-admin member of group `user`.
- Tell the user the commit hash and what to try. Never leave a broken build running, and stop an
  app you started when the pass ends (note its pid; a forgotten Maven JVM keeps about 1 GB).

## 8. Model, parser and engine doctrines (enforce in every brief and review)

- **The document is the source of truth.** Aggregated numbers (balances, positions) are
  recomputed from the postings at any time; a stored aggregate is a reference value to validate
  against (`Snapshot`), never the number the app shows as the truth.
- **Double entry.** Every transaction balances: Σ `value` of its postings is 0. The model does
  not enforce this yet (it is only tooltip text); whatever books a transaction must check it.
- **Stop the line.** A parser check that fails, an unbalanced transaction and a snapshot mismatch
  go to the inbox with a visible reason. Nothing is booked silently, and nothing declines
  silently.
- **Deterministic in the hot path.** No LLM and no online service between upload and booking. An
  LLM only proposes a parser script for a document that failed to parse, and the user
  reviews it.
- **Building blocks before monoliths, data instead of code.** The blocks are Java primitives
  exposed as TL-Script functions; a parser is one side-effect-free TL-Script expression per
  document type that returns fields, proposed postings and named checks, and a generic Java
  step books the result or sends it to the inbox (README, "Parser als Komposition aus
  Bausteinen"; decided 2026-12-07). A fix shaped like one bank's document is not done. A new
  block is proven on at least two document layouts.
- **The model XML is the single source of truth.** English identifiers; every type, attribute
  and classifier has a label and a tooltip in both bundles; the README model overview is kept in
  sync. `Document.documentType` stays a free-form string. Wrappers, once generated, are never
  hand-edited.
- **Personal financial data never leaves the machine.** `fixtures/` is gitignored and holds real
  bank documents (it may be absent in a checkout). Nothing from a real document — account and
  depot numbers, names, amounts, ISIN positions, a text excerpt — goes into a commit, a test, an
  issue, a TL ticket or a sub-agent brief that is sent anywhere else. Tests use artificial
  fixtures that reproduce the *layout* with invented values and say so in their name. A real
  document is analyzed in the scratchpad only.
- **The UI is React** (decided by the user on 2026-12-07): views of the engine's view layer under
  `WEB-INF/views/`, starting from the shell overlay `app.view.xml`. No classic layouts; the
  classic modules are not on the classpath. Read the `view-layer/...` developer articles
  (`list_docs`, `read_doc`) before a UI package.
- **Engine gaps are bookkept, never buried.** When the TopLogic engine cannot do something or has
  a proven defect: (1) search the TL Trac before filing (`search_tickets`, several queries, in
  English and German, without a status filter) and reference an existing ticket instead of filing
  a duplicate; a new ticket stands on its own in the engine's terms, with a minimal generic
  reproduction and no reference to this app; (2) work around it **only if the workaround is
  minimal and the user asked for one** — otherwise leave the problem visible; (3) record the
  ticket number and the workaround in `doc/tl-todo.md` (create it with the first entry) with a
  **When fixed:** line saying what to remove. A workaround without a ticket, or a ticket without
  an entry, is not done.
- **Decisions live in issues, commit messages and the README.** The commit message is the
  as-built note, the issue comment is the rationale; deliberate cuts become issues, never
  silence.

## 9. Working with this user

They are an expert (Java, software architecture) and the author of both this app and the
TopLogic engine it runs on. Their feature sketches are usually complete designs — restate the
design back crisply, adopt it, credit it in the commit message. Their reports (a screenshot, a
wrong number, a document that did not parse) become regressions, with the personal data replaced
by invented values. When an engine defect blocks the app, they may fix it upstream: report it as
a TL ticket (§8) and move on. When they overrule a recorded decision, the reversal is documented
in the issue, not litigated. Answer their questions with the mechanism, then the plan. Run
notices include the commit hash and what to try.
