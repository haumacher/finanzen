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
sudo grep 'Initial password' /var/log/finanzen/finanzen.log   # nach dem ersten Start (etwa eine Minute)
```

Die App läuft danach im Tomcat auf `localhost:8080` unter `/finanzen/view/`; das Paket startet den
Tomcat nie neu. Anmeldung als `root` mit dem Passwort, das der erste Start erzeugt und ins Log
schreibt (danach in der App ändern). Einstellungen stehen in `/etc/finanzen/context.xml` (Speichern
genügt), die Daten (H2-Datenbank, Dokumente, Geheimnisse) in `/var/lib/finanzen`, die Logs in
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

### Bankdokumente deterministisch, Belege über den Assistenten

Zwei Wege, ein Buchungsweg (entschieden 2026-12-07, #20; ersetzt „keine LLMs
zur Laufzeit“):

- **Bankdokumente** (wiederkehrend, strukturiert: Auszüge, Abrechnungen,
  Exporte) bleiben **deterministisch**: das passende Parser-Skript zerlegt
  das Dokument, die Plausibilität wird geprüft, Transaction(s) und/oder
  Snapshot entstehen. Ein Dokument, zu dem ein Skript passt, erreicht nie ein
  Sprachmodell und nie einen Online-Dienst.
- **Einmalige Belege**, zu denen kein Skript passt (die Rechnung der
  Werkstatt), liest der **Assistent in der Anwendung**: ein Modellaufruf mit
  dem Dokument als Anhang, der nur extrahiert. Was daraus in den Büchern
  wird - welches Konto, welche Zahlung -, entscheidet deterministischer Code.
- **Das Ergebnis des Assistenten ist immer ein Vorschlag, den der Nutzer
  bestätigt.** Der Assistent schreibt nichts in die Bücher; gebucht wird
  nach dem Annehmen durch denselben generischen Buchungsschritt wie das
  Ergebnis eines Skripts. Ein Freiform-Beleg hat keine Saldenprüfung als
  Sicherheitsnetz, deshalb gibt es kein stilles Buchen.

Der laufende Betrieb mit Bankdokumenten bleibt damit deterministisch,
kostenlos und schnell. Für die **Wartung** der Skripte gilt weiter: bricht
ein Skript an einem neuen Layout, schreibt der Assistent auf Wunsch ein neues,
das der Nutzer prüft und freigibt (#26, „Parser vom Assistenten“).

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

Unabhängig vom Skript prüft die Anwendung jedes Ergebnis selbst gegen das
Dokument (`DocumentChecks`, #25): Jede Zahl, die gebucht oder verglichen wird,
muss im Dokument stehen oder aus gedruckten Zahlen folgen, ISIN und IBAN haben
gültige Prüfziffern, Positionen und Salden gehen auf. Ein falsches Skript kann
diese Prüfung nicht weglassen.

Schlägt einer der Checks fehl, geht das Dokument bzw. die Buchung in eine
Inbox-Queue, nicht stillschweigend in den Buchungs-Stream. Das gilt
gleichermaßen für regel- und LLM-basierte Extraktion.

## Import-Pipeline

Upload → `Document` → Parser-Skript des `documentType` → generischer
Buchungsschritt → `Transaction`s/`Snapshot`s — oder der Eingang (Inbox) mit
sichtbarem Grund. Implementiert in `haumacher.de.finanzen.importer`
(`DocumentImporter`, `BookingStep`). Für Bankdokumente ist die Pipeline
deterministisch und lokal, ohne LLM und ohne Online-Dienst; nur ein Dokument,
zu dem kein Skript passt, geht als Beleg an den Assistenten (Abschnitt
„Belege über den Assistenten“ unten).

- **Upload**: legt das `Document` an (`contentHash` = SHA-256 des Inhalts,
  `uploadedAt`, `mimeType`, Kategorie `Source`, Status `Pending`) und
  importiert es sofort. Derselbe Inhalt wird kein zweites Mal angenommen: der
  Upload meldet das vorhandene Dokument. „Importieren / neu parsen“ am
  Dokument wiederholt den Import. Der **Hauptweg ist der Upload in der Sicht
  des Kontos** (Seite „Konten“ bzw. „Depots“, Reiter „Dokumente“, „In dieses
  Konto hochladen“): er setzt `Document.account`, bevor der Import läuft. Die
  Seite „Dokumente“ nimmt Dateien an, die ihr Konto selbst nennen.
- **Das Konto eines Dokuments** (`Document.account`): gesetzt durch den
  Upload in der Kontosicht, durch „Konto zuweisen“ am Dokument, oder vom
  Import, wenn das Dokument sein Konto nennt und die Bücher es kennen. „Sein
  Konto“ ist bei einem Auszug das Konto, bei einer Abrechnung das Depot (das
  Skript sagt es mit dem Eintrag `account`, sonst leitet der Buchungsschritt
  es ab: Konto des ersten Snapshots, sonst das eine Depot, sonst die eine IBAN
  der Postings).
  - Ein Dokument **ohne eigene Identität** (PayPal-Export; Kontoreferenz
    `{"document": true}`) wird auf `Document.account` gebucht. Fehlt es:
    `Failed` mit „The document does not name its account. Upload it in the
    view of the account …“.
  - Ein Dokument, das sein Konto **nennt** und einem Konto zugeordnet ist:
    Kennung gehört diesem Konto (oder einem darüber) → in Ordnung. Kennung
    hat kein Konto und dieses Konto noch keine dieser Art → **der Import
    trägt die Kennung am Konto ein** und vermerkt das in
    `Document.importNote` (kein Fehler). Kennung gehört einem anderen Konto,
    das Konto hat schon eine andere Kennung dieser Art, oder es ist von der
    anderen Sorte (Depot-Nr. für ein Konto mit IBAN und umgekehrt, oder ein
    Positionskonto) → `Failed`, beide genannt, nichts gebucht. Bei einer
    Abrechnung wird so nur die Depot-Nr. übernommen; ein unbekanntes
    Verrechnungskonto hält weiter an.
- **Inhaber aus dem Dokument**: nennt das Dokument die Inhaber seines Kontos
  (Felder `depotHolders`, `accountHolders`, `holders`, `customer`; Text oder
  Liste), schlägt der Import für das anzulegende Konto des Dokuments die
  Benutzer vor, deren Vor- und Nachname zu einem der Namen passen
  (`HolderNames`: mehrere Namen je Text, „Nachname, Vorname“, Titel,
  gemeinsamer Nachname; Normalform von `BookingTexts`). Kein Treffer: kein
  Vorschlag; angelegt wird niemand.
- **Konto aus Dokument anlegen**: Kennungen ohne Konto hält der Import
  strukturiert am Dokument fest (`Document.missingIdentifiers`: Art, Wert,
  Rolle, dazu der Vorschlag für das Konto — Typ `Asset`, Name aus dem Feld
  `accountName` des Skripts oder „Depot …1234“/„Konto …1234“, Institut über
  das Feld `bank` per Namen gefunden, sonst als Text für ein neues). Der
  Dialog am Dokument zeigt sie; der Nutzer korrigiert oder wählt ein
  bestehendes Konto, das die Kennung erhält. Bestätigen legt an und
  importiert in derselben Aktion erneut
  (`DocumentImporter.createAccounts`); eine Kennung, die inzwischen ein Konto
  hat, wird übersprungen; Abbrechen legt nichts an. Nach einem erfolgreichen
  Import ist die Liste leer.
- **Erkennung des Dokumenttyps**: ist `documentType` leer, werden alle
  Parser-Skripte (`WEB-INF/parsers/<Institut>/<Typ>.tlscript`) in
  alphabetischer Reihenfolge der Typen probiert. Ein Skript *passt*, wenn es
  ein Ergebnis liefert — unabhängig vom Ausgang seiner Checks. Genau eines
  muss passen. Passt **keines**, geht das Dokument als Beleg an den
  Assistenten (siehe „Belege über den Assistenten“); liest auch der es nicht,
  ist es `Failed` mit zwei kurzen Sätzen in der Sprache des Benutzers (Art des
  Dokuments unbekannt; warum der Assistent es nicht lesen konnte). Die Ablehnung
  jedes Skripts und die Antwort des KI-Dienstes stehen nur im Log. Passen **mehrere**, ist es `Failed` mit „Ambiguous
  document type …“, und der Nutzer setzt den Typ im Formular von Hand. Ein
  gesetzter Typ wird nicht neu erkannt (und geht nie an den Assistenten); zum
  Neu-Erkennen das Feld leeren. Der Typ `Receipt:Assistant` eines vom
  Assistenten gelesenen Dokuments gilt dabei als leer.
- **Buchungsschritt** — eine Transaktion pro Dokument, alles oder nichts, in
  drei Phasen:
  1. *Checks*: ein fehlgeschlagener benannter Check des Skripts oder eine
     vorgeschlagene Buchung, deren `value`-Summe nicht exakt 0 ist, obwohl
     sie nicht absichtlich unvollständig ist → `Inconsistent`, nichts wird
     gebucht. **Absichtlich unvollständig** ist eine Buchung, die das Skript
     so markiert (`"incomplete": true`, z. B. eine PayPal-Zeile mit ihrem
     Entgelt, deren Gegenseite der Export nicht kennt), und – für die
     Skripte von vor dieser Markierung – jede mit genau einem Posting
     (CSV-Zeile): sie wird gebucht, ist `Unbalanced` und steht im Eingang,
     bis die Gegenseite kategorisiert ist. Die Regel hängt nicht an der Zahl
     der Postings.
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
     (oberste Ebene; Typ: der, den das Skript mit der Kategorie nennt
     (`accountType`), sonst `Income` für `income`/`interest`/`dividend`/
     `distribution` und `Expense` für `fee`/`tax`/`expense` als Hinweis aus
     dem Namen, sonst nach dem Vorzeichen des ersten Postings: positiv →
     `Expense`, negativ → `Income`; Name aus
     `finanzen.import.category.<Schlüssel>` der App-Texte, umbenennbar, weil
     das Konto über den Identifier wiedergefunden wird).
  3. *Buchen*: schon gebuchte Zeilen wiedererkennen (siehe „Eine Buchung,
     mehrere Quellen“), dann `Transaction` + `Posting`s und `Snapshot` +
     `SnapshotPosition`s; danach – als Sicherheitsnetz der Wiedererkennung –
     der Snapshot-Abgleich und der Abgleich der Salden je Zeile.
- **Eine Buchung, mehrere Quellen**: dieselbe Buchung kommt aus überlappenden
  Exporten und aus verschiedenen Formaten eines Kontos (zwei CSV-Layouts,
  PDF-Auszug) und wird einmal gebucht. Ein Posting hat dafür je Dokument, das
  die Bewegung nennt, eine `PostingSource` (Dokument, Dokumenttyp, Zeile,
  Zeilenschlüssel dieses Formats); die erste ist das Dokument, aus dem
  gebucht wurde.
  1. *Innerhalb eines Formats*: der Zeilenschlüssel ist einer der Schlüssel
     eines Postings desselben Kontos → dieses Posting.
  2. *Über Formate hinweg*, für Zeilen mit Schlüssel ohne Treffer: Kandidaten
     sind die Postings desselben Kontos mit demselben Betrag (kanonische
     Dezimalzahl), die aus einer Auszugszeile stammen, in diesem Lauf noch
     keiner Zeile zugeordnet sind und am selben Tag liegen — beide nennen
     Buchungstag und Valuta: gleiche Valuta; eine Seite nennt nur ein Datum:
     es ist eines der beiden der anderen. Die Texte entscheiden
     (`BookingTexts`, bankunabhängig): Normalform = Umlaute/ß
     transliteriert, Akzente entfernt, Großschreibung, nur Buchstaben und
     Ziffern; zwei Texte stimmen überein, wenn die Normalformen gleich sind
     oder die eine die andere enthält (ab 4 Zeichen; deckt abgeschnittene
     Texte und Blöcke fester Breite ab); Gegenseite und Verwendungszweck
     werden zusammen und einzeln verglichen, weil Formate sie verschieden
     aufteilen. Entscheidung je Gruppe (`LineMatching`):

     | Lage | Ergebnis |
     |---|---|
     | Texte stimmen überein | Paar; unter mehreren gleich passenden in Dokumentreihenfolge (austauschbar) |
     | Zeile übrig, kein Kandidat mehr | neue Buchung |
     | Rest ohne jeden Text auf einer Seite | paarweise in Reihenfolge, Überzählige neu |
     | Rest: gleich viele Zeilen wie Kandidaten (insbesondere 1 : 1) | paarweise in Reihenfolge, was auch immer die Texte sagen |
     | Rest: Kandidaten da, kein Text passt, Anzahlen verschieden | **unentschieden** |

     Eine erkannte Zeile wird nicht noch einmal gebucht: das Posting erhält
     die weitere Quelle und, was die Quelle ergänzt (ein fehlender Wert wird
     gesetzt; von zwei übereinstimmenden Texten bleibt der vollständigere;
     bei echtem Widerspruch schreibt nur die Zeile mit dem Schlüssel der
     ersten Quelle neu, jede andere ändert nichts). Bringt die erkannte
     Zeile weitere Postings mit (Entgelt), erhält die Buchung sie, wenn sie
     auf dem Konto noch keines hat. Eine **unentschiedene** Zeile wird weder
     gebucht noch zusammengeführt: sie steht mit ihren Kandidaten in
     `Document.possibleDuplicates`, das Dokument ist `Inconsistent` mit
     „Possible duplicate: …“, und der Nutzer entscheidet am Dokument
     („dieselbe Buchung wie der Kandidat“ / „eigene Buchung“); der nächste
     Import folgt der Entscheidung. Es gehen nie Buchungen verloren: nach
     dem Import gibt es mindestens so viele Postings wie Zeilen der größeren
     Seite.
- **Die Auszugszeile gehört zum Posting** (verlustfreier Import): eine Zeile
  eines Kontoauszugs ist eine Bewegung auf einem Konto. Alles, was die Bank
  dazu sagt, steht in Attributen des Postings auf diesem Konto, jede Spalte
  wörtlich (der Verwendungszweck mit Zeilenumbrüchen und inneren
  Leerzeichen; nur die Auffüllung um die Zelle entfällt): `bookingDate`,
  `valueDate`, `counterparty`, `purpose`, `bookingText`, `reference`,
  `statedBalance`, …, dazu die Quellen (`sources`: je Dokument Zeile und
  Zeilenschlüssel). Es gibt keinen Rohdaten-Blob. Die Buchung behält, was
  ihren Postings gemeinsam ist: `executedAt` setzt der Import aus dem
  Dokument (bei einer Auszugszeile der Buchungstag), `description` ist ein
  Titel, den der Import **nur beim Anlegen** aus Gegenseite und
  Verwendungszweck vorbelegt und danach nie überschreibt. `memo` ist ein
  freier Text des Nutzers; der Import schreibt dort nur die Bezeichnung
  eines Gebührenbetrags einer Abrechnung („Provision“). Bei einer
  Wertpapierabrechnung stehen Ordernummer (`reference`), Kurs (`price`),
  Handelsplatz und Ausführungszeit am Wertpapier-Posting, die Valuta am
  Posting des Verrechnungskontos (dort bewegt sich an diesem Tag das Geld;
  Wertpapier- und Gebühren-Posting bekommen keine). Die Buchungen eines
  Dokuments sind die mit einem Posting, das eine Quelle mit diesem Dokument
  hat.
- **Snapshot-Abgleich**: ein Snapshot ist Referenzdatum und wird gespeichert,
  sobald die Checks des Skripts bestehen. Verglichen wird mit den Postings
  bis einschließlich Stichtag:
  - Snapshot eines **Depots** mit Positionen = das ganze Depot: je Position
    Σ `amount` des Positionskontos gegen die Stückzahl (Toleranz 0,00001
    Stück); ein Positionskonto mit Bestand, das der Snapshot nicht nennt, ist
    ebenfalls eine Abweichung.
  - Snapshot einer **Depotposition** (Depot + ISIN): nur diese Position.
  - Snapshot eines **Bankkontos** (IBAN) mit `totalValue`: Σ `value` der
    Postings des Kontos gegen den Saldo (Toleranz ein halber Cent). Der
    Grund nennt, was verglichen wird: `Balance of <Konto> on <Datum>:
    postings sum to X (Y of it from this document), the bank states Z;
    difference D.` — Y ist der Anteil der Zeilen dieses Dokuments (jetzt
    gebucht oder über den Zeilenschlüssel wiedererkannt), D = Z − X (positiv:
    in den Büchern fehlt etwas).

  Eine Abweichung löscht nichts: das Dokument wird `Inconsistent`, und
  `parseError` nennt je Position gebuchte und Snapshot-Menge.
- **Kontoblatt mit Zeitraum** (`haumacher.de.finanzen.ledger.Ledger`): das
  Kontoblatt zeigt die letzten 12 Monate (ersatzweise das letzte Jahr mit
  Buchungen), ein Jahr oder alles. Erste Zeile = **Übertrag** (Summe aller
  Postings vor dem Zeitraum, keine gespeicherte Buchung), je Zeile ein laufender
  Saldo ab dem Übertrag in der Reihenfolge des Kontoblatts, **Endsaldo** =
  Übertrag + Zeilen; der Saldo des Kontos bleibt die Summe über alle Postings.
  Nichts davon wird gespeichert. Messwerte mit 50.000 Zeilen, die abgeleiteten
  Nachschlagestrukturen im Speicher (Zeilen eines Kontos je Revision,
  Zeilenschlüssel-Index) und die Grenzen der Persistenzschicht stehen in
  [`doc/performance.md`](doc/performance.md).
- **Reihenfolge der Zeilen eines Kontos**
  (`haumacher.de.finanzen.ledger.PostingOrder`, überall dort, wo Zeilen
  nacheinander aufgelistet oder aufsummiert werden — Kontoblatt, Abgleich der
  Salden je Zeile): nach `bookingDate` (ersatzweise `executedAt` der Buchung),
  dann nach Quelldokument und Zeile der **ersten** Quelle des Postings. Die Zeile
  (`PostingSource.line`, im Skript `sourceLine`) ist die Position der
  Zeile in ihrem Dokument, 1 = die **älteste** Zeile, auch wenn die Datei die
  neueste zuerst nennt (die Skripte der Umsatzanzeige füllen sie; das Layout
  mit IBAN nennt seine Sortierung). Sie ist nur innerhalb eines Dokuments
  vergleichbar; die erste Quelle bleibt die erste, auch wenn dieselbe
  Zeile später aus einem anderen Export wiedererkannt wird. Zeilen eines Tages
  aus **verschiedenen** Dokumenten haben keine von der Bank definierte
  Reihenfolge; als Konvention kommt das zuerst hochgeladene Dokument zuerst,
  von Hand angelegte Postings zuletzt. Ein laufender Saldo wird daraus
  berechnet und **nirgends gespeichert**.
- **Saldo je Zeile** (`statedBalance`): nennt ein Auszug nach jeder Zeile den
  Saldo, wird er nach dem Buchen je Konto von der ältesten zur neuesten Zeile
  (Zeile im Dokument) mit den Postings verglichen (ein Posting zählt am Buchungstag der Bank,
  sonst am Tag seiner Buchung):
  - *Anfang*: der Saldo vor der ersten Zeile (ihr Saldo minus ihr Wert) muss
    die Summe der Postings vor deren Tag sein. Wenn nicht, ist die Historie
    des Kontos unvollständig; das wird in **einer** Zeile gemeldet (`Stated
    balance of <Konto>: opening difference <x> before <Datum>: …`), die
    einzelnen Zeilen werden dann nicht verglichen.
  - *Je Zeile*: Σ Postings bis einschließlich der Zeile gegen den genannten
    Saldo. Postings anderer Herkunft zählen ab dem Tag nach ihrem Datum; am
    eigenen Tag vor den Zeilen dieses Dokuments, wenn sie aus einem früher
    hochgeladenen Dokument stammen, sonst erst mit der letzten Zeile dieses
    Tages (die Konvention von oben). Gemeldet wird eine Zeile, deren
    Differenz nicht die der Zeile davor ist — eine falsche oder fehlende
    Buchung also einmal, mit ihrem Datum: `Stated balance of <Konto> on
    <Datum>: the postings up to and including this line sum to X, the bank
    states Z; difference D.`

  Auch hier bleibt alles gebucht; das Dokument wird `Inconsistent`.
- **Idempotenz / erneuter Import**: ein erneuter Import ersetzt das frühere
  Ergebnis des Dokuments — seine Snapshots und die Buchungen, deren Postings
  das Dokument nennen und keinen Zeilenschlüssel haben (PDF-Dokumente),
  werden gelöscht und neu angelegt (Einschränkung: Änderungen, die ein Nutzer
  an ihnen vorgenommen hat, gehen dabei verloren).
  **Idempotenz je Posting**: ein Posting mit Zeilenschlüssel bleibt stehen
  und wird über einen seiner Schlüssel + Konto wiedererkannt, aus demselben
  Dokument, aus einem überlappenden Export und aus jedem Format, das es
  schon einmal genannt hat. Die Zeile wird nicht noch einmal gebucht; die
  Bank-Attribute werden wie oben ergänzt — ein vorhandener Wert wird nie
  durch „leer“ ersetzt, ein vollständigerer Text nie durch einen gekürzten.
  Sonst wird nichts angefasst: Betrag, Wert und `memo` des Postings,
  `description`, `kind`, `executedAt` der Buchung und vom Nutzer ergänzte
  Gegen-Postings bleiben. Jedes Dokument, das die Zeile nennt, ist eine
  Quelle des Postings und zeigt die Buchung unter „Buchungen aus dem
  Dokument“. Ein Übertrag zwischen zwei eigenen Konten kommt aus beiden
  Auszügen: siehe „Zuordnen“ unten.
  Schlägt ein erneuter Import fehl, bleibt das frühere Ergebnis gebucht; der
  Grund sagt das.
- **Ergebnis am Dokument**: `parseStatus` `Parsed` (kein `parseError`),
  `Inconsistent` oder `Failed`; `parseError` enthält die Gründe als
  technische englische Texte, einer pro Zeile; `importNote`, was der Import
  außer dem Buchen getan hat (eine übernommene Kennung); `documentType`,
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
- **Stücke ohne Einstand**: ein Beleg, der nur eine Stückzahl nennt
  (`ING:Bestandsveraenderung`: Depotübertrag, Umtausch), wird mit Wert 0
  gebucht, damit der Bestand stimmt. Für zugehende Stücke bleibt das Dokument
  `Inconsistent` („Cost missing“), bis der Benutzer den Einstand als Wert des
  Postings eingetragen und neu importiert hat (der Wert bleibt, das Posting hat
  einen Zeilenschlüssel); sonst wäre jeder Gewinn daraus zu hoch. Abgehende
  Stücke verlassen die Position zum Einstand, ohne Gewinn (Hinweis in
  `importNote`). Ein Split braucht keinen Einstand.
- **Nichts zu buchen**: Dokumente ohne Buchung und Bestand
  (`ING:Kostenaufstellung`, `ING:Orderstreichung`) werden erkannt, ihrem Depot
  zugeordnet und sind `Parsed`; ihre Daten stehen in `extractedJson`.
- **Als Anfangsbestand übernehmen** (#12, `finImportOpeningBalances`,
  `DocumentImporter.openingBalances`, Arithmetik in `OpeningBalances`): ein
  Befehl an einem Dokument mit Snapshot. Er importiert das Dokument erneut
  und bucht **in derselben Transaktion**, nach den Buchungen des Dokuments
  und vor dem Abgleich, was den Büchern zu jedem Snapshot fehlt – als
  Buchungen der Art `Opening` mit dem Datum des Stichtags, Gegenkonto ist
  das Eigenkapitalkonto mit dem Kategorieschlüssel `opening` („Anfangsbestände“,
  beim ersten Mal angelegt, über den Schlüssel wiedergefunden):
  - *Depot-Snapshot mit Positionen*: je Position eine Buchung; das fehlende
    Positionskonto wird angelegt. Betrag = Stück laut Snapshot − gebuchte
    Stück bis einschließlich Stichtag; Wert = diese Stück × Wert eines Stücks
    laut Snapshot (Wert der Position / Stück, sonst der Kurs). Nennt der
    Snapshot den Einstandswert (`costValue`, aus `ING:Depotbewertung`), zählt
    dieser statt des Kurswerts. Der schon
    gebuchte Wert geht nicht ein: Er ist der Einstand früherer Käufe, kein
    Kurswert, und der Benutzer kann ihn korrigiert haben.
  - *Saldo eines Bankkontos*: eine Buchung mit genanntem Saldo − Σ Werte der
    Postings bis einschließlich Stichtag, mit beliebigem Vorzeichen.
  - *Auszug mit Saldo je Zeile* (`statedBalance`): zuerst wird der Saldo
    übernommen, den der Auszug **vor seiner ersten Zeile** impliziert (ihr
    Saldo minus ihr Wert, gegen Σ Postings vor deren Tag – die
    „opening difference“ des Abgleichs), datiert auf den Tag davor. Eine
    Eröffnung am Tag des Schlusssaldos würde nur diesen ausgleichen und jede
    Zeile im Widerspruch zu den Büchern lassen. Der Schluss-Snapshot stimmt
    danach von selbst, wenn die Zeilen vollständig sind.
  - **Nur die Differenz**: Stimmen die Stück, wird nichts gebucht, gleich wie
    die Werte stehen (der Wert in den Büchern ist ein Einstand, der des
    Snapshots ein Kurswert). Deshalb bucht ein zweiter Aufruf nichts, und ein
    korrigierter Einstand bleibt.
  - **Mehr gebucht als im Snapshot**: nichts wird gebucht, die Position wird
    in `importNote` genannt und bleibt eine Differenz des Abgleichs. Eine
    negative Eröffnung wäre in der Gewinnrechnung ein Verkauf (FIFO, mit
    einem Gewinn, den niemand realisiert hat) und verdeckte, was fehlt: ein
    Verkauf oder ein Übertrag. Ebenso eine Position ohne Wert und Kurs, und
    eine Position der Bücher, die der Snapshot nicht nennt.
  - **Keine Buchungen des Dokuments**: die Postings haben keine
    `PostingSource`, ein erneuter Import ersetzt sie also nicht.
    `Transaction.notes` nennt Dokument und Stichtag.
  - Stop-the-line bleibt: Ein Dokument, das nicht gebucht wird (Prüfung
    fehlgeschlagen, unbekanntes Konto, nicht parsbar), bekommt keine
    Anfangsbestände; angelegt werden nur Positionskonten und das
    Eigenkapitalkonto. `importNote` sagt, was getan wurde.
  - Wer einen **späteren** Auszug übernimmt, bucht die Differenz und verdeckt
    damit, was dazwischen fehlt.

### Parser vom Assistenten (#26)

Passt zu einem Bankdokument kein Skript, schreibt der Assistent auf Wunsch
eines; der Nutzer gibt es frei, und ab dann liest es diese Art von Dokument
**ohne Sprachmodell**. Implementiert in `haumacher.de.finanzen.drafting`.

- **Entwurf** („Parser erstellen lassen“ am Dokument): Das Standardmodell
  bekommt den Text des Dokuments mit Positionen, die Beschreibung der Bausteine (`parsers/README.md`) und kurze
  Beispiele (`parsers/EXAMPLES.md`). Das Skript läuft in der Sandbox; was
  dabei herauskommt, geht zur Korrektur zurück, höchstens acht Runden. Es
  läuft im Hintergrund, mit Fortschritt und Abbruch.
- **Ob ein Entwurf besteht, entscheidet die Anwendung**: alle Checks des
  Skripts und die der Anwendung (`DocumentChecks`); es muss etwas zu buchen
  oder zu vergleichen geben; zwei Salden unterscheiden sich genau um die
  Buchungen dazwischen; keine festen Positionen und keine Werte des
  Dokuments im Skript; und es darf auf kein Dokument passen, das schon ein
  anderes Skript liest.
- **Freigabe** (Seite „Parser“): links, was gelesen wurde, samt Beträgen des
  Dokuments, die das Skript nicht verwendet, rechts das Dokument. Zahlen
  prüft die Anwendung gut, Namen, Daten und Kontonummern kaum - darauf kommt
  es beim Vergleich an. Vor der Freigabe wird der Entwurf für nichts
  verwendet; danach wird das Musterdokument sofort importiert.
- **Neue Art**: Freigegeben sind die Arten von Ergebnissen, die der Nutzer
  gesehen hat (`approvedKinds`: Kauf, Bestand, ...). Das erste Dokument mit
  einer anderen Art (der Parser kannte nur Käufe, jetzt kommt ein Verkauf)
  ist `Inconsistent`, bis der Nutzer es mit „Art freigeben“ bestätigt.
- **Abschalten** lässt Gebuchtes stehen. Bringt ein Update der Anwendung ein
  Skript für dasselbe Dokument mit, gewinnt das mitgelieferte. „Als Datei
  speichern“ gibt das Skript zum Übernehmen in die Anwendung aus.
- Ein Scan ohne Text bekommt keinen Parser.

### Belege über den Assistenten (#20)

Implementiert in `haumacher.de.finanzen.receipt` (`Receipts`,
`ReceiptMatching`, `ReceiptFacts`, `ReceiptReader`/`AiReceiptReader`).

- **Wann der Assistent liest**: (a) der Import erkennt den Typ und **kein
  Parser-Skript passt** - statt „Failed, no parser fits“; (b) der Nutzer
  lädt die Datei mit „Beleg hochladen“ hoch oder markiert ein Dokument mit
  „Als Beleg lesen“ (Kategorie `Receipt`): dann wird kein Skript probiert.
  **Nie**: ein Dokument, zu dem ein Skript passt; eines, dessen
  `documentType` von Hand gesetzt ist; eines, zu dem mehrere Skripte passen
  (`Failed`, mehrdeutig).
- **Der Lauf**: ein Austausch mit dem Standardmodell über die Engine-Funktion
  `aiChat` (`AIScriptFunctions.chat`), der Beleg als Anhang (siehe unten), das
  Antwortformat ein JSON-Schema (`ReceiptFacts.schema()`), **keine Tools**:
  das Modell kann nichts nachschlagen und nichts ändern. Es läuft als der
  angemeldete Nutzer, wird als dessen Lauf aufgezeichnet und zählt gegen
  dessen Limits. Gesendet werden der Inhalt des Belegs sowie Name, Art und
  eigene Kennungen der Einkommens-/Aufwandskonten und der Konten mit eigener
  Kennung - keine IBANs, Konto- oder Depotnummern, keine Buchungen. 
- **Wie ein PDF gesendet wird, entscheidet der Anbieter** (Einstellung `pdf-input` am
  Eintrag des `LLMProviderService`, bei den mitgelieferten Anbietern die Variable
  `tl_<anbieter>_pdf_input`): `file` sendet die Datei selbst (Vorgabe für Anthropic),
  `convert` je Seite Text und Bild. Ein selbst betriebener Server, der nur Text und
  Bilder annimmt, braucht `convert`. Vorausgesetzt wird ein Modell, das Bilder liest.
  Umgewandelt werden höchstens `pdf-max-pages` Seiten (Vorgabe 20); das Modell erfährt,
  dass Seiten fehlen, und meldet dann ein Problem, statt einen Gesamtbetrag zu raten.
- **Stop-the-Line**: antwortet das Modell nicht (kein Anbieter, kein
  Schlüssel, das Modell lehnt die Datei ab, Limit erreicht, unbrauchbare
  Antwort, „kein Beleg“), ist das Dokument `Failed` mit den Gründen der
  Skripte und in der letzten Zeile dem Grund des Assistenten („The assistant
  did not read the document, nothing is proposed: …“). Es bleibt im Eingang.
- **Der Assistent liefert Fakten** (`ReceiptFacts`: Datum, Gesamtbetrag,
  Währung, Aussteller, Gegenstand, Belegnummer, genannte Kennungen,
  vorgeschlagenes Konto), **der Code entscheidet**:
  - **Konto** = das Konto, dessen eigene Kennung (`IdentifierKind.Custom`
    mit `AccountIdentifier.kindName`, z. B. „Kennzeichen“; am Belegdatum
    gültig) der Beleg nennt; verglichen in der Normalform von `BookingTexts`
    (`S-XY 1234` = `SXY1234`). Nennt er keine: das Konto, zu dem das
    Dokument schon gehört (Upload in der Kontosicht); sonst das vom
    Assistenten dem Namen nach vorgeschlagene, wenn genau ein Konto so heißt
    (der Hinweis sagt das). Kennungen mehrerer Konten oder nichts davon:
    **kein Konto**, der Nutzer wählt. Nie eine Wertpapierposition.
  - **Zahlung** (`ReceiptMatching.payment`, pure): unter den offenen Fällen
    (`Transactions.unbalanced()`, kein Scan aller Buchungen) die einseitige
    Buchung mit offenem Betrag = −Gesamtbetrag, deren Tag höchstens 7 Tage
    vor und 60 Tage nach dem Belegdatum liegt. Zuerst zählen die, deren Text
    Aussteller oder Belegnummer nennt; darunter die zeitlich nächste. Sind
    mehrere gleich nah: **keine** wird vorgeschlagen, sie stehen als
    Kandidaten am Dokument.
- **Der Vorschlag steht am Dokument**, nichts ist gebucht: `parseStatus`
  `Proposed`, die Fakten in `extractedJson` und in `receiptDate`,
  `receiptTotal`, `receiptCounterparty`, `receiptPurpose`, `receiptNumber`
  (vom Nutzer korrigierbar), das Konto in `account`, die Zahlung in
  `proposedPayment` bzw. `paymentCandidates`; `parseError` nennt den
  Vorschlag in einer Zeile (Spalte im Eingang), `importNote`, wie Konto und
  Zahlung gefunden wurden. Herkunft: `documentType` = `Receipt:Assistant`,
  `parserVersion` = `assistant:` + Modell.
- **Annehmen** (`finImportAccept`, `finImportAcceptNew`): der Vorschlag wird
  als Ergebnis in der festen Struktur der Skripte (eine Transaction, ein
  Posting des Betrags auf `{"document": true}`, Zeilenschlüssel
  `receipt:` + Content-Hash) vom `BookingStep` gebucht - ohne automatische
  Regeln, die Auszugszeilen beschreiben. Nennt der Vorschlag eine Zahlung,
  wandert dieses Posting in deren Buchung (`Assignments.merge`,
  `assignedBy = Receipt`) und der Beleg in `attachedDocuments`: die Zahlung
  ist ausgeglichen. **Ohne Zahlung** bleibt die Buchung einseitig auf dem
  Konto des Belegs, mit dem Beleg als Anhang, als offener Fall im Eingang;
  kommt die Zahlung später, führt „Gegenkonto zuweisen“ mit diesem Konto
  beide zusammen (`Assignments.partner` kennt das Posting eines Belegs und
  nimmt dafür das Zahlungsfenster statt der drei Tage einer Umbuchung).
  **Der Beleg folgt seinem Posting**: ein Anhang ist entweder vom Nutzer
  angehängt oder der Beleg eines Postings (Dokument einer Quelle mit
  Zeilenschlüssel `receipt:…`, `Assignments.receiptsOf`). Der zweite gehört
  zur Buchung, die dieses Posting hält, durch jede Operation, die es bewegt
  (`Assignments.follow`): Zusammenführen nimmt ihn mit, „Zuordnung
  zurücknehmen“ nimmt ihn in die wieder eigene Buchung des Postings mit und
  entfernt ihn aus der Zahlung, erneutes Zuweisen bringt ihn zurück. Was
  der Nutzer selbst angehängt hat, bleibt beim Zurücknehmen, wo es ist; wird
  beim Zusammenführen die geleerte Buchung gelöscht, gehen ihre Anhänge und
  Notizen an die verbleibende.
  Abgelehnt wird mit dem Grund (nichts gebucht, Vorschlag bleibt): kein
  Konto, kein Datum, kein Betrag in EUR, mehrere Kandidaten ohne Wahl, die
  Zahlung ist nicht mehr offen oder hat einen anderen Betrag.
- **Ablehnen** (`finImportReject`): nichts wird gebucht, Status `Rejected`.
- **Idempotenz**: ein angenommener Beleg (`Parsed`, Typ `Receipt:Assistant`)
  wird vom Import nicht erneut gelesen und nicht erneut gebucht; ein zweites
  Annehmen wird abgelehnt. „Importieren / neu parsen“ an einem offenen oder
  abgelehnten Vorschlag probiert erst wieder die Skripte und lässt sonst den
  Assistenten neu lesen. „Konto zuweisen“ an einem gelesenen Beleg setzt nur
  das Konto.
- Ein Beleg in fremder Währung erhält keinen `receiptTotal`: der Nutzer
  trägt den EUR-Betrag ein.

### Gewinne der Depotpositionen (#23)

**Gebucht werden Tatsachen, Gewinne werden berechnet.** Ein Kauf bucht +Stück
und +EUR auf das Positionskonto, ein Verkauf −Stück und −EUR (Kurswert);
Gebühren, Steuern und Stückzinsen sind eigene Postings. Es gibt kein
Gewinn-Posting und kein gespeichertes Ergebnis: Ein realisierter Gewinn hängt
an der ganzen Vorgeschichte, und ein später importierter älterer Kauf würde
jeden gespeicherten Wert verfälschen. Alle Zahlen kommen aus
seiteneffektfreien Funktionen über die Postings (`haumacher.de.finanzen.ledger`:
`Lots` rechnet, `Gains` liest die Bücher, `GainFunctions` stellt sie als
TL-Script `finGain…` bereit).

- **Lose, FIFO** je Positionskonto: Die Postings werden Tag für Tag genommen
  (`PostingOrder`; innerhalb eines Tages Zugänge vor Abgängen). Ein Posting mit
  positivem Betrag eröffnet ein Los (Stück; Einstand = sein Wert plus die
  Kosten seiner Buchung), eines mit negativem verbraucht die ältesten Lose.
  **Realisierter Gewinn** eines Verkaufs = Erlös (−Wert des Postings minus die
  Kosten der Buchung) − Einstand der verbrauchten Lose. Die übrigen Lose sind
  der **Einstand** der Position.
- **Kosten, Steuern, Erträge** entscheidet das Konto des Postings: der
  Kategorie-Schlüssel des Kontos oder des nächsten Kontos darüber (`fee`,
  `expense` → Kosten; `tax` → Steuern; `interest`, `dividend`,
  `distribution`, `income` → Erträge), ohne Schlüssel die Kontoart (Aufwand →
  Kosten, Ertrag → Erträge). In der Buchung eines Kaufs oder Verkaufs gehören
  sie zum Wertpapier-Posting; bei mehreren Wertpapier-Postings nach der Größe
  der Werte verteilt. Kosten stecken im Einstand bzw. mindern den Erlös;
  **Steuern** werden getrennt summiert und sind nie Teil von Einstand oder
  Erlös; **Stückzinsen** (Kategorie `interest`) sind Ertrag der Position –
  negativ beim Kauf, positiv beim Verkauf.
- **Erträge außerhalb eines Handels** (Dividende, Ausschüttung, Zinsen) haben
  kein Posting auf der Position. Das Ertrags- und die Steuer-Postings nennen
  das Wertpapier (`Posting.instrument`); sie zählen für die Position dieses
  Wertpapiers in dem Depot, zu dem ihr Dokument gehört (`Document.account`),
  sonst für die einzige Position des Wertpapiers. Gibt es mehrere und sagt
  kein Dokument, welche, zählen sie nur beim Wertpapier (Seite „Wertpapiere“).
- **Unrealisierter Gewinn** = Kurswert − Einstand. Kurswert = Bestand × Wert
  eines Stücks im Referenz-Snapshot der Position (Wert ÷ Stück des Snapshots –
  das ist auch bei Prozentnotiz und Fremdwährungskurs EUR –, sonst sein Kurs);
  das Kursdatum ist der Stichtag dieses Snapshots. Ohne Bestand oder ohne
  Kurs gibt es keinen (leer, nicht 0).
- **Umtausch, Fondsfusion** (#24): Die Bank schickt je Seite ein Dokument. Der
  Import legt beide Seiten in **eine** Buchung (gleiches Depot, höchstens 10
  Tage auseinander, der Grund der einen Seite nennt WKN oder ISIN der anderen,
  das genannte Verhältnis passt, genau ein Treffer; `Exchanges`). Das neue
  Wertpapier übernimmt dann die Lose des alten mit Anschaffungstagen und
  Einstand - berechnet, nicht gespeichert; ein eingetragener Wert geht vor.
  Fehlt das Dokument der neuen Stücke, ergänzt „Erhaltene Stücke ergänzen“ im
  Journal sie nach dem Verhältnis; kommt es später, wird es wiedererkannt.
  „Zuordnung zurücknehmen“ trennt beide Seiten wieder.
- **Einstand laut Bank** (#24, `StatedCosts`): Nennt ein Snapshot Einstandswerte
  (Depotbewertung), stellt der Reiter „Einstand“ im Bestandsabgleich sie dem
  Einstand der Bücher an diesem Tag gegenüber. Für die gewählten Positionen
  bucht „Einstand übernehmen“ den Unterschied gegen das Eigenkapitalkonto der
  Anfangsbestände: als Wert der Stücke, die ohne Einstand eingingen (ihr
  Dokument ist damit vollständig), sonst als Korrektur ohne Stückzahl am
  Stichtag. Bei abweichender Stückzahl wird nichts übernommen.
- **Gehört zu** (`Instrument.belongsTo`, #24): Erträge, Kosten und Steuern eines
  Wertpapiers, das zu einem anderen gehört (das Recht, auf das eine
  Wahldividende gezahlt wird), zählen bei diesem.
- **Sonderfälle**: Anfangsbestand (Buchungsart `Opening`, sein Wert ist der
  Einstand; aus einem Auszug übernommen – „Als Anfangsbestand übernehmen“,
  siehe Import-Pipeline – ist das der Kurswert am Stichtag, Gewinne zählen
  also ab diesem Tag; wer seine Anschaffungskosten kennt, ändert den Wert
  beider Postings der Eröffnungsbuchung, eine einseitige Änderung meldet
  `balanceStatus`; das Eigenkapital-Gegenposting ist weder Kosten noch Steuer
  noch Ertrag) und Depotübertrag herein (Art `Transfer`, positiver Betrag)
  eröffnen ein Los zum gebuchten Wert; Depotübertrag hinaus (Art `Transfer`,
  negativer Betrag) verbraucht Lose zum Einstand ohne Gewinn, der gebuchte
  Wert zählt nicht; Split (Art `Split`, Wert 0) skaliert die Stückzahl der
  offenen Lose, der Einstand bleibt; ein Posting ohne Stück mit Wert
  (Kapitalrückzahlung) ändert den Einstand der offenen Lose. Ein Verkauf von
  mehr als dem Bestand rechnet den ungedeckten Teil mit Einstand 0 und meldet
  ihn als „Verkauft ohne Bestand“ – es fehlt ein Kauf; nichts bricht ab.
- **Zeitraum**: realisierter Gewinn, Erträge, Kosten und Steuern für ein Jahr
  oder insgesamt; Einstand und unrealisierter Gewinn sind der Stand von heute.
  **Ergebnis** (vor Steuern) = realisiert + Erträge − Kosten außerhalb von
  Käufen und Verkäufen (die Handelskosten stecken schon in Einstand und
  realisiertem Gewinn), über die ganze Zeit zuzüglich des unrealisierten
  Gewinns; ein einzelnes Jahr hat keinen eigenen unrealisierten Gewinn, weil
  die Bücher keinen Kurs zu seinem Beginn kennen. Depot = Summe seiner
  Positionen, auch der aufgelösten.
- **Gewinn laut Bank**: Nennt eine Verkaufsabrechnung ihren
  Veräußerungsgewinn, steht er als Referenzwert am Wertpapier-Posting
  (`Posting.statedGain`, wie `statedBalance`). Die Depots-Seite zeigt die
  Abweichung des FIFO-Gewinns davon; ungleich 0 heißt meist: ein früherer Kauf
  fehlt oder der Einstand eines Anfangsbestands stimmt nicht. Der Status des
  Dokuments ändert sich dadurch nicht.
- **Dokumenttyp `ING:Ertragsabrechnung`** (Dividendengutschrift,
  Ertragsgutschrift, Ausschüttung, Zinsgutschrift): eine ausgeglichene Buchung
  aus Gutschrift auf dem Verrechnungskonto, Bruttoertrag auf der Kategorie
  `dividend`/`distribution`/`interest` und Steuern auf `tax`, Ertrag und
  Steuern mit dem Wertpapier. **Ohne echtes Muster geschrieben** (nach dem
  Aufbau der Wertpapierabrechnung, mit erfundenen Testdokumenten); dasselbe
  gilt für das Lesen des Gewinns laut Bank. Was ein echtes Dokument anders
  druckt, zeigt sich als „passt nicht“ oder als fehlgeschlagene Prüfung, nicht
  als falsche Buchung.
- **Nicht enthalten**: zeitgewichtete Rendite je Jahr, steuerliche
  Sonderregeln (Teilfreistellung, Vorabpauschale, Verlusttöpfe) – die Bank
  rechnet den steuerlichen Gewinn danach, die Abweichung zeigt es.

### Zuordnen: Gegenkonto, Vorschläge, Regeln (#21)

Eine Auszugszeile kennt nur die Seite ihres Kontos und ist `Unbalanced`. Die
Gegenseite ordnet der Nutzer zu, möglichst ohne jede Zeile einzeln zu öffnen
(`haumacher.de.finanzen.assign`: `Assignments` schreibt, `Suggestions` und
`RuleMatching` lesen, `AssignFunctions` sind die TL-Script-Funktionen
`finAssign…` der Views). Alles arbeitet auf den Attributen der Postings,
nie auf einem Format: CSV-Export, PDF-Auszug und PayPal verhalten sich gleich.

- **Offene Zeile**: eine Buchung mit Postings, deren Werte nicht 0 ergeben.
  Was sie sagt, steht an ihrem Zeilen-Posting (dem ersten Posting, das ein
  Dokument nennt, sonst dem ersten); ihr Betrag ist der offene Betrag.
- **Gegenkonto zuweisen** (Eingang: Mehrfachauswahl + Befehl, oder je Zeile
  direkt in der Spalte „Gegenkonto“): jede gewählte Buchung erhält *ein*
  Posting auf dem Konto mit `value` = −Σ ihrer Posting-Werte und `amount` =
  `value`. Ein Befehl ist eine Transaktion, alles oder nichts; abgelehnt wird
  mit Grund, wenn das Konto an ein Wertpapier gebunden ist (Stückzahlen
  lassen sich nicht ableiten), eine Buchung schon ausgeglichen ist oder ihre
  Zeile auf eben diesem Konto liegt. Optional: Buchungsart, Memo, „Als Regel
  merken“. Ein fehlendes Konto legt „Neues Konto…“ im Dialog an. Eine Zeile
  für mehrere Konten (Split) bleibt Sache des Buchungsformulars; dort füllt
  der Betrag eines Postings auf einem Geldkonto den Wert vor.
- **Vorschlag** je offener Zeile, in dieser Reihenfolge:
  1. **Regel** (`BookingRule`): die aktiven Regeln nach `priority` (kleinste
     Zahl zuerst, dann Name); die erste, deren Bedingungen alle gelten und
     deren Gegenkonto verwendbar ist (kein Wertpapierkonto, nicht das Konto
     der Zeile). Bedingungen: Konto der Zeile, „enthält“ für
     Auftraggeber/Empfänger, Verwendungszweck und Buchungstext (in der
     Normalform von `BookingTexts`: Groß-/Kleinschreibung, Umlaute,
     Leerzeichen und Satzzeichen zählen nicht), Richtung (Eingang/Ausgang),
     Betrag von/bis (ohne Vorzeichen, inklusive). Eine Regel ohne jede
     Bedingung passt auf nichts.
  2. **Wie bisher**: die früheren Zeilen desselben Kontos und derselben
     Richtung, die mit genau einem Gegen-Posting ausgeglichen wurden. Erste
     Gruppe mit Fällen entscheidet: gleicher Auftraggeber/Empfänger *und*
     gleicher Verwendungszweck (ein Fall genügt); gleicher
     Auftraggeber/Empfänger (mindestens 2 Fälle); ohne Auftraggeber:
     übereinstimmender Verwendungszweck (mindestens 2); ohne beides: gleicher
     Buchungstext (mindestens 2). Vorgeschlagen wird das häufigste Gegenkonto;
     bei Gleichstand zweier Konten: kein Vorschlag.

  „Vorschläge übernehmen“ wendet sie auf die gewählten Zeilen an, ohne Auswahl
  nach Rückfrage mit der Anzahl auf alle.
- **Automatische Regeln**: eine Regel mit `automatic` gleicht passende Zeilen
  beim Import aus — im Buchungsschritt nach dem Buchen und Wiedererkennen und
  vor den Abgleichen, nur für Buchungen, die dieser Lauf neu angelegt hat und
  die ein einziges Posting haben. Es entscheidet dieselbe Regel wie beim
  Vorschlag: ist die erste passende Regel nicht automatisch, bleibt die Zeile
  offen. `importNote` nennt, wie viele Zeilen welche Regel ausgeglichen hat.
  Eine Regel greift **nur beim ersten Buchen** einer Zeile: ein erneuter
  Import erkennt die Zeile wieder und lässt sie, wie sie ist — auch nach
  einem Zurücknehmen.
- **Nichts geschieht unsichtbar**: das Posting, das eine Zuordnung in die
  Buchung gebracht hat, trägt `Posting.assignedBy` (`Manual`: Befehl oder
  Spalte; `History`, `Rule`: übernommener Vorschlag; `Automatic`: Regel beim
  Import), die Buchung nennt die Regel in `Transaction.appliedRule`. Das
  Journal zeigt beides und filtert „Automatisch zugeordnet“ und „Zugeordnet“.
- **Zuordnung zurücknehmen** (Journal) wirkt nur auf markierte Postings: ein
  markiertes Posting ohne Quelle wird entfernt; ein markiertes Posting, das
  ein Dokument nennt (die andere Hälfte einer Umbuchung), wird nie entfernt,
  sondern wieder eine eigene einseitige Buchung. Postings aus Dokumenten und
  von Hand erfasste bleiben. Beschreibung und Art, die eine Regel gesetzt
  hat, bleiben stehen.
- **Umbuchung zwischen eigenen Konten** — zwei Hälften, je eine im Auszug
  jedes Kontos; Fenster ±3 Tage (`Assignments.TRANSFER_WINDOW_DAYS`,
  verglichen werden alle Tage beider Seiten: `executedAt`, Buchungstag,
  Valuta), Betrag gleich, Texte zählen nicht (die Seiten beschreiben
  einander):

  | Reihenfolge | Was geschieht |
  |---|---|
  | Zeile auf A zugeordnet → Auszug von B kommt später | Der Import von B erkennt in der Zeile das von der Zuordnung angelegte Posting auf B (markiert, noch ohne Quelle): es erhält Quelle und Bank-Attribute, nichts wird gebucht. Mehrere Kandidaten: der zeitlich nächste; gleich nahe: mögliche Dublette, der Nutzer entscheidet. |
  | Beide Hälften schon importiert → Zeile auf A wird B zugeordnet | Gibt es auf B eine einseitige Buchung mit dem Gegenbetrag im Fenster, wird kein Gegen-Posting angelegt: ihr Posting wandert in die Buchung von A (deren Beschreibung bleibt), die geleerte Buchung wird gelöscht. Mehrere Kandidaten: die zeitlich nächste, dann die erste im Kontoblatt. Der Dialog listet die Gegenstücke vorab und kann das Zusammenführen abschalten; die Spalte, „Vorschläge übernehmen“ und automatische Regeln führen ebenso zusammen. |

  In beiden Fällen stimmen die Salden von B, weil die Zeile von B genau
  einmal in den Büchern steht.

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
  identifiers  AccountIdentifier[] (AccountNumber | IBAN | DepotNumber | Category | Custom, mit
                               Gültigkeitszeitraum; Category = Schlüssel einer Kategorie der Parser-Skripte,
                               z. B. "fee"; Custom = eigene Kennung mit Namen in kindName, z. B.
                               "Kennzeichen": ein Beleg, der sie nennt, gehört zu diesem Konto)
  holders      tl.accounts:Person[]   Inhaber (Benutzer); mehrere = gemeinsames Konto
  effectiveHolders             berechnet: die eigenen Inhaber, sonst die des nächsten Kontos darüber, das
                               welche hat
  openedAt, closedAt

Institution                   Stammdatum der Konten (nicht Teil der Kontenhierarchie)
  name, bic, bankCode, notes

Instrument                    ISIN-keyed
  isin, wkn, name, kind (Stock | Fund | ETF | Bond | Certificate | Other)
  belongsTo    Instrument?     das Wertpapier, bei dem dieses zählt (z. B. Aktie zu einem Dividendenrecht)

Document                      Quelldokument oder Beleg
  fileName, uploadedAt, mimeType
  category     enum            Source | Receipt (Receipt: kein Skript wird probiert, der Assistent liest)
  documentType string          z. B. "ING:Wertpapierabrechnung"; "Receipt:Assistant" = vom Assistenten gelesen
  parserVersion string         Skript-Version, oder "assistant:" + Modell
  parseStatus  enum            Pending | Parsed | Inconsistent | Failed | Ignored | NotApplicable |
                               Proposed (Vorschlag des Assistenten, nichts gebucht) | Rejected (abgelehnt)
  parseError   string?         mehrzeilig: die Gründe des Imports, einer pro Zeile
  contentHash  string          für Doc-Level-Dedup
  originalFile binary
  extractedJson text           Audit-Trail der Parser-Extraktion bzw. der vom Assistenten gelesenen Fakten
  notes        string?
  account      Account?        Konto, zu dem das Dokument gehört (Upload in der Kontosicht, Zuweisung,
                               oder vom Import gesetzt, wenn das Dokument sein Konto nennt)
  importNote   string?         was der Import außer dem Buchen getan hat (z. B. Kennung übernommen)
  missingIdentifiers MissingIdentifier[]   composite: Kennungen ohne Konto des letzten Imports
  possibleDuplicates PossibleDuplicate[]   composite: nicht gebuchte Zeilen, die schon gebucht sein können
  receiptDate, receiptTotal, receiptCounterparty, receiptPurpose, receiptNumber
                               der Vorschlag zu einem Beleg: was beim Annehmen gebucht wird (korrigierbar)
  proposedPayment Transaction? die offene Zahlung, die der Vorschlag vervollständigt
  paymentCandidates Transaction[]  Zahlungen, die gleich gut passen (dann wird keine vorgeschlagen)

MissingIdentifier             Kennung ohne Konto, mit dem Vorschlag für das anzulegende Konto
  kind, value                 wie der Import sie sucht (IBAN | DepotNumber, normalisiert)
  role         enum            DocumentAccount | OtherAccount
  name, accountType, institution, institutionName          Vorschlag, vom Nutzer korrigierbar
  holders      Person[]       Vorschlag: die Benutzer, deren Namen das Dokument als Inhaber nennt
  existingAccount Account?    stattdessen: dieses Konto erhält die Kennung

PossibleDuplicate             Zeile, die der Import weder gebucht noch zusammengeführt hat
  account, lineHash, line, day, amount, text
  candidates   Posting[]      die Postings mit demselben Betrag und Tag aus anderer Quelle
  decision     enum?           SameBooking | SeparateBooking (leer = offen)
  target       Posting?       bei SameBooking: der Kandidat

Transaction                   eine Buchung mit ≥2 Postings (einseitig, solange Unbalanced);
                              hält, was ihren Postings gemeinsam ist
  executedAt                  der wirtschaftliche Tag (Import: aus dem Dokument)
  description                 freier Titel; vom Import nur beim Anlegen vorbelegt
  kind          enum           Buy | Sell | Dividend | Credit | Transfer | … (Hinweis, nicht semantisch)
  balanceStatus enum           Balanced | Unbalanced | Inconsistent — vom Modell berechnet (BalanceStatusRule)
  postings      Posting[]      composite, Σ value muss 0 sein
  attachedDocuments Document[]
  notes         text?
  appliedRule   BookingRule?   die Regel, deren Gegenbuchung die Buchung ausgeglichen hat

Posting                       Eintrag auf einem Konto
  account                     Konto-Ref
  amount    Double            in der Commodity des Kontos (EUR oder Stück)
  value     Double            Bewertung in EUR (für Balance-Check)
  memo      String?           freier Text des Nutzers
  assignedBy enum?            Manual | History | Rule | Automatic | Receipt (das Posting eines Belegs,
                              das eine Zahlung vervollständigt hat): gesetzt an einem Posting, das eine
                              Zuordnung in die Buchung gebracht hat (nur diese nimmt „Zuordnung
                              zurücknehmen“ zurück)
  instrument → Instrument?    das Wertpapier, für das ein Posting auf einem anderen Konto als seiner
                              Position steht (Ertrag einer Dividende, deren Steuer, eine Gebühr); die
                              Kosten und Steuern eines Handels brauchen es nicht (#23)
                              -- was die Bank zu der Bewegung sagt; schreibt nur der Import, alles optional --
  bookingDate, valueDate      Buchungstag und Valuta der Bank auf diesem Konto
  counterparty, counterpartyAccount, counterpartyBic, counterpartyEmail
  purpose   String?           Verwendungszweck wie geschrieben (mehrzeilig)
  bookingText                 Buchungstext der Bank ("Lastschrift")
  reference                   Referenz der Bank; beim Wertpapier-Posting die Ordernummer
  relatedReference, invoiceNumber
  endToEndReference, mandateReference, creditorId          SEPA
  statedBalance Double?       Saldo nach der Zeile laut Bank (Referenzwert, nie die Wahrheit)
  originalAmount, originalCurrency, exchangeRate           Fremdwährung
  price, tradingVenue, executionTime                       Wertpapier-Posting eines Handels
  statedGain Double?          Veräußerungsgewinn laut Verkaufsabrechnung am Wertpapier-Posting
                              (Referenzwert; der Gewinn der Bücher wird aus den Losen berechnet, #23)
  sources   PostingSource[]   composite: je Dokument, das die Bewegung nennt, eine Quelle; die erste ist
                              das Dokument, aus dem gebucht wurde (leer bei Postings von Hand)
  sourceDocuments Document[]  berechnet: die Dokumente der Quellen

PostingSource                 ein Dokument, das die Bewegung eines Postings nennt
  document  Document
  documentType String?        als welcher Dokumenttyp die Zeile gelesen wurde
  line      Integer?          Zeile in diesem Dokument, 1 = dessen älteste Zeile (Reihenfolge innerhalb
                              eines Tages; nur innerhalb eines Dokuments vergleichbar)
  lineHash  String?           Zeilenschlüssel in diesem Format für den idempotenten Import (CSV: Hash;
                              PayPal: "PayPal:" + Transaktionscode); leer bei Dokumenten als Ganzes

ParserScript                  ein vom Assistenten entworfener Parser (#26)
  documentType text, script text, state Draft | Active | Inactive
  sample       Document?      das Dokument, für das er entworfen wurde; summary = was er daraus las
  author, createdAt, approvedBy, approvedAt, approvedKinds (gesehene Arten von Ergebnissen)

BookingRule                   wiederkehrende Gegenbuchung: Vorschlag oder automatisch beim Import
  name, active, priority      Reihenfolge: kleinste Zahl zuerst
  sourceAccount Account?      Bedingung: Konto der Zeile
  counterpartyContains, purposeContains, bookingTextContains   Bedingungen in Normalform
  direction    enum?           Any | Incoming | Outgoing
  amountFrom, amountTo        Bedingung: Betrag ohne Vorzeichen
  counterAccount Account      Ergebnis: Gegenkonto
  kind?, description?         Ergebnis: Art und Beschreibung der Buchung, nur wenn gesetzt
  automatic                   beim ersten Buchen einer Zeile anwenden

Snapshot                      Stichtagsbestand zur Validierung
  account, snapshotDate, totalValue
  sourceDocument Document      Pflicht: Snapshots entstehen nur durch den Import eines Dokuments
  positions  SnapshotPosition[]   nur bei Depot- und Positions-Snapshots befüllt

SnapshotPosition
  instrument, quantity, price?, value?
  costValue?                  Einstandswert laut Bank (Depotbewertung)
```

