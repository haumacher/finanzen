# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Scope

The product is the **TopLogic application** in the repository root (`pom.xml`, `src/`). Everything else is a prototype or throwaway spike and should not be extended unless explicitly asked:

- `java-spike/`: standalone PDFBox parser spike. Its blocks `PageText` and `Region` have moved into the app (`haumacher.de.finanzen.parser`); the monolith `IngKaufParser` stays as the reference for the ported script. It is a separate Maven project (Java 17, package `de.haumacher.finanzen`; the app uses `haumacher.de.finanzen`), not a module of the root POM.
- `parse_ing_*.py`, `inspect_pdf.py`: Python/pdfplumber spikes.
- `fixtures/`: sample bank PDFs/CSVs. Gitignored because they contain personal financial data, so never commit them or quote them in issues. The directory may be absent in a checkout.

`README.md` (German) describes the vision, architecture, and roadmap in detail. Read it before you make design decisions.

## Build & Run

Maven project with parent `com.top-logic:tl-parent-app:8.0.0-rc1` (Java 21, generated from `tl-archetype-app`). TopLogic 8 releases come from the TopLogic Nexus, declared as repository in `pom.xml`. Maven 3.8.9 or newer is required.

```bash
mvn install -DskipTests=false               # build + tests, produces target/finanzen-1.0-SNAPSHOT-app.war
mvn test -DskipTests=false -Dtest=TestApp   # run a single test class
```

Tests are **skipped by default**: without `-DskipTests=false` the build is green with zero tests. The suite is the engine's `test.TestAll` (JUnit 3). Since 8.0.0-rc1 it collects every `TestCase` in the test tree, also outside `src/test/java/test/...` (e.g. `haumacher.de.finanzen.TestApp`); new tests still go under `test.haumacher.de.finanzen...`. It also checks that every Java file starts with `Copyright (c) <year> haumacher.de. All Rights Reserved`.

Debian package (`doc/debian.md`): `mvn package -Pdebian` builds the war with H2 (deploy aspect `deploy/debian`: H2 pool, log directory `/var/log/finanzen`, secret store), `bin/build-deb.sh` packages it for Debian's `tomcat10` (`packaging/debian/`; the app is deployed and undeployed through its context descriptor, Tomcat is never restarted). A tag `vX.Y.Z` on the commit whose `pom.xml` has the version `X.Y.Z` starts the workflow `.github/workflows/debian-package.yml`, which tests, packages, publishes a GitHub release and the signed apt repository on GitHub Pages (`bin/apt-repo.sh`, suite `stable` with the newest two releases; https://haumacher.github.io/finanzen/). An upgrade of the package stops the app (not Tomcat) and backs up the database first (`packaging/debian/preinst`). The package never contains `fixtures/`, `tmp/` or a database (`bin/build-deb.sh` refuses such a war). When the app gets a `${env:tl_...}` setting, add its line to `packaging/debian/finanzen.env`.

From the command line, start the app with the `tl-claude-tools:tl-app` skill. It picks a free port, so read the URL it prints; 8080 is often taken by another app. `tmp/` holds the developer database (`tmp/h2.mv.db`): never delete it, move it aside after asking.

The Eclipse launch configs in `bin/launch/` define the dev tooling. The main ones:

- **Start Finanzen**: main class `com.top_logic.ide.jetty.Bootstrap`, args `-port 8080 -contextPath /finanzen`. The app is then served at `http://localhost:8080/finanzen/`. Local dev uses H2 (`deploy/local/.../metaConf.txt` → `db-h2.xml`, `devel-h2.xml`, `devel-secrets.xml`). The password of an existing `tmp/h2` database is no longer shipped: it comes from the secret `h2_passwd` (file `~/.top-logic/secrets/h2_passwd` with the content `password`); a new database is created without password.
- **Generate finanzen**: `com.top_logic.element.model.generate.WrapperGenerator -out src/main/java -languages de,en -module finanzen`. It generates Java wrapper interfaces/impls for the model into `haumacher.de.finanzen.model[.impl]` (package binding declared in the model file). No wrappers are generated yet.
- **Test Finanzen**: JUnit 3 (`test.TestAll`) with `-Dtl_operation_mode=development`.

