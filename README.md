# Finanzen

Persönliche Finanzverwaltung, die sich aus hochgeladenen Quelldokumenten
(Bank-PDFs, CSV-Exporte, Abrechnungen) speist und daraus Konten, Depots und
Cashflows rekonstruiert.

## Installation (Debian 13, Tomcat 10)

```bash
sudo curl -fsSLo /usr/share/keyrings/finanzen-archive-keyring.gpg https://haumacher.github.io/finanzen/finanzen-archive-keyring.gpg
echo "deb [signed-by=/usr/share/keyrings/finanzen-archive-keyring.gpg] https://haumacher.github.io/finanzen stable main" \
  | sudo tee /etc/apt/sources.list.d/finanzen.list
sudo apt update && sudo apt install finanzen
sudo grep tl_initial_password /etc/finanzen/secrets.env
```

Die App läuft danach im Tomcat auf `localhost:8080` unter `/finanzen/view/`; das Paket startet den
Tomcat nie neu. Anmeldung als `root` mit dem bei der Installation erzeugten Passwort aus
`/etc/finanzen/secrets.env` (danach in der App ändern). Einstellungen stehen in
`/etc/finanzen/finanzen.env`, die Daten (H2-Datenbank, Dokumente) in `/var/lib/finanzen`, die Logs in
`/var/log/finanzen`. Upgrade, Entfernen, Reverse-Proxy, lokaler Paketbau und der Release-Ablauf
(Tag `vX.Y.Z`) sind in [`doc/debian.md`](doc/debian.md) beschrieben.

## Vision

Statt Buchungen manuell einzutippen oder einer Software blind zu vertrauen,
ist die **Quelle der Wahrheit** der Stapel an Dokumenten, die Banken und
Broker ohnehin liefern. Die App:

1. **archiviert** Dokumente strukturiert nach Quelle/Konto/Zeitraum,
2. **extrahiert** strukturierte Daten daraus (Käufe, Verkäufe, Dividenden,
   Saldi, …),
3. **rekonstruiert** Konten und Depots als Aggregat über die extrahierten
   Buchungen,
4. **verifiziert** das Aggregat gegen periodische Snapshot-Dokumente
   (Bestandsauszüge, Kontoauszüge).

Wenn die Aggregation aus den Buchungen nicht zum Snapshot passt, fehlt ein
Dokument oder ein Parser ist kaputt — beides muss sichtbar gemacht werden,
nicht stillschweigend übergehen.

## Kernarchitektur

### Doppelte Buchführung als Datenfundament

Jede Bewegung ist eine **Transaction** mit mindestens zwei **Postings**. Σ
der Posting-Bewertungen einer Transaction muss 0 ergeben (Bilanz-Check).
Konten sind hierarchisch organisiert und tragen einen bilanziellen Typ —
Asset, Liability, Income, Expense, Equity. "Aufwand:Auto:Sprit" oder
"Aufwand:Wohnen:Strom" sind virtuelle Konten, in denen Geld "landet", wenn
es vom Girokonto abfließt — das macht nachvollziehbar, wo das Geld
hingegangen ist.

Wertpapier-Positionen sind eigene Konten mit Wertpapier-Commodity
(Einheit: Stück). Ein Posting auf so ein Konto trägt zwei Zahlen:
`amount` (Stückzahl-Delta) und `value` (EUR-Bewertung zum Buchungszeit).
Bei reinen EUR-Konten sind `amount` und `value` identisch.

Beispiele aus den vier wichtigsten Dokumenttypen:

| Dokumenttyp | Postings (Beispiel) |
|---|---|
| Wertpapierabrechnung Kauf (vom Giro) | `Giro −4683.90 EUR` / `Depot:DWS-US-Growth +20 Stück, value 4676.03` / `Aufwand:Gebühr +7.87` |
| Wertpapierabrechnung Verkauf | spiegelbildlich; Steuer-Postings auf `Aufwand:KapSt`, `Aufwand:Soli` |
| Dividende / Ausschüttung | `Einkommen:Dividenden −X` / `Giro +X` |
| Kontoauszug-CSV (Lastschrift Stadtwerke) | `Giro −87.50` / `Aufwand:Wohnen:Strom +87.50` *(Gegenseite vom Nutzer kategorisiert)* |
| Konto-zu-Konto-Überweisung | `Giro −1000` / `Sparkonto +1000` |
| Bestandsdetails / Jahresdepotauszug | **Snapshot zur Validierung** — keine Buchung |