Anzeigenamen berechnet das Modell (`<label>`-Annotation, Regeln in
`haumacher.de.finanzen.ledger.Accounts`): ein Konto heißt „Girokonto (ING, …1234)“ — Name, Institut
und die letzten vier Zeichen der Hauptkennung, bei Unterkonten ohne eigene Kennung die des nächsten
Kontos darüber —, eine Buchung „Datum Beschreibung“, ein Snapshot „Konto, Stichtag“, ein Posting
„Konto: Betrag“. Was eine Tabelle von einer Buchung in einer Zeile zeigt — Konten,
Auftraggeber/Empfänger, Umsatz, offener Betrag — wird aus ihren Postings berechnet
(`haumacher.de.finanzen.ledger.Transactions`). Bestand, Buchwert und Snapshot-Abgleich einer Depotposition werden zur Anzeige aus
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
  externe Agenten (OAuth-Anmeldung oder persönliches Zugriffstoken). Er bietet eigene
  Werkzeuge für die tägliche Arbeit (`haumacher.de.finanzen.agent.FinanceTools`): Eingang,
  Konten und Kontoblatt lesen, Dokumente hochladen und importieren, fehlende Konten anlegen,
  mögliche Dubletten entscheiden, Anfangsbestände übernehmen, Belege annehmen oder ablehnen,
  offene Zeilen zuordnen, Vorschläge übernehmen und Zuordnungen zurücknehmen; daneben die
  allgemeinen Werkzeuge zum Lesen des Modells, Abfragen und Ändern von Daten. Eine Datei geht
  nicht durch das Sprachmodell: `prepare_upload` (Werkzeug der Engine) nennt eine Adresse
  (`/finanzen/mcp-upload/…`), die 15 Minuten lang genau eine Datei annimmt, und die Kennung der
  Datei; `import_document` importiert sie. Die Daten, die Albert liest,
  gehen an den Anbieter. Verbinden: `claude mcp add -t http finanzen http://<host>/finanzen/mcp`;
  zum Arbeiten braucht die Anmeldung „Daten lesen“ und „Daten ändern“, für `change_data` auch
  „TL-Script ausführen“.
