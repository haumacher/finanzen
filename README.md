# Finanzen

Persönliche Finanzverwaltung, die sich aus hochgeladenen Quelldokumenten
(Bank-PDFs, CSV-Exporte, Abrechnungen) speist und daraus Konten, Depots und
Cashflows rekonstruiert.

## Vision

Statt Buchungen manuell einzutippen oder einer Software blind zu vertrauen,
ist die **Quelle der Wahrheit** der Stapel an Dokumenten, die Banken und
Broker ohnehin liefern. Die App:

1. **archiviert** Dokumente strukturiert nach Quelle/Konto/Zeitraum,
2. **extrahiert** strukturierte Daten daraus (Käufe, Verkäufe, Dividenden,
   Saldi, …),
3. **rekonstruiert** Konten und Depots als Aggregat über die extrahierten
   Events,
4. **verifiziert** das Aggregat gegen periodische Snapshot-Dokumente
   (Bestandsauszüge, Kontoauszüge).

Wenn die Aggregation aus Events nicht zum Snapshot passt, fehlt ein Dokument
oder ein Parser ist kaputt — beides muss sichtbar gemacht werden, nicht
stillschweigend übergehen.

## Kernarchitektur

### Event Sourcing als Datenfundament

Jedes Quelldokument liefert ein oder mehrere **kanonische Events**:

| Dokumenttyp | Event(s) |
|---|---|
| Wertpapierabrechnung Kauf | `+Stück, −Geld` |
| Wertpapierabrechnung Verkauf | `−Stück, +Geld` (ggf. mit Steuer-Events) |
| Ausschüttung / Dividende | `+Geld` (oder `+Stück` bei Thesaurierung) |
| Bestandsdetails | **Snapshot zur Validierung** (kein Event) |
| Kontoauszug Giro | Geldfluss zur Verprobung der Abrechnungs-IBAN |

Konten- und Depotstände sind zu jedem Zeitpunkt das Aggregat über die Events
bis zu diesem Zeitpunkt. Snapshots sind reine Konsistenzanker:
`Σ Events bis Stichtag ≟ Snapshot`.

### Parser als Komposition aus Bausteinen

PDFs aus Banken sind layout-formatiert, nicht strukturiert. Ein Parser ist
**kein monolithisches Stück Code pro Dokumenttyp**, sondern eine
deklarative Komposition aus kleinen, getesteten Bausteinen — analog zu
TL-Script-Funktionen in TopLogic.

```
PDF ──► Glyphen + Positionen
        │
        ▼
   Anker-Suche  (findFirst, findFirstAfter)
        │
        ▼
   Regionen     (Region.builder().topOf(...).bottomOf(...))
        │
        ▼
   Region-Text  (TextRuns → Zeilen)
        │
        ▼
   Felder       (Label-Value-Parser)
        │
        ▼
   Werte        (parseMoney, parseDateDe, parseIsinWkn, …)
        │
        ▼
   Validation   (Σ Felder erfüllen Plausibilitätsausdruck)
        │
        ▼
   Kanonisches Event
```

Ein konkreter Parser ist dann eine Konfiguration — versionierbar,
persistierbar, im Editor anpassbar:

```xml
<parser type="ing-wertpapierabrechnung">
  <region name="main">
    <topAnchor>"Wertpapierabrechnung"</topAnchor>
    <bottomAnchor>"Valuta"</bottomAnchor>
    <bottomOffset>1 line</bottomOffset>
  </region>
  <field name="orderNumber" label="Ordernummer" type="string"/>
  <field name="isin" label="ISIN (WKN)" parser="parseIsinWkn.isin"/>
  <field name="quantity" label="Nominale" parser="parseQuantity.amount"/>
  ...
  <validation>quantity * price ≈ grossValue (±0.01)</validation>
</parser>
```

### LLMs nur am Rand, nie im Hot Path

Zur Laufzeit werden **keine LLMs** für technisch erzeugte (nicht-OCR)
Dokumente eingesetzt. Stattdessen:

- **Standardfall**: das Dokument wird vom passenden Konfig-Parser zerlegt,
  Plausibilität geprüft, Events erzeugt.