## Architecture (TopLogic app)

Everything is declarative configuration under `src/main/webapp/WEB-INF/`:

- `model/finanzen.model.xml`: **the** data model (module `finanzen`). It implements double-entry bookkeeping: `Account` (hierarchical, typed Asset/Liability/Income/Expense/Equity, optionally bound to an `Instrument`), `Transaction` with composite `Posting`s (Σ `value` must be 0), `Document` (source file + parse status), and `Snapshot`/`SnapshotPosition` (reference balances for validation). A posting carries both `amount` (in the account's commodity: EUR or number of shares) and `value` (EUR). This file is authoritative. Keep the model overview in `README.md` in sync when you change it.
- `autoconf/model.finanzen.config.xml`: registers the model with `DynamicModelService` and the `model.finanzen.messages` bundle. Files in `autoconf/` load automatically in alphabetical order. Don't use order-dependent directives (`config:override`, `config:position`) there.
- `conf/finanzen.conf.config.xml`: app-level config (the `finanzen.app-messages` bundle, the migration module `finanzen`, the DB schema `kbase/finanzenMeta.xml`, and the model access rights: grants on module `finanzen` for role `SecurityStructure.user` plus role-parent rules from the top-level types to the security root). Access is deny-by-default: a new top-level type needs a `<security-parents>` rule there, a new composition part needs `<access-parent><container/></access-parent>` in the `<security-config>` there (since 8.0.0-rc1 a part no longer follows its container implicitly). `conf/metaConf.txt` lists its sibling `finanzen.conf.xml` (aliases only).
- `conf/resources/model.finanzen.messages_{de,en}.properties`: labels and tooltips for every type, attribute, and enum classifier (`model.finanzen.<Type>[.<attr>][.tooltip]`).
- `views/`: the React UI (decided 2026-12-07: views of `tl-layout-view`, no classic layouts). `app.view.xml` is a same-path overlay of the engine's application shell that names the app; sidebar items for the app's pages go into its `<section id="application">`. The pages are in `views/finanzen/` (inbox as start page, accounts, transactions, documents, instruments, snapshots, and the create dialogs). Upload and "Import / re-parse" are commands of the documents page; snapshots have no create command, they only come from documents (`Snapshot.sourceDocument` is mandatory); every page with a selection uses `<adaptive-detail>` so it works on a phone, with secondary tables in tabs inside the detail. A session without account gets only the login page (`login-view` on `ViewConfig` in `conf/finanzen.conf.config.xml`). The UI modules come from `tl-starter-react` (which also brings `tl-monitoring-view` and `tl-dev-tools`) plus `tl-layout-react-chartjs`; the classic modules (`tl-layout-formeditor`, `tl-themes-core`, ...) are not on the classpath, so a database created with them does not start any more.
- AI agents (`tl-starter-ai`, `tl-oauth-server`): the in-app assistant Albert is the sidebar page `tl-chat/albert.view.xml`; the MCP endpoint `/finanzen/mcp` for external agents is switched on in `conf/finanzen.conf.config.xml` and configured in `autoconf/com.top_logic.ai.mcp.server.MCPServerService.config.xml` (OAuth sign-in or personal access token; published tools). `autoconf/com.top_logic.ai.core.security.AiToolAccessService.config.xml` is the policy (role `SecurityStructure.user`: model/data read, data write, script, workspace), `autoconf/com.top_logic.ai.core.agent.AgentApplicationService.config.xml` the domain knowledge sent with each run; keep it in sync with the model. Provider is Anthropic; the key is the named secret `tl_anthropic_api_key` (environment or `~/.top-logic/secrets/`), never a file of the repository. Engine articles: `ai/adding-albert`, `ai/security/mcp-endpoint`.
- `parsers/<institution>/<type>.tlscript`: one TL-Script parser per `documentType` (`ING:Wertpapierabrechnung` → `parsers/ING/Wertpapierabrechnung.tlscript`), shipped with the app and changed only by redeploy; `parsers/README.md` documents the fixed result structure and the `fin*` blocks. The Java side is `haumacher.de.finanzen.parser`: the blocks, `ParserFunctions` (registered just by extending `TLScriptFunctions` with `@ScriptPrefix`, no XML) and `DocumentParser` (the parse API; it needs an interaction context). A script may call only `fin*` blocks and `DocumentParser.ALLOWED_BUILTINS`; it never books.
- **Import pipeline** (`src/main/java/haumacher/de/finanzen/importer`): `DocumentImporter` (upload with content hash and duplicate refusal, document type detection by trying every parser script, parse, one transaction per document) and `BookingStep` (checks → account resolution → booking → snapshot reconciliation; the outcome is `Document.parseStatus` plus the reasons in `parseError`, English, one per line). `ImportFunctions` exposes it to the views as TL-Script (`finImportExisting`, `finImportUpload`, `finImportRun`); these commit by themselves, so call them in an `<execute-script>` outside of `<with-transaction>`. `Fin` is the access to the model through the generic `TLObject` API (no wrappers are generated). The README section "Import-Pipeline" states the rules (what stops the line, what is created automatically, re-import); keep it in sync.
- `Transaction.balanceStatus` is computed by `haumacher.de.finanzen.ledger.BalanceStatusRule`, annotated in the model as lifecycle handler of `Transaction` and change handler of `Transaction#postings` and `Posting#value`. No view and no importer decides the status on its own.
- `kbase/migration/finanzen/`: DB migration scripts (empty so far).
- `data/*.objects.xml`: initial data that is imported at startup (none yet).

## Conventions and pitfalls

- **English identifiers, localized labels**: types, attributes, and enum classifiers in the model are English. All display text goes into the message bundles. When you add or rename anything in the model, update both `messages_en` and `messages_de`.
- All `.properties` bundles are **UTF-8** (TopLogic 8 reads and writes them as UTF-8). Write umlauts directly, not as Latin-1 bytes or `\uXXXX` escapes.
- **Enum-typed attributes must be `<reference>`, not `<property>`**. TopLogic classifiers are TLObjects, so `<property type="finanzen:SomeEnum">` causes a `ClassCastException` in `DynamicModelService` at startup.
- `Document.documentType` is deliberately a free-form string (e.g. `"ING:Wertpapierabrechnung"`), not an enum. This lets new bank/document types be added without model changes.
- A category account (fees, taxes) is found by an `AccountIdentifier` of kind `Category` whose value is the category key of the parser scripts (`fee`, `tax`), not by its name. Its first name comes from `finanzen.import.category.<key>` in the `finanzen.app-messages` bundles.
- TL-Script tests extend `BasicTestCase` and use `KBSetup.getSingleKBTest(…, ServiceTestSetup.createStarterFactoryForModules(SearchBuilder.Module.INSTANCE, ModelService.Module.INSTANCE))`; `getKBTest` expands to every database type and fails under `-Dtest`.
- Tests that create model objects extend `test.haumacher.de.finanzen.AbstractFinanzenTest` (knowledge base and model service, empty books before and after each test). A generated artificial PDF has other bytes on every generation (its creation time): generate it once per test when the content hash matters.
- A view that failed to load stays broken in the running app: after fixing a `*.view.xml` that reported a configuration error, restart the app.
- `conf/resources/missing.properties` is written by the running dev app and gitignored. Don't edit or commit it.
- **Commit and push every finished change** without asking. No pull requests: when a job or issue is completed, merge its branch back to `master` and push; small jobs go directly on `master`.
- Working method: load the `finanzen-workflow` skill for feature or bug work and `finanzen-spec-round` for a specification round.
- Design principles from the README that constrain implementation:
  - No LLMs in the runtime parsing path. LLMs only propose parser configs when parsing fails.
  - Plausibility failures (parser checks, unbalanced transactions, snapshot mismatch) go to an inbox. They are never silently booked.
  - Parsers are compositions of small building blocks: Java primitives exposed as TL-Script functions, and one side-effect-free TL-Script expression per document type that returns fields, proposed postings and named checks (decided 2026-12-07, replacing the planned XML/JSON config). A generic Java step books the result or sends it to the inbox. No monolithic code per document type.