- **Engine-Version**: TopLogic 8.1.0-alpha5 auf Java 21 (Releases aus dem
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
  Schritt rc1→8.1.0-alpha1→8.1.0-alpha2 (2026-12-12): Für beide Releases war kein
  Migrationsguide veröffentlicht; maßgeblich waren die Migrationsabschnitte der Tickets
  (#30680, #30084, #30513, #30514, #30522, #30551, #30711, #30717). Keiner verlangte eine
  Änderung an der App und keine eigene Datenmigration. Die Engine-Migrationen (Module
  `tl-element` und `tl-model-wysiwyg`) liefen auf einer Kopie der rc1-Entwicklungs-DB
  fehlerfrei. `LabelProviderByExpression` (Labels im Modell, Auswahl in `accounts.view.xml`)
  ist seitdem veraltet, funktioniert aber weiter (#30084).
  Schritt 8.1.0-alpha2→alpha3→alpha4→alpha5 (2026-12-24), nach den Guides
  `https://dev.top-logic.com/tl/content/releases/preview-8.1.0/TL_<neu>/migration-<alt>-to-<neu>.md`:
  `<composition-table>` heißt `<attribute-table>` (#30937), `scope-prefix` am persönlichen
  Zugriffstoken des MCP-Endpunkts (#30944), die Secret-Kette des Debian-Pakets ersetzt die
  Vorgabe der Engine (`config:override`, #30859), `aiChat` mit dem Ausgabelimit des Modells
  (#30941). Eigene Umgehungen entfallen: PDF-Umwandlung für Belege (#30842), Upload für
  Agenten (#30843). Keine eigene Datenmigration; die Engine-Migrationen liefen auf einer
  Kopie der alpha2-Entwicklungs-DB fehlerfrei. Sie löschen beim ersten Start die
  aufgezeichneten Sitzungen der KI-Agenten (#30801); Buchungsdaten sind nicht betroffen.

## Status

| Bereich | Stand |
|---|---|
| TopLogic-App | startet mit Datenmodell, Login-Seite und React-Views (TopLogic 8.1.0-alpha5) |
| Zugriffsrechte | Gruppe `user` (Rolle `SecurityStructure.user` am Security-Root) darf alle `finanzen`-Typen lesen/ändern/anlegen/löschen; Konfiguration in `conf/finanzen.conf.config.xml` |
| Datenmodell | erste Iteration als `finanzen.model.xml` (Account-Hierarchie, Transaction+Posting, Snapshot) |
| I18N | Labels und Tooltips für jeden Type/Attribut/Classifier in `messages_en` und `messages_de` |
| Parser-Bausteine Java | in der App (`haumacher.de.finanzen.parser`): `PageText`, `Region`, Regionen/Spalten, Feld-Extraktor, Wert-Parser; als TL-Script-Funktionen mit Präfix `fin` |
| Parser ING-Wertpapierabrechnung (Java) | funktioniert für 2 Layout-Varianten (Kauf) |
| PDF-Kontoauszug und PayPal | `ING:Kontoauszug` (mehrseitig, Überträge, alter/neuer Saldo als zwei Referenzbestände), `PayPal:Aktivitaeten` (Transaktionscode als Zeilenschlüssel, Gebühr als eigenes Posting); dieselbe Buchung aus PDF-Auszug und CSV-Export wird als eine erkannt |
| Weitere Parser-Skripte | `ING:Bestandsveraenderung` (Depotübertrag, Umtausch, Split), `ING:Depotbewertung` (CSV, Snapshot mit Einstandswerten), `ING:Kostenaufstellung` und `ING:Orderstreichung` (nur erkannt, nichts zu buchen), `ING:Bestandsdetails` (Snapshot einer Depotposition), `ING:Jahresdepotauszug` (Snapshot des ganzen Depots, mehrseitig), `ING:Umsatzanzeige` (Giro-CSV, einseitige Buchungen mit Zeilenschlüssel), `PayPal:Aktivitaeten` (Export der PayPal-Aktivitäten als CSV: Konto des Dokuments, Transaktionscode als Zeilenschlüssel, Entgelt als eigenes Posting, Saldo je Zeile, Fremdwährung über die Umrechnungszeilen); Vertrag in `WEB-INF/parsers/README.md` |
| Plausibilitätsprüfung Parser | Basis-Checks in beiden Parsern |
| Bilanz-Plausibilität / Snapshot-Abgleich | im Buchungsschritt: Σ `value` = 0 je vorgeschlagener Buchung, Abgleich von Depot-, Positions- und Kontosaldo-Snapshots gegen die Postings bis zum Stichtag; `balanceStatus` berechnet das Modell |
| Parser als TL-Script über Baustein-Funktionen | ING-Wertpapierabrechnung (Kauf) als Skript `WEB-INF/parsers/ING/Wertpapierabrechnung.tlscript`, beide Layout-Varianten; Ergebnisstruktur und Parse-API vorhanden |
| Import-Pipeline (#4) | Upload mit Inhalts-Hash und Duplikat-Schutz, Erkennung des Dokumenttyps, generischer Buchungsschritt (`haumacher.de.finanzen.importer`), Gründe im Eingang, erneuter Import; eine Buchung aus mehreren Quellen wird einmal gebucht (#18); Konto des Dokuments, Upload in der Kontosicht, Konto aus Dokument anlegen (#16, #13); siehe „Import-Pipeline“ |
| Zuordnen (#21) | Gegenkonto für viele Zeilen in einem Befehl oder direkt in der Zeile, Vorschläge aus Regeln und aus früheren Buchungen, Regeln-Seite, automatische Regeln beim Import mit Markierung, Filter und Zurücknehmen, Umbuchungen zwischen eigenen Konten in beiden Reihenfolgen; siehe „Zuordnen“ |
| Inhaber (#22, erster Schritt) | Konten gehören einem oder mehreren Benutzern, Unterkonten erben; Spalte und Filter „Meine Konten“ auf Konten und Depots; Vorschlag der Inhaber beim Anlegen eines Kontos aus einem Dokument. Keine Anteile, keine Sichtbarkeit je Inhaber |
| Gewinne der Depotpositionen (#23) | FIFO-Lose, Einstand, realisierter und unrealisierter Gewinn, Erträge, Kosten, Steuern und Ergebnis je Position, Depot und Wertpapier, für ein Jahr oder insgesamt – berechnet, nie gebucht (`finGain…`); Gewinn laut Bank als Referenzwert; `ING:Ertragsabrechnung` und das Lesen des Gewinns laut Bank ohne echtes Muster; siehe „Gewinne der Depotpositionen“ |
| Buchungs-Store + Aggregation | Parser-Ergebnis → Buchungen/Snapshots steht; Bestand und Buchwert je Depotposition berechnet die Depots-Seite (`finLedger…`); Salden als Modell-Attribut und Summen übergeordneter Konten offen (#8) |
| UI (React-Views) | Eingang, Konten (Baum mit Institut und Kennung + Kontoblatt), Depots (Positionen je Depot mit Stückzahl, Buchwert und Abgleich gegen den neuesten Snapshot), Buchungen (mit Postings und Summe), Dokumente, Wertpapiere, Institute, Bestandsabgleich; mobil nutzbar (`adaptive-detail`). Upload in der Kontosicht (Reiter „Dokumente“ auf Konten und Depots) und auf der Dokumente-Seite, dort auch „Importieren / neu parsen“, Mehrfachauswahl mit „Ausgewählte importieren“ (ältester Stand zuerst, ohne Belege), „Konto zuweisen“, „Konto aus Dokument anlegen“ und die Reiter „Vorschau“ (Originaldatei: PDF und Bilder) und „Mögliche Dubletten“; Eingang und Journal zeigen Konto, Auftraggeber/Empfänger und Betrag je Buchung; Snapshots entstehen nur aus Dokumenten (kein Anlegen von Hand) |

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
- [x] Kategorisierungs-Workflow für Auszugszeilen (Unbalanced → Balanced): Gegenkonto in Menge zuweisen, Vorschläge, Regeln (#21)

### Phase 4 — UI + Tooling
- [x] Document-Upload + Erkennungs-Pipeline
- [ ] Depot- und Konto-Ansichten
- [ ] Parser-Editor (Skript in der App bearbeiten und gegen ein Dokument ausprobieren) — bewusst später; bis dahin Skript-Updates nur per Redeploy
- [x] LLM-Assist: aus unbekanntem Dokument einen Skript-Entwurf generieren,
      Nutzer reviewt (#26)
- [ ] Parser-Sharing / Marketplace (Parser-Katalog pro Institut)

## Designprinzipien

- **Quelle der Wahrheit ist das Dokument.** Aggregierte Zahlen werden
  jederzeit aus den Buchungen neu berechnet.
- **Doppelte Buchführung statt single-sided Events.** Jede Bewegung hat
  zwei Seiten — wo das Geld herkommt, wo es hingeht.
- **Bankdokumente deterministisch, Belege als Vorschlag.** Zwischen Upload
  und Buchungs-Store eines Bankdokuments steht kein LLM und kein
  Online-Service. Ein einmaliger Beleg, zu dem kein Skript passt, geht an den
  Assistenten in der Anwendung; dessen Ergebnis ist immer ein Vorschlag, den
  der Nutzer bestätigt.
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