- **Fehlerfall** (kein Parser passt oder Plausibilität bricht): ein LLM
  bekommt das Dokument plus den Bausteinkatalog und schlägt vor:
    - eine **neue Parser-Konfig** für einen unbekannten Dokumenttyp, oder
    - eine **Anpassung** einer bestehenden Konfig (Label-Variante, neue
      Spalte, verschobene Region).
- Der Nutzer reviewt und akzeptiert die Konfig — sie geht in die
  versionierte Konfig-Sammlung über.

Damit ist der laufende Betrieb deterministisch, kostenlos, schnell. LLMs
unterstützen die Wartung, ersetzen sie nicht.

### Parser-Marketplace

Konfig-Parser sind reine Daten und enthalten keine Geheimnisse —
Nutzer derselben Bank können sie teilen. Geplant: ein einfacher
Konfig-Katalog (Git-Repo oder Server) pro Institut. Updates kommen als
neue Versionen rein, nicht als App-Releases.

## Plausibilität als Sicherheitsnetz

Jeder extrahierte Datensatz wird gegen Plausibilitätsausdrücke geprüft. Für
eine Wertpapierabrechnung z.B.:

- `quantity × price ≈ grossValue` (mit Toleranz wegen Rundung)
- `grossValue + Σ adjustments == netTotal`
- Datums-Konsistenz: `executionDate ≤ valueDate`

Schlägt eine Plausibilität fehl, gilt das Dokument als **unparsed**. Es geht
in eine Inbox-Queue, nicht stillschweigend in den Event-Stream. Das gilt
gleichermaßen für regel- und LLM-basierte Extraktion.

## Datenmodell (Skizze)

```
Document
  ├─ source (ING, DKB, …)
  ├─ type (Wertpapierabrechnung Kauf, Bestandsdetails, …)
  ├─ originalFile (Hash, Pfad)
  ├─ parsedAt
  ├─ parserConfig (Referenz auf Konfig-Version)
  └─ extracted: StructuredFields

Event   (abgeleitet aus Document)
  ├─ kind: Buy | Sell | Cash | Dividend | Fee | Tax
  ├─ at: date
  ├─ account: AccountId
  ├─ instrument: InstrumentId (für Wertpapier-Events)
  ├─ qtyDelta, cashDelta
  └─ sourceDocument: DocumentId

Account
  ├─ kind: Giro | Depot | …
  ├─ id (z.B. IBAN, Depot-Nr.)
  ├─ owners: List<Person>
  └─ events: Stream<Event>

Snapshot (zur Validierung)
  ├─ at: date
  ├─ account: AccountId
  ├─ holdings: Map<InstrumentId, Quantity>
  ├─ totalValue
  └─ sourceDocument: DocumentId
```

## Tech-Stack (Zielbild)

- **JVM**: Java (TopLogic als Plattform plausibel — passt zu Bausteine-als-
  Konfig und Komposition über TL-Script).
- **PDF**: Apache PDFBox (Default-Stripper liefert deutlich saubereren Text
  als Python-Alternativen; `PDFTextStripperByArea` für regionsbasierte
  Extraktion; eigene Stripper-Subklasse für Glyph-Positionen).
- **Storage**: noch offen (relationale DB für Aggregate, Dateisystem für
  Original-Dokumente, Event-Stream als Append-Only-Tabelle).
- **UI**: noch offen.

## Status

| Bereich | Stand |
|---|---|
| Datenmodell-Skizze | erste Iteration (siehe oben) |
| Parser-Bausteine Java | `PageText`, `Region`, Anker-Suche, Region-Text-Rekonstruktion |
| Parser ING-Wertpapierabrechnung (Java) | funktioniert für 2 Layout-Varianten |
| Parser ING-Bestandsdetails (Python) | funktioniert für 1 Beispiel |
| Plausibilitätsprüfung | Basis-Checks in beiden Parsern |
| Deklarative Konfig (XML/JSON) | noch nicht angefangen |
| Event-Store | noch nicht angefangen |
| App-Skelett | noch nicht angefangen |