CSV-Importe liefern nur die Bank-Seite einer Buchung; die Gegenseite
(Kategorie) muss der Nutzer zuordnen → `BalanceStatus = Unbalanced` bis
zur Kategorisierung. Wertpapier-PDFs sind self-contained — der Parser
kennt beide Seiten.

Konto- und Depotstand zum Stichtag = Summe der Posting-Werte auf dem Konto
bis zum Stichtag. Snapshots sind Konsistenzanker:
`Σ Postings bis Stichtag ≟ Snapshot`.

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
   Transaction mit Postings
```

Ein konkreter Parser ist dann ein **TL-Script-Ausdruck** über diesen
Bausteinen — versionierbar und ohne Java-Änderung anpassbar. Die Skripte
liegen zunächst als Dateien im Repository und werden nur per Redeploy
aktualisiert; das Bearbeiten in der laufenden App kommt ggf. später
(Entscheidung 2026-12-07; ersetzt
die ursprünglich geplante reine XML/JSON-Konfiguration, die für
Layout-Varianten, optionale Felder, wiederholte Zeilen und
Plausibilitätsausdrücke ohnehin eine eigene Ausdruckssprache gebraucht hätte).

Die Aufteilung:

- **Java liefert die Primitive als TL-Script-Funktionen**: Seitentext laden,
  Anker finden, Region/Spalte relativ zu Ankern schneiden, Label-Value lesen,
  Tabellenzeilen lesen, deutsche Zahlen und Daten parsen (heute `PageText`,
  `Region`; geplant Spalten- und Feld-Bausteine).
- **Ein Parser ist ein Skript pro `documentType`**: Dokument rein, ein
  Ergebnis fester Struktur raus — extrahierte Felder, vorgeschlagene Postings
  bzw. Snapshot-Positionen und eine Liste benannter Checks mit Ergebnis. Das
  Skript ist seiteneffektfrei: es liest nur das Dokument und legt keine
  Objekte an.
- **Ein generischer Buchungsschritt in Java** nimmt das Ergebnis und bucht es
  oder legt es mit dem fehlgeschlagenen Check in die Inbox. Σ `value` = 0 und
  der Snapshot-Abgleich werden dort für jeden Parser geprüft; kein Skript kann
  sie überspringen.

Skizze (die tatsächlichen Funktionen `fin*` und die Ergebnisstruktur beschreibt
`WEB-INF/parsers/README.md`):

```
doc -> {
  main = $doc.region(anchor("Wertpapierabrechnung"), anchor("Valuta"));
  quantity = $main.field("Nominale").parseDecimalDe();
  price = $main.field("Kurs").parseMoney();
  gross = $main.field("Kurswert").parseMoney();
  {
    "fields": {"isin": $main.field("ISIN (WKN)").isin(), "quantity": $quantity},
    "postings": [...],
    "checks": {"quantity * price ≈ gross": abs($quantity * $price - $gross) <= 0.01}
  }
}
```

Jedes Skript hat künstliche Fixtures als Regressionstests;
`Document.parserVersion` identifiziert die Skriptversion, damit ein erneutes
Parsen nachvollziehbar ist. Die Skripte werden mit der App ausgeliefert und
vom Build gegen ihre Fixtures getestet.

### LLMs nur am Rand, nie im Hot Path

Zur Laufzeit werden **keine LLMs** für technisch erzeugte (nicht-OCR)
Dokumente eingesetzt. Stattdessen:

- **Standardfall**: das Dokument wird vom passenden Parser-Skript zerlegt,
  Plausibilität geprüft, Transaction(s) und/oder Snapshot erzeugt.
- **Fehlerfall** (kein Parser passt oder Plausibilität bricht): ein LLM
  bekommt das Dokument plus den Bausteinkatalog und schlägt vor:
    - ein **neues Parser-Skript** für einen unbekannten Dokumenttyp, oder
    - eine **Anpassung** eines bestehenden Skripts (Label-Variante, neue
      Spalte, verschobene Region).
- Der Nutzer reviewt und akzeptiert das Skript — es geht in die
  versionierte Parser-Sammlung über.

Damit ist der laufende Betrieb deterministisch, kostenlos, schnell. LLMs
unterstützen die Wartung, ersetzen sie nicht.

### Parser-Marketplace

Parser-Skripte sind reine Daten und enthalten keine Geheimnisse —
Nutzer derselben Bank können sie teilen. Geplant: ein einfacher
Parser-Katalog (Git-Repo oder Server) pro Institut. Updates kommen als
neue Versionen rein, nicht als App-Releases.

## Plausibilität als Sicherheitsnetz

Zwei Ebenen von Checks, beide hart:

**Parser-Plausibilität** — pro extrahiertem Datensatz. Beispiel
Wertpapierabrechnung:

- `quantity × price ≈ grossValue` (mit Toleranz wegen Rundung)
- `grossValue + Σ adjustments == netTotal`
- Datums-Konsistenz: `executionDate ≤ valueDate`

**Bilanz-Plausibilität** — pro Transaction:

- `Σ value` aller Postings einer Transaction = 0
- Beim Snapshot-Abgleich: `Σ Postings auf Konto bis Stichtag ≟ Snapshot.totalValue`

Schlägt einer der Checks fehl, geht das Dokument bzw. die Buchung in eine
Inbox-Queue, nicht stillschweigend in den Buchungs-Stream. Das gilt
gleichermaßen für regel- und LLM-basierte Extraktion.

## Import-Pipeline

Upload → `Document` → Parser-Skript des `documentType` → generischer
Buchungsschritt → `Transaction`s/`Snapshot`s — oder der Eingang (Inbox) mit
sichtbarem Grund. Implementiert in `haumacher.de.finanzen.importer`
(`DocumentImporter`, `BookingStep`), deterministisch und lokal, ohne LLM und
ohne Online-Dienst.

- **Upload** (Seite „Dokumente“): legt das `Document` an (`contentHash` =
  SHA-256 des Inhalts, `uploadedAt`, `mimeType`, Kategorie `Source`, Status
  `Pending`) und importiert es sofort. Derselbe Inhalt wird kein zweites Mal
  angenommen: der Upload meldet das vorhandene Dokument und wählt es aus.
  „Importieren / neu parsen“ am Dokument wiederholt den Import.
- **Erkennung des Dokumenttyps**: ist `documentType` leer, werden alle
  Parser-Skripte (`WEB-INF/parsers/<Institut>/<Typ>.tlscript`) in
  alphabetischer Reihenfolge der Typen probiert. Ein Skript *passt*, wenn es
  ein Ergebnis liefert — unabhängig vom Ausgang seiner Checks. Genau eines
  muss passen; bei keinem oder mehreren wird das Dokument `Failed` mit Grund
  („No parser fits …“ mit der Ablehnung jedes Skripts bzw. „Ambiguous
  document type …“), und der Nutzer setzt den Typ im Formular von Hand. Ein
  gesetzter Typ wird nicht neu erkannt; zum Neu-Erkennen das Feld leeren.
- **Buchungsschritt** — eine Transaktion pro Dokument, alles oder nichts, in
  drei Phasen:
  1. *Checks*: ein fehlgeschlagener benannter Check des Skripts oder eine
     vorgeschlagene Buchung mit ≥ 2 Postings, deren `value`-Summe nicht exakt
     0 ist → `Inconsistent`, nichts wird gebucht. Eine vorgeschlagene Buchung
     mit genau einem Posting ist absichtlich einseitig (CSV-Zeile): sie wird
     gebucht, ist `Unbalanced` und steht im Eingang, bis die Gegenseite
     kategorisiert ist.
  2. *Konten auflösen*: IBAN → Konto mit `AccountIdentifier` der Art `IBAN`
     (Vergleich ohne Leerzeichen, Großschreibung); Depotnummer → Art
     `DepotNumber`; Depot + ISIN → Unterkonto des Depotkontos, das an das
     `Instrument` mit dieser ISIN gebunden ist; Kategorie → Konto mit
     Identifier der Art `Category`. **Ein unbekanntes Bankkonto oder Depot
     hält das Band an**: `Failed`, der Grund nennt Art und Wert des
     anzulegenden Identifiers; ebenso ein mehrdeutiger Identifier.
     **Automatisch angelegt** werden Wertpapiere (ISIN, WKN, Name aus dem
     Dokument), Positionskonten (Unterkonto des Depots, Typ `Asset`, an das
     Wertpapier gebunden, benannt nach dem Wertpapier) und Kategoriekonten
     (oberste Ebene, Typ `Expense`, für `income`/`interest`/`dividend`/
     `distribution` `Income`; Name aus `finanzen.import.category.<Schlüssel>`
     der App-Texte, umbenennbar, weil das Konto über den Identifier
     wiedergefunden wird).
  3. *Buchen*: `Transaction` + `Posting`s und `Snapshot` +
     `SnapshotPosition`s mit `sourceDocument`; danach der Snapshot-Abgleich.
- **Snapshot-Abgleich**: ein Snapshot ist Referenzdatum und wird gespeichert,
  sobald die Checks des Skripts bestehen. Verglichen wird mit den Postings
  bis einschließlich Stichtag:
  - Snapshot eines **Depots** mit Positionen = das ganze Depot: je Position
    Σ `amount` des Positionskontos gegen die Stückzahl (Toleranz 0,00001
    Stück); ein Positionskonto mit Bestand, das der Snapshot nicht nennt, ist
    ebenfalls eine Abweichung.
  - Snapshot einer **Depotposition** (Depot + ISIN): nur diese Position.
  - Snapshot eines **Bankkontos** (IBAN) mit `totalValue`: Σ `value` der
    Postings des Kontos gegen den Saldo (Toleranz ein halber Cent).

  Eine Abweichung löscht nichts: das Dokument wird `Inconsistent`, und
  `parseError` nennt je Position gebuchte und Snapshot-Menge.
- **Idempotenz / erneuter Import**: ein erneuter Import ersetzt das frühere
  Ergebnis des Dokuments — die Buchungen und Snapshots mit diesem
  `sourceDocument` werden gelöscht und neu angelegt (Einschränkung:
  Änderungen, die ein Nutzer an ihnen vorgenommen hat, gehen dabei
  verloren). Buchungen mit Zeilenschlüssel (`sourceLineHash`, CSV) bleiben
  dagegen stehen und werden über Schlüssel + Konto wiedererkannt, auch aus
  einem überlappenden Export eines anderen Dokuments. Schlägt ein erneuter
  Import fehl, bleibt das frühere Ergebnis gebucht; der Grund sagt das.
- **Ergebnis am Dokument**: `parseStatus` `Parsed` (kein `parseError`),
  `Inconsistent` oder `Failed`; `parseError` enthält die Gründe als
  technische englische Texte, einer pro Zeile; `documentType`,
  `parserVersion` und `extractedJson` (die extrahierten Felder als
  JSON-Objekt; Datum als `yyyy-MM-dd`) werden gesetzt, sobald ein Skript ein
  Ergebnis geliefert hat.
- **`balanceStatus`** berechnet das Modell
  (`haumacher.de.finanzen.ledger.BalanceStatusRule`, als Lifecycle- und
  Change-Handler in `finanzen.model.xml` annotiert) im Commit jeder
  Transaktion, die eine Buchung anlegt, ihre Postings oder den Wert eines
  Postings ändert: keine Postings oder |Σ `value`| ≥ 0,005 → `Unbalanced`,
  sonst `Balanced`. `Inconsistent` ist eine bewusst gesetzte Markierung; sie
  bleibt, solange die Postings nicht aufgehen, und wird zu `Balanced`, sobald
  sie es tun.

## Datenmodell

Definiert als TopLogic dynamisches Modell in
[`src/main/webapp/WEB-INF/model/finanzen.model.xml`](src/main/webapp/WEB-INF/model/finanzen.model.xml).
Überblick:

```
Account                       hierarchisch (parent → Account)
  accountType  enum            Asset | Liability | Income | Expense | Equity
  instrument   Instrument?     gesetzt bei Wertpapier-Positions-Konten
  institution  Institution?    Bank/Broker; Unterkonten zeigen das Institut des nächsten Kontos darüber
  effectiveInstitution, mainIdentifier
                               berechnet: geerbtes Institut; heute gültige Kennung (IBAN vor Konto-Nr.
                               vor Depot-Nr., nie ein Kategorie-Schlüssel)
  identifiers  AccountIdentifier[] (AccountNumber | IBAN | DepotNumber | Category, mit Gültigkeitszeitraum;
                               Category = Schlüssel einer Kategorie der Parser-Skripte, z. B. "fee")
  holders      tl.accounts:Person[]
  openedAt, closedAt

