# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Scope

The product is the **TopLogic application** in the repository root (`pom.xml`, `src/`). Everything else is a prototype or throwaway spike and should not be extended unless explicitly asked:

- `java-spike/`: standalone PDFBox parser spike (`PageText`, `Region`, `IngKaufParser`). Its building blocks are meant to move into the app later.
- `parse_ing_*.py`, `inspect_pdf.py`: Python/pdfplumber spikes.
- `fixtures/`: sample bank PDFs/CSVs. Gitignored because they contain personal financial data, so never commit them.

`README.md` (German) describes the vision, architecture, and roadmap in detail. Read it before you make design decisions.

## Build & Run

Maven project with parent `com.top-logic:tl-parent-app:7.10.2` (Java 17, generated from `tl-archetype-app`).

```bash
mvn install                 # build + tests, produces target/finanzen-1.0-SNAPSHOT-app.war
mvn test -Dtest=TestApp     # run a single test class
```

The Eclipse launch configs in `bin/launch/` define the dev tooling. Each one runs on the Maven classpath:

- **Start Finanzen**: main class `com.top_logic.ide.jetty.Bootstrap`, args `-port 8080 -contextPath /finanzen`. The app is then served at `http://localhost:8080/finanzen/`. Local dev uses H2 (`deploy/local/.../metaConf.txt` → `db-h2.xml`, `devel-h2.xml`).
- **Generate finanzen**: `com.top_logic.element.model.generate.WrapperGenerator -out src/main/java -languages de,en -module finanzen`. It generates Java wrapper interfaces/impls for the model into `haumacher.de.finanzen.model[.impl]` (package binding declared in the model file). No wrappers are generated yet.
- **Test Finanzen**: JUnit 3 (`test.TestAll`) with `-Dtl_developerMode=true`.

## Architecture (TopLogic app)

Everything is declarative configuration under `src/main/webapp/WEB-INF/`:

- `model/finanzen.model.xml`: **the** data model (module `finanzen`). It implements double-entry bookkeeping: `Account` (hierarchical, typed Asset/Liability/Income/Expense/Equity, optionally bound to an `Instrument`), `Transaction` with composite `Posting`s (Σ `value` must be 0), `Document` (source file + parse status), and `Snapshot`/`SnapshotPosition` (reference balances for validation). A posting carries both `amount` (in the account's commodity: EUR or number of shares) and `value` (EUR). This file is authoritative. Keep the model overview in `README.md` in sync when you change it.
- `autoconf/model.finanzen.config.xml`: registers the model with `DynamicModelService` and the `model.finanzen.messages` bundle. Files in `autoconf/` load automatically in alphabetical order. Don't use order-dependent directives (`config:override`, `config:position`) there.
- `conf/finanzen.conf.config.xml`: app-level config (the `finanzen.app-messages` bundle, the migration module `finanzen`, the DB schema `kbase/finanzenMeta.xml`). It is referenced from `conf/metaConf.txt`.
- `conf/resources/model.finanzen.messages_{de,en}.properties`: labels and tooltips for every type, attribute, and enum classifier (`model.finanzen.<Type>[.<attr>][.tooltip]`).
- `layouts/finanzen/`: UI layouts (still empty, so the app currently shows default layouts).
- `kbase/migration/finanzen/`: DB migration scripts (empty so far).
- `data/*.objects.xml`: initial data that is imported at startup.

## Conventions and pitfalls

- **English identifiers, localized labels**: types, attributes, and enum classifiers in the model are English. All display text goes into the message bundles. When you add or rename anything in the model, update both `messages_en` and `messages_de`.
- `model.finanzen.messages_de.properties` is **ISO-8859-1** encoded (umlauts as Latin-1 bytes). Keep that encoding when you edit it. Don't convert it to UTF-8.
- **Enum-typed attributes must be `<reference>`, not `<property>`**. TopLogic classifiers are TLObjects, so `<property type="finanzen:SomeEnum">` causes a `ClassCastException` in `DynamicModelService` at startup.
- `Document.documentType` is deliberately a free-form string (e.g. `"ING:Wertpapierabrechnung"`), not an enum. This lets new bank/document types be added without model changes.
- Design principles from the README that constrain implementation:
  - No LLMs in the runtime parsing path. LLMs only propose parser configs when parsing fails.
  - Plausibility failures (parser checks, unbalanced transactions, snapshot mismatch) go to an inbox. They are never silently booked.
  - Parsers should be compositions of small building blocks and are ultimately declarative config, not monolithic code per document type.