### Repo-Struktur

```
finanzen/
├── README.md                       # dieses Dokument
├── fixtures/                       # Beispiel-PDFs (gitignored)
│   ├── bestandsdetails.pdf
│   ├── kauf.pdf
│   └── kauf2.pdf
├── parse_ing_bestand.py            # Python-Spike Bestandsdetails
├── parse_ing_kauf.py               # Python-Spike Wertpapierabrechnung
├── inspect_pdf.py                  # pdfplumber-Inspektor
├── .venv/                          # Python-Umgebung (gitignored)
└── java-spike/                     # JVM-Implementierung
    ├── pom.xml
    └── src/main/java/de/haumacher/finanzen/
        ├── IngKaufParser.java        # Wertpapierabrechnungs-Parser
        ├── PdfTextSpike.java         # Strategie-Vergleich (Default vs. Tuned vs. Custom)
        ├── PageLayoutDump.java       # Glyph-Positionen ausgeben (Diagnose)
        └── parser/
            ├── PageText.java         # TextRuns, Anker-Suche, Region-Text
            └── Region.java           # fluent Region-Builder
```

## Roadmap

### Phase 1 — Parser-Fundament (in Arbeit)
- [x] Spike PDFBox vs. pdfplumber, Entscheidung pro JVM/PDFBox
- [x] Bausteine `PageText`, `Region`, Anker-Suche
- [x] ING-Wertpapierabrechnung (Kauf) gegen zwei Layout-Varianten robust
- [ ] X-Anker-Bausteine: `Column.aroundAnchor(...)` für die drei Spalten
- [ ] `FieldExtractor`-Baustein: Label-Value-Mapping als wiederverwendbarer Baustein
- [ ] `Validator`-Baustein: Plausibilitätsausdruck als Daten (statt Code)
- [ ] Deklarative Parser-Konfig (XML oder JSON) — Java-Parser nur noch Interpreter

### Phase 2 — Mehr Dokumenttypen
- [ ] ING-Wertpapierabrechnung Verkauf (Steuer-Adjustments)
- [ ] ING-Ausschüttung / Dividende
- [ ] ING-Bestandsdetails Multi-Position (Snapshot mit allen Depot-Positionen)
- [ ] ING-Kontoauszug Giro
- [ ] Mindestens eine zweite Bank (DKB / Comdirect) zur Validierung der
  Bausteinabstraktion

### Phase 3 — Event-Store + Aggregation
- [ ] Datenmodell finalisiert (Account, Event, Snapshot, Document)
- [ ] Storage-Schicht (DB-Schema + Dokumenten-Ablage)
- [ ] Aggregator: aus Events Depot-/Kontostand zum Stichtag berechnen
- [ ] Snapshot-Validierung: `Σ Events ≟ Snapshot`-Pipeline
- [ ] Inbox für unparsed/inkonsistente Dokumente

### Phase 4 — UI + Tooling
- [ ] Document-Upload + Erkennungs-Pipeline
- [ ] Depot- und Konto-Ansichten
- [ ] Parser-Konfig-Editor (deklarative Bausteine zusammenklicken)
- [ ] LLM-Assist: aus unbekanntem Dokument einen Konfig-Entwurf generieren,
      Nutzer reviewt
- [ ] Konfig-Sharing / Marketplace (Konfig-Katalog pro Institut)

## Designprinzipien

- **Quelle der Wahrheit ist das Dokument.** Aggregierte Zahlen werden
  jederzeit aus den Events neu berechnet.
- **Deterministisch im Hot Path.** Kein LLM, kein Online-Service zwischen
  Upload und Event-Store.
- **Stop-the-Line bei Plausibilitätsfehlern.** Lieber unparsed in einer Inbox
  als stillschweigend falsche Zahlen.
- **Bausteine vor Monolithen.** Jeder Parser ist eine Komposition aus
  wenigen, gut getesteten Funktionen.
- **Konfig statt Code.** Parser sind Daten, nicht Compile-Units. Damit
  versionierbar, teilbar, durch LLM einmalig generierbar.