Institution                   Stammdatum der Konten (nicht Teil der Kontenhierarchie)
  name, bic, bankCode, notes

Instrument                    ISIN-keyed
  isin, wkn, name, kind (Stock | Fund | ETF | Bond | Certificate | Other)

Document                      Quelldokument oder Beleg
  fileName, uploadedAt, mimeType
  category     enum            Source | Receipt
  documentType string          z. B. "ING:Wertpapierabrechnung"
  parserVersion string
  parseStatus  enum            Pending | Parsed | Inconsistent | Failed | Ignored | NotApplicable
  parseError   string?         mehrzeilig: die Gründe des Imports, einer pro Zeile
  contentHash  string          für Doc-Level-Dedup
  originalFile binary
  extractedJson text           Audit-Trail der Parser-Extraktion
  notes        string?

Transaction                   eine Buchung mit ≥2 Postings (einseitig, solange Unbalanced)
  executedAt, valueDate, description
  kind          enum           Buy | Sell | Dividend | Credit | Transfer | … (Hinweis, nicht semantisch)
  balanceStatus enum           Balanced | Unbalanced | Inconsistent — vom Modell berechnet (BalanceStatusRule)
  postings      Posting[]      composite, Σ value muss 0 sein
  sourceDocument Document?
  sourceLineHash string?       CSV-Dedup-Key
  attachedDocuments Document[]
  notes         text?

Posting                       Eintrag auf einem Konto
  account                     Konto-Ref
  amount    Double            in der Commodity des Kontos (EUR oder Stück)
  value     Double            Bewertung in EUR (für Balance-Check)
  memo      String?

Snapshot                      Stichtagsbestand zur Validierung
  account, snapshotDate, totalValue
  sourceDocument Document      Pflicht: Snapshots entstehen nur durch den Import eines Dokuments
  positions  SnapshotPosition[]   nur bei Depot- und Positions-Snapshots befüllt

SnapshotPosition
  instrument, quantity, price?, value?
```

Anzeigenamen berechnet das Modell (`<label>`-Annotation, Regeln in
`haumacher.de.finanzen.ledger.Accounts`): ein Konto heißt „Girokonto (ING, …1234)“ — Name, Institut
und die letzten vier Zeichen der Hauptkennung, bei Unterkonten ohne eigene Kennung die des nächsten
Kontos darüber —, eine Buchung „Datum Beschreibung“, ein Snapshot „Konto, Stichtag“, ein Posting
„Konto: Betrag“. Bestand, Buchwert und Snapshot-Abgleich einer Depotposition werden zur Anzeige aus
Postings und Snapshots berechnet (`haumacher.de.finanzen.ledger.Positions`, als TL-Script-Funktionen
`finLedger…`) und nirgends gespeichert.

Drei Designentscheidungen, die das Verhalten prägen:

- **Doppelte Buchführung**: keine "single-sided Events". Σ Posting-Values
  einer Transaction = 0 ist invariant.
- **Multi-Commodity**: Wertpapier-Positions-Konten halten Stück; Cash-Konten
  EUR. Posting trägt beides (`amount` + `value`).
- **`Document.documentType` ist String**, kein Enum — damit neue Bank-/
  Dokumenttyp-Kombinationen ohne Modelländerung dazukommen können.

## Tech-Stack

- **Plattform**: [TopLogic](https://github.com/top-logic/tl-engine) (Java/JVM, dynamisches
  Datenmodell als XML, deklarative Layouts, TL-Script für derived attributes —
  passt zu Bausteinen als TL-Script-Funktionen und Komposition).
- **PDF**: Apache PDFBox (Default-Stripper liefert deutlich saubereren Text
  als Python-Alternativen; `PDFTextStripperByArea` für regionsbasierte
  Extraktion; eigene Stripper-Subklasse für Glyph-Positionen).
- **Storage**: TopLogic-Knowledge-Base auf relationaler DB (lokal H2);
  Original-Dokumente als Binary-Attribut `Document.originalFile`.
- **UI**: React-Views der TopLogic-View-Schicht (`WEB-INF/views/`, `tl-starter-react`
  inkl. Monitoring und Entwicklerwerkzeuge): Shell `app.view.xml` und die Seiten
  unter `views/finanzen/`.
  Die klassischen Layout-Module sind entfernt (Entscheidung 2026-12-07); eine mit
  ihnen angelegte Datenbank startet nicht mehr, die Entwicklungs-DB wurde neu angelegt.
- **KI-Agenten**: In-App-Assistent Albert (Seite in der Sidebar, Anbieter Anthropic,
  Schlüssel als Secret `tl_anthropic_api_key`) und MCP-Endpunkt `/finanzen/mcp` für
  externe Agenten (OAuth-Anmeldung oder persönliches Zugriffstoken; Werkzeuge zum
  Lesen des Modells, Abfragen und Ändern von Daten). Die Daten, die Albert liest,
  gehen an den Anbieter. Verbinden: `claude mcp add -t http finanzen http://<host>/finanzen/mcp`.
- **Engine-Version**: TopLogic 8.0.0-rc1 auf Java 21 (Releases aus dem
  TopLogic-Nexus, im `pom.xml` als Repository eingetragen). Hochgezogen von
  7.10.2 entlang der Migrationsguides
  `https://dev.top-logic.com/tl/content/releases/TL_<neu>/migration-<alt>-to-<neu>.md`
  (7.10.0→8.0.0-alpha1 bis alpha12→alpha13). Angewendet wurden: Resource-Bundles
  auf UTF-8 (#29286), `tl_operation_mode=development` statt `tl_developerMode`
  in den Launch-Konfigs (#29400), Zugriffsrechte für das Modell (#29088, siehe
  Status), Java 21 inkl. Eclipse-Settings und Docker-Basisimage (#29905),
  `devel-secrets.xml` für die lokale H2 (#29948). Eigene Datenmigrationen waren
  nicht nötig; die Engine-Migrationen liefen auf der 7.10.2-Entwicklungs-DB fehlerfrei.
  Schritt alpha13→rc1: Kompositionsteile (`AccountIdentifier`, `Posting`,
  `SnapshotPosition`) delegieren jetzt explizit per `<access-parent><container/>`
  an ihren Container (#30641); das H2-Passwort der Entwicklungs-DB kommt aus dem
  Secret `h2_passwd` (#30335). Keine eigene Datenmigration; die Engine-Migrationen
  liefen auf der alpha13-Entwicklungs-DB fehlerfrei.

## Status

| Bereich | Stand |
|---|---|
| TopLogic-App | startet mit Datenmodell, Login-Seite und React-Views (TopLogic 8.0.0-rc1) |
| Zugriffsrechte | Gruppe `user` (Rolle `SecurityStructure.user` am Security-Root) darf alle `finanzen`-Typen lesen/ändern/anlegen/löschen; Konfiguration in `conf/finanzen.conf.config.xml` |
| Datenmodell | erste Iteration als `finanzen.model.xml` (Account-Hierarchie, Transaction+Posting, Snapshot) |
| I18N | Labels und Tooltips für jeden Type/Attribut/Classifier in `messages_en` und `messages_de` |
| Parser-Bausteine Java | in der App (`haumacher.de.finanzen.parser`): `PageText`, `Region`, Regionen/Spalten, Feld-Extraktor, Wert-Parser; als TL-Script-Funktionen mit Präfix `fin` |
| Parser ING-Wertpapierabrechnung (Java) | funktioniert für 2 Layout-Varianten (Kauf) |
| Weitere Parser-Skripte | `ING:Bestandsdetails` (Snapshot einer Depotposition), `ING:Jahresdepotauszug` (Snapshot des ganzen Depots, mehrseitig), `ING:Umsatzanzeige` (Giro-CSV, einseitige Buchungen mit Zeilenschlüssel); Vertrag in `WEB-INF/parsers/README.md` |
| Plausibilitätsprüfung Parser | Basis-Checks in beiden Parsern |
| Bilanz-Plausibilität / Snapshot-Abgleich | im Buchungsschritt: Σ `value` = 0 je vorgeschlagener Buchung, Abgleich von Depot-, Positions- und Kontosaldo-Snapshots gegen die Postings bis zum Stichtag; `balanceStatus` berechnet das Modell |
| Parser als TL-Script über Baustein-Funktionen | ING-Wertpapierabrechnung (Kauf) als Skript `WEB-INF/parsers/ING/Wertpapierabrechnung.tlscript`, beide Layout-Varianten; Ergebnisstruktur und Parse-API vorhanden |
| Import-Pipeline (#4) | Upload mit Inhalts-Hash und Duplikat-Schutz, Erkennung des Dokumenttyps, generischer Buchungsschritt (`haumacher.de.finanzen.importer`), Gründe im Eingang, erneuter Import; siehe „Import-Pipeline“ |
| Buchungs-Store + Aggregation | Parser-Ergebnis → Buchungen/Snapshots steht; Bestand und Buchwert je Depotposition berechnet die Depots-Seite (`finLedger…`); Salden als Modell-Attribut und Summen übergeordneter Konten offen (#8) |
| UI (React-Views) | Eingang, Konten (Baum mit Institut und Kennung + Kontoblatt), Depots (Positionen je Depot mit Stückzahl, Buchwert und Abgleich gegen den neuesten Snapshot), Buchungen (mit Postings und Summe), Dokumente, Wertpapiere, Institute, Bestandsabgleich; mobil nutzbar (`adaptive-detail`). Upload und „Importieren / neu parsen“ auf der Dokumente-Seite; Snapshots entstehen nur aus Dokumenten (kein Anlegen von Hand) |

### Repo-Struktur

```
finanzen/
├── README.md                       # dieses Dokument
├── CLAUDE.md                       # Hinweise für Claude Code
├── pom.xml                         # TopLogic-App (tl-parent-app)
├── bin/launch/                     # Eclipse-Launches (Start, Generate, Test, …)
├── src/main/webapp/WEB-INF/
│   ├── model/finanzen.model.xml      # Datenmodell (Account, Transaction, …)
│   ├── conf/resources/               # I18N-Bundles (Labels + Tooltips)
│   │   ├── model.finanzen.messages_en.properties
│   │   └── model.finanzen.messages_de.properties
│   ├── autoconf/                     # Service-Konfiguration
│   └── views/                        # React-Views (Shell + finanzen/*)
├── fixtures/                       # Beispiel-PDFs / CSVs (gitignored)
│   ├── bestandsdetails.pdf
│   ├── kauf.pdf, kauf2.pdf
│   ├── Direkt_Depot.pdf              # Jahresdepotauszug
│   └── Umsatzanzeige.csv             # Giro-Kontoauszug
├── parse_ing_bestand.py            # Python-Spike Bestandsdetails
├── parse_ing_kauf.py               # Python-Spike Wertpapierabrechnung
├── inspect_pdf.py                  # pdfplumber-Inspektor
└── java-spike/                     # JVM-Parser-Spike (eigenständig)
    ├── pom.xml
    └── src/main/java/de/haumacher/finanzen/
        ├── IngKaufParser.java
        ├── PdfTextSpike.java
        ├── PageLayoutDump.java
        └── parser/{PageText,Region}.java
```

## Roadmap

### Phase 1 — Parser-Fundament (in Arbeit)
- [x] Spike PDFBox vs. pdfplumber, Entscheidung pro JVM/PDFBox
- [x] Bausteine `PageText`, `Region`, Anker-Suche
- [x] ING-Wertpapierabrechnung (Kauf) gegen zwei Layout-Varianten robust
- [ ] X-Anker-Bausteine: `Column.aroundAnchor(...)` für die drei Spalten
- [ ] `FieldExtractor`-Baustein: Label-Value-Mapping als wiederverwendbarer Baustein
- [ ] `Validator`-Baustein: Plausibilitätsausdruck als Daten (statt Code)
- [x] Bausteine als TL-Script-Funktionen; Parser als TL-Script-Ausdruck pro Dokumenttyp (#3)
- [x] generischer Buchungsschritt in Java (#4)

### Phase 2 — Mehr Dokumenttypen
- [ ] ING-Wertpapierabrechnung Verkauf (Steuer-Adjustments)
- [ ] ING-Ausschüttung / Dividende
- [ ] ING-Bestandsdetails Multi-Position (Snapshot mit allen Depot-Positionen)
- [ ] ING-Kontoauszug Giro
- [ ] Mindestens eine zweite Bank (DKB / Comdirect) zur Validierung der
  Bausteinabstraktion

### Phase 3 — Buchungs-Store + Aggregation
- [x] Datenmodell (Account-Hierarchie, Transaction+Posting, Snapshot, Document)
- [x] Parser-Output → Transactions+Postings (Java-Pipeline)
- [ ] Aggregator: Konto-/Depotsaldo zum Stichtag aus Postings berechnen
- [x] Snapshot-Validierung: `Σ Postings ≟ Snapshot`-Pipeline
- [x] Inbox für unparsed/inkonsistente Dokumente
- [ ] Kategorisierungs-Workflow für CSV-Importe (Unbalanced → Balanced)

### Phase 4 — UI + Tooling
- [x] Document-Upload + Erkennungs-Pipeline
- [ ] Depot- und Konto-Ansichten
- [ ] Parser-Editor (Skript in der App bearbeiten und gegen ein Dokument ausprobieren) — bewusst später; bis dahin Skript-Updates nur per Redeploy
- [ ] LLM-Assist: aus unbekanntem Dokument einen Skript-Entwurf generieren,
      Nutzer reviewt
- [ ] Parser-Sharing / Marketplace (Parser-Katalog pro Institut)

## Designprinzipien

- **Quelle der Wahrheit ist das Dokument.** Aggregierte Zahlen werden
  jederzeit aus den Buchungen neu berechnet.
- **Doppelte Buchführung statt single-sided Events.** Jede Bewegung hat
  zwei Seiten — wo das Geld herkommt, wo es hingeht.
- **Deterministisch im Hot Path.** Kein LLM, kein Online-Service zwischen
  Upload und Buchungs-Store.
- **Stop-the-Line bei Plausibilitätsfehlern.** Lieber unparsed in einer Inbox
  als stillschweigend falsche Zahlen.
- **Bausteine vor Monolithen.** Jeder Parser ist eine Komposition aus
  wenigen, gut getesteten Funktionen.
- **Daten statt Code.** Parser sind TL-Script-Ausdrücke über getesteten
  Baustein-Funktionen, keine Compile-Units. Damit versionierbar, teilbar,
  durch LLM einmalig generierbar. Ein Skript extrahiert nur; gebucht wird in
  einem generischen Schritt.
- **Englische Bezeichner, lokalisierte Labels.** Klassen, Attribute und
  Enum-Classifier im Modell sind durchgehend Englisch; Anzeigetexte und
  Tooltips kommen aus den `messages_<lang>.properties`-Bundles.
