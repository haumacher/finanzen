---
description: Wie man in wenigen Schritten mit Finanzen arbeitet - Bankdokumente hochladen, den Eingang abarbeiten, Konten und Depots ansehen.
order: 10
---

# Mit Finanzen arbeiten

Finanzen ist eine doppelte Buchführung für die privaten Finanzen. Sie wird aus den Dokumenten der
Bank gespeist: Sie laden sie hoch, die Anwendung liest sie und bucht, was darin steht. Jede Buchung
hat zwei Seiten (woher das Geld kommt, wohin es geht), und die Werte einer Buchung summieren sich
zu null.

## Einstieg

Sie brauchen nicht die Buchungen seit Anbeginn der Welt. Wählen Sie einen **Starttag** und sagen
Sie der Anwendung, was Sie an diesem Tag besaßen; alles danach kommt aus Dokumenten.

1. **Starttag wählen.** Am besten ein Tag, zu dem Ihre Bank die Bestände nennt: der Stichtag eines
   Jahresdepotauszugs (31. Dezember) oder einer Umsatzanzeige. Dokumente von vor diesem Tag werden
   nicht importiert.
2. **Konten anlegen** unter *Konten*, alle mit der Art *Vermögen*:
   - jedes Bankkonto, mit einer Kennung der Art *IBAN*;
   - jedes Depot, mit einer Kennung der Art *Depot-Nr.*

   Über die Kennungen findet ein importiertes Dokument sein Konto. Sie müssen sie nicht tippen:
   Laden Sie das erste Dokument eines Kontos in dessen Sicht hoch (*Konten*, Reiter *Dokumente*),
   dann trägt der Import die Kennung ein, die das Dokument nennt. Siehe
   [Dokumente in der Sicht des Kontos hochladen](#dokumente-in-der-sicht-des-kontos-hochladen).
3. **Den Auszug zum Starttag hochladen**, in der Sicht seines Kontos oder Depots: den
   Depotauszug, und für ein Bankkonto einen Auszug, der dessen Stand nennt. Er ist zunächst
   *Inkonsistent*, weil die Bücher noch leer sind.
4. **Als Anfangsbestand übernehmen.** Wählen Sie am Dokument (*Dokumente*) *Als Anfangsbestand
   übernehmen*. Die Anwendung bucht mit dem Datum des Stichtags und der Art *Eröffnung*, was den
   Büchern zu dem Auszug fehlt:
   - für jede Position eines Depots eine Buchung mit der Stückzahl und ihrem Wert an diesem Tag;
     die Positionskonten (Unterkonten des Depots) legt sie dabei an;
   - für ein Bankkonto eine Buchung mit dem Unterschied zwischen dem genannten Stand und dem, was
     bis zu diesem Tag gebucht ist. Nennt der Auszug nach jeder Zeile den Saldo (Umsatzanzeige),
     ist es der Stand vor seiner ersten Zeile, datiert auf den Tag davor.

   Die Gegenseite ist das Konto "Anfangsbestände" (Art *Eigenkapital*), das beim ersten Mal
   angelegt wird; Sie dürfen es umbenennen. Die Notiz am Dokument sagt, was gebucht wurde.
5. **Prüfen.** Der Auszug ist danach nicht mehr *Inkonsistent*: Die Bücher passen zu dem, was die
   Bank nennt. Den Befehl dürfen Sie wiederholen; er bucht nur, was noch fehlt, beim zweiten Mal
   also nichts. Die Anfangsbestände bleiben auch, wenn Sie den Auszug neu importieren.
6. **Ab dann** jedes Dokument hochladen, das nach dem Starttag datiert ist. Ein später
   hochgeladener Auszug prüft die Bücher erneut.

Worauf zu achten ist:

- Wer ohne Anfangsbestände beginnt, kann buchen, aber jeder Auszug der Bank weicht dann von den
  Büchern ab und bleibt im Eingang.
- Der **Einstand** eines übernommenen Wertpapiers ist sein Wert am Stichtag, denn mehr nennt der
  Auszug nicht: Gewinne zählen ab diesem Tag. Kennen Sie Ihre Anschaffungskosten, tragen Sie sie in
  der Eröffnungsbuchung ein (*Buchungen*): den Wert beider Postings, auf der Position und mit
  umgekehrtem Vorzeichen auf "Anfangsbestände". Wer nur eines ändert, sieht die Buchung als nicht
  ausgeglichen im Eingang.
- Übernehmen Sie einen **späteren** Auszug, wird der Unterschied zu den Büchern gebucht. Das
  gleicht den Auszug aus, verdeckt aber, was dazwischen fehlt: ein nicht importierter Kauf wird zu
  einem Anfangsbestand. Nutzen Sie den Befehl für den Starttag und laden Sie für die Zeit danach
  die Dokumente hoch.
- Steht in den Büchern **mehr**, als der Auszug nennt, wird für diese Position nichts gebucht: Es
  fehlt ein Verkauf oder ein Depotübertrag. Die Notiz am Dokument nennt die Position, und der
  Auszug bleibt *Inkonsistent*.
- Anfangsbestände lassen sich weiterhin von Hand buchen: eine Buchung der Art *Eröffnung* mit einem
  Posting auf dem Konto oder Positionskonto und einem auf einem Konto der Art *Eigenkapital*.
- Eine Umsatzanzeige darf sich mit einer schon importierten überschneiden; jede Zeile wird einmal
  gebucht. Das gilt auch, wenn dieselbe Buchung aus verschiedenen Formaten kommt, etwa als
  CSV-Export und als PDF-Kontoauszug: Sie wird einmal gebucht, und das Posting merkt sich alle
  Dokumente, die sie nennen. Kommt eine Zeile erneut, werden nur die Angaben der Bank dazu ergänzt;
  Ihre Beschreibung, die Art und die von Ihnen ergänzten Postings bleiben.
- Mehrere Depots oder Bankkonten sind einfach mehrere Konten. Dasselbe Wertpapier in zwei Depots
  hat in jedem ein Positionskonto.

## Der übliche Ablauf

1. **Dokumente hochladen.** Am einfachsten dort, wo sie hingehören: Wählen Sie unter *Konten* (oder
   *Depots*) das Konto, öffnen Sie den Reiter *Dokumente* und wählen Sie *In dieses Konto
   hochladen* (Wertpapierabrechnungen, Depotauszüge, Umsatzanzeigen als CSV, PayPal-Aktivitäten als
   CSV). Unter *Dokumente* lassen sich Dateien hochladen, die ihr Konto selbst nennen. Jede Datei
   wird sofort gelesen und gebucht. Dieselbe Datei wird nie zweimal importiert.
2. **Eingang abarbeiten.** Der *Eingang* zeigt, was Ihre Aufmerksamkeit braucht:
   - *Dokumente*, die nicht gebucht werden konnten oder nicht zu den Büchern passen, mit dem Grund.
   - *Buchungen*, die nicht ausgeglichen sind, zum Beispiel die Zeilen einer Umsatzanzeige, die nur
     die Seite Ihres Kontos kennen.
3. **Ergebnis ansehen.** *Konten* zeigt den Kontenbaum mit Kontoblatt und Saldo je Konto,
   *Buchungen* das Journal, *Bestandsabgleich* die Bestände, die Ihre Bank genannt hat.

   Das Kontoblatt zeigt jede Zeile Ihrer Auszüge mit der Beschreibung der Buchung, Buchungstag,
   Auftraggeber/Empfänger, Verwendungszweck und Betrag. Alles Weitere, was die Bank zu einer Zeile
   angibt - Valuta, Buchungstext, Referenz, der Saldo nach der Zeile, die Dokumente, aus denen sie
   stammt - ist ebenfalls gespeichert: Blenden Sie diese Spalten über die Spaltenauswahl im
   Tabellenkopf ein.

   Das Kontoblatt zeigt einen *Zeitraum*: zunächst die letzten 12 Monate (bei einem Konto ohne
   Bewegung in dieser Zeit sein letztes Jahr mit Buchungen), wählbar sind jedes Jahr mit Buchungen
   und *Alle*. Die erste Zeile ist der *Übertrag*, der Saldo aller Buchungen vor dem Zeitraum; die
   Spalte *Saldo* nennt den Stand nach jeder Zeile, und der *Endsaldo des Zeitraums* ist der
   Übertrag plus die Zeilen. Der Saldo des Kontos darüber ist immer die Summe aller Buchungen,
   welcher Zeitraum auch gewählt ist.

   Eingang und Journal zeigen je Buchung das Konto, Auftraggeber/Empfänger und den Betrag: im
   Eingang den offenen Betrag (bei einer Auszugszeile ihr Betrag mit Vorzeichen), im Journal den
   *Umsatz* (wie viel die Buchung bewegt) und unter *Offen*, was noch nicht ausgeglichen ist.

   *Depots* listet die Wertpapiere je Depot: die Stückzahl und den Wert, die auf jeder Position
   gebucht sind, und daneben, was der letzte Auszug Ihrer Bank nennt. Die Differenz ist 0, wenn die
   Buchungen den Auszug erklären. Das Öffnen einer Position führt zu ihrem Kontoblatt.

## Dokumente in der Sicht des Kontos hochladen

Der Reiter *Dokumente* eines Kontos (unter *Konten*, für ein Depot auch unter *Depots*) listet die
Dokumente, die zu diesem Konto gehören, mit Status und Grund. *In dieses Konto hochladen* sagt dem
Import, wohin die Datei gehört, bevor er sie liest:

- **Ein Dokument, das sein Konto nicht nennt** - der Export der PayPal-Aktivitäten enthält keine
  Kontonummer - wird auf dieses Konto gebucht.
- **Ein Dokument, das sein Konto nennt**, und ein Konto, das noch keine Kennung dieser Art hat: Der
  Import trägt die IBAN oder Depot-Nr. aus dem Dokument am Konto ein und vermerkt das am Dokument
  (*Hinweis des Imports*). So entsteht ein neues Konto mit zwei Handgriffen: anlegen, erstes
  Dokument hochladen. Bei einer Wertpapierabrechnung, hochgeladen in ein Depot, ist das die
  Depot-Nr.; das Verrechnungskonto muss es schon geben oder wird über *Konto aus Dokument anlegen*
  angelegt.
- **Passt das Dokument nicht zum Konto** - es nennt die Kennung eines anderen Kontos, oder das Konto
  hat schon eine andere IBAN oder Depot-Nr. -, wird nichts gebucht, und der Grund nennt beide.

Am Dokument selbst (*Dokumente*) steht sein *Konto*; *Konto zuweisen* ändert es und importiert
erneut.

## Wenn ein Dokument nicht gebucht wird

Der Grund steht im Eingang und am Dokument.

| Status | Bedeutung | Was zu tun ist |
|--------|-----------|----------------|
| Fehlgeschlagen, unbekanntes Bankkonto oder Depot | Das Dokument nennt ein Konto, das die Anwendung nicht kennt. | Am Dokument *Konto aus Dokument anlegen* wählen: Der Dialog listet die fehlenden Kennungen mit einem Vorschlag für Name, Art und Institut des Kontos (aus dem Dokument, soweit es sie nennt). Korrigieren Sie den Vorschlag, oder wählen Sie unter *Stattdessen bestehendes Konto* ein vorhandenes Konto, das die Kennung erhält. *Anlegen und importieren* legt die Konten an und importiert das Dokument erneut; *Abbrechen* legt nichts an. |
| Fehlgeschlagen, das Dokument nennt sein Konto nicht | Die Datei enthält keine Kennung ihres Kontos (PayPal-Export) und wurde unter *Dokumente* hochgeladen. | Am Dokument *Konto zuweisen* wählen, oder die Datei in der Sicht ihres Kontos noch einmal hochladen. |
| Fehlgeschlagen, das Dokument gehört zu einem anderen Konto | Die Kennung im Dokument gehört einem anderen Konto als dem, in das es hochgeladen wurde, oder das Konto hat schon eine andere Kennung dieser Art. | Mit *Konto zuweisen* das richtige Konto wählen. Hat ein Konto wirklich zwei IBANs, die zweite unter *Konten* → *Stammdaten* eintragen. |
| Vorschlag | Zu dem Dokument passt kein Parser; der Assistent hat es als Beleg gelesen und schlägt eine Buchung vor. | Den Vorschlag am Dokument prüfen und annehmen oder ablehnen, siehe [Belege](#belege-rechnungen-und-quittungen). Bis dahin ist nichts gebucht. |
| Fehlgeschlagen, kein Parser passt | Diese Art von Dokument wird nicht unterstützt, und der Assistent hat es nicht gelesen: Es ist kein KI-Anbieter eingerichtet oder erreichbar, das Modell kann die Datei nicht lesen, oder die Datei ist kein Beleg. Der Grund des Assistenten steht in der letzten Zeile. | Es wird nichts gebucht; das Dokument bleibt im Eingang. Nach Behebung der Ursache *Importieren / neu parsen* wählen. |
| Inkonsistent | Die Zahlen des Dokuments gehen nicht auf, oder eine Angabe Ihrer Bank weicht vom Gebuchten ab. | Den Grund lesen: Er nennt die Prüfung und beide Werte. Ein Depotauszug weicht ab, solange die Anfangsbestände nicht gebucht sind; *Als Anfangsbestand übernehmen* am Dokument bucht sie (siehe [Einstieg](#einstieg)). Bei einem Bankkonto vergleicht „Balance of ...“ die Summe Ihrer Postings mit dem Saldo, den die Bank nennt; „opening difference ... before ...“ heißt, dass dem Konto die Buchungen (oder der Anfangsbestand) für die Zeit vor dem Auszug fehlen; „Stated balance ... on ...“ nennt den Tag, ab dem Bücher und Bank voneinander abweichen. |

Wertpapiere und ihre Positionskonten unter einem Depot sowie Konten für Gebühren werden
automatisch angelegt.

### Mögliche Dublette

Dieselbe Buchung kommt oft aus mehreren Quellen eines Kontos: aus zwei sich überschneidenden
Exporten, als CSV und als PDF-Auszug. Die Anwendung erkennt sie an Konto, Betrag und Tag und am
Text - auch wenn ein Format den Text kürzt, groß schreibt oder Umlaute umschreibt - und bucht sie
einmal. Das Posting trägt dann jedes der Dokumente als Quelle.

Selten bleibt eine Zeile unentscheidbar: Es gibt schon Postings mit demselben Betrag am selben Tag
aus einer anderen Quelle, keiner der Texte passt, und die Anzahl der Zeilen auf beiden Seiten ist
verschieden. Dann wird die Zeile **weder gebucht noch zusammengeführt**; das Dokument ist
*Inkonsistent* mit dem Grund „Possible duplicate ...“, der die Kandidaten nennt. Öffnen Sie am
Dokument den Reiter *Mögliche Dubletten*, wählen Sie die Zeile und entscheiden Sie:

- *Dieselbe Buchung wie der gewählte Kandidat*: Die Zeile wird nicht gebucht; der Kandidat erhält
  das Dokument als weitere Quelle und die Angaben, die ihm fehlten.
- *Als eigene Buchung buchen*: Die Zeile wird gebucht.

Der Import läuft danach sofort erneut. Der Saldo, den die Bank nennt, bleibt die Kontrolle: Eine
doppelt gebuchte oder verschluckte Zeile zeigt sich als Differenz.

## Eine Buchung vervollständigen

Eine Zeile einer Umsatzanzeige wird nur auf Ihrem Konto gebucht und ist *Unausgeglichen*; bei
einer PayPal-Zeile mit Entgelt steht das Entgelt schon als eigenes Posting dabei, offen ist der
Bruttobetrag. Die andere Seite ist das **Gegenkonto**: eine Aufwands- oder Einkommenskategorie,
Bargeld oder ein anderes eigenes Konto. Sie weisen es im *Eingang* zu, ohne jede Zeile zu öffnen:

- **Viele Zeilen auf einmal.** Haken Sie die Zeilen an, die auf dasselbe Konto gehören, und wählen
  Sie *Gegenkonto zuweisen…*. Jede Zeile erhält eine Gegenbuchung, die sie ausgleicht; entweder
  werden alle zugewiesen oder keine. Buchungsart und Memo können Sie mitgeben. *Neues Konto…* im
  Dialog legt ein fehlendes Konto an.
- **Eine Zeile.** Wählen Sie das Konto direkt in der Spalte *Gegenkonto* der Zeile. Sie ist sofort
  ausgeglichen.
- **Vorschläge.** Die Spalte *Vorschlag* nennt das Konto, das die Anwendung vorschlägt, und warum:
  eine Regel mit ihrem Namen, oder *wie bisher* - das Konto, das Sie für frühere Zeilen desselben
  Auftraggebers/Empfängers auf diesem Konto am häufigsten verwendet haben. *Vorschläge übernehmen*
  übernimmt sie für die angehakten Zeilen, oder für alle, wenn keine angehakt ist (mit Rückfrage,
  die die Anzahl nennt).

Eine ausgeglichene Zeile verschwindet aus dem Eingang. Eine Zeile, die auf mehrere Konten gehört,
teilen Sie unter *Buchungen* auf: Ergänzen Sie dort je Konto ein Posting. Bei einem Geldkonto
geben Sie nur den Betrag ein, der Wert folgt.

Die Beschreibung ist ein Titel, den Sie frei ändern können: Der Import belegt sie einmal aus
Auftraggeber/Empfänger und Verwendungszweck vor und überschreibt sie nie. Die Angaben der Bank
stehen am Posting Ihres Kontos und lassen sich nicht bearbeiten.

### Regeln für wiederkehrende Zeilen

Geld vom Automaten, die Miete, ein Geschenk von derselben Person: Setzen Sie beim Zuweisen den
Haken *Als Regel merken*, und die Anwendung legt aus der Zeile eine Regel an - ihr
Auftraggeber/Empfänger als Bedingung, das Konto als Gegenkonto. Die Seite *Regeln* listet die
Regeln. Eine Regel kann einen Text im Auftraggeber/Empfänger, im Verwendungszweck oder im
Buchungstext verlangen (Groß-/Kleinschreibung, Umlaute und Satzzeichen zählen nicht), Eingänge
oder Ausgänge, einen Betragsbereich und das Konto der Zeile; alle genannten Bedingungen müssen
gelten. Passen mehrere Regeln, entscheidet die mit der kleinsten Prioritätszahl. Der Reiter
*Passende offene Zeilen* zeigt, auf welche offenen Zeilen eine Regel passt.

Eine Regel schlägt nur vor. Mit *Automatisch beim Import* gleicht sie passende Zeilen aus, sobald
sie importiert werden. Nichts wird unsichtbar zugeordnet: Die Buchung nennt die Regel, die Filter
*Automatisch zugeordnet* und *Zugeordnet* unter *Buchungen* listen solche Buchungen, und
*Zuordnung zurücknehmen* entfernt dort die Gegenbuchung wieder - die Zeile steht dann wieder im
Eingang. Eine Regel greift nur, wenn eine Zeile zum ersten Mal gebucht wird; eine Zeile, deren
Zuordnung Sie zurückgenommen haben, bleibt also offen.

### Umbuchungen zwischen eigenen Konten

Eine Umbuchung steht in den Auszügen beider Konten. Weisen Sie der Zeile das andere Konto als
Gegenkonto zu: Ist dessen Auszug schon importiert, findet die Anwendung die andere Hälfte (den
Gegenbetrag innerhalb von drei Tagen), nennt sie im Dialog und macht aus beiden eine Buchung.
Kommt der Auszug des anderen Kontos später, erkennt der Import die Zeile wieder und bucht nichts
hinzu. In beiden Fällen ist die Umbuchung eine Buchung, und beide Salden stimmen.

## Gewinne im Depot

Die Seite *Depots* rechnet für jede Position aus, was sie gebracht hat. Nichts davon wird gebucht
oder gespeichert: Die Zahlen entstehen bei jedem Anzeigen aus den Buchungen, und ein später
nachgetragener Kauf ändert sie alle passend mit.

- **Einstand**: Jeder Kauf ist ein *Los* mit seiner Stückzahl und seinem Preis einschließlich der
  Kaufkosten. Ein Verkauf nimmt die ältesten Lose zuerst (FIFO, wie Ihre Bank für die Steuer
  rechnet). Der Einstand ist, was die noch nicht verkauften Lose gekostet haben.
- **Realisiert**: Erlös der Verkäufe nach Verkaufskosten minus dem Einstand der verkauften Lose.
- **Unrealisiert**: Kurswert des Bestands minus Einstand. Der Kurs stammt aus dem letzten
  Depotauszug oder der letzten Bestandsübersicht, die Sie hochgeladen haben; die Spalte *Kursdatum*
  nennt den Stichtag. Ohne solchen Auszug bleibt das Feld leer.
- **Erträge**: Dividenden, Ausschüttungen und Zinsen des Wertpapiers (Stückzinsen einer Anleihe
  zählen hier). **Steuern** stehen in einer eigenen Spalte und sind nie im Einstand oder Erlös.
  **Kosten** nennt alle Gebühren; die von Käufen und Verkäufen stecken schon in Einstand und
  realisiertem Gewinn.
- **Ergebnis** (vor Steuern): realisiert + Erträge − sonstige Kosten, über die ganze Zeit
  zuzüglich des unrealisierten Gewinns.

Über der Tabelle stehen die Summen des Depots; sie enthalten auch die aufgelösten Positionen (der
Schalter *Auch aufgelöste Positionen* zeigt sie in der Tabelle). Mit *Jahr* beschränken Sie
realisierten Gewinn, Erträge, Kosten und Steuern auf ein Jahr; Einstand und unrealisierter Gewinn
bleiben der Stand von heute. Weitere Spalten (Realisiert, Erträge, Kosten, Steuern, Ergebnis nach
Steuern, Kursdatum) blenden Sie über *Spalten* ein. Die Reiter *Lose* und *Verkäufe* erklären die
Zahlen der gewählten Position Los für Los.

Zwei Spalten weisen auf Lücken in den Büchern hin:

- *Abweichung zum Gewinn laut Bank*: Nennt eine Verkaufsabrechnung ihren Veräußerungsgewinn, wird
  der berechnete damit verglichen. Eine Abweichung heißt meist, dass ein früherer Kauf fehlt oder
  der Einstand eines Anfangsbestands nicht stimmt.
- *Verkauft ohne Bestand* erscheint, wenn mehr verkauft wurde, als die Bücher im Bestand hatten:
  Es fehlt ein Kauf, ein Anfangsbestand oder ein Depotübertrag.

Besondere Buchungen tragen Sie von Hand ein (*Buchungen*, *Neue Buchung*) und wählen die Art:
*Eröffnung* für einen Anfangsbestand (Stück und, als Wert, was er gekostet hat; aus einem Auszug
bucht ihn *Als Anfangsbestand übernehmen*, siehe [Einstieg](#einstieg)), *Überweisung* für
einen Depotübertrag (die Stücke gehen zum Einstand ab oder zu, ohne Gewinn), *Split* für eine
geänderte Stückzahl ohne Wert. Dividendengutschriften und Ertragsabrechnungen laden Sie wie andere
Dokumente in das Depot hoch; dieser Dokumenttyp wurde ohne echtes Muster gebaut - passt Ihr
Dokument nicht, steht der Grund im Eingang.

## Belege: Rechnungen und Quittungen

Kontoauszüge, Abrechnungen und Exporte Ihrer Bank liest die Anwendung mit festen Regeln, ohne KI
und ohne dass sie Ihren Rechner verlassen. Für eine einzelne Rechnung - der Werkstatt, des
Handwerkers, des Online-Händlers - gibt es kein festes Format. Ein solches Dokument liest der
**Assistent**: ein Sprachmodell, das aus dem Beleg Datum, Betrag, Aussteller, Belegnummer und die
Kennungen Ihrer Konten herausliest. Der Assistent bucht nichts. Was er gelesen hat, wird zu einem
**Vorschlag**, den Sie annehmen oder ablehnen.

> **Der Inhalt des Belegs wird an den eingerichteten KI-Anbieter gesendet**, zusammen mit den Namen
> Ihrer Einkommens- und Aufwandskonten und Ihren eigenen Kennungen (z. B. Kennzeichen). IBANs,
> Konto- und Depotnummern und Ihre Buchungen werden nicht gesendet. Ein Dokument, zu dem ein Parser
> passt, wird nie gesendet. Ist kein Anbieter eingerichtet, wird nichts gesendet: Das Dokument
> bleibt mit diesem Hinweis im Eingang.

So kommt ein Beleg in die Bücher:

1. **Hochladen.** *Beleg hochladen* (unter *Dokumente*, oder in der Sicht eines Kontos im Reiter
   *Dokumente*) übergibt die Datei direkt dem Assistenten. Auch eine Datei, die Sie mit dem normalen
   *Hochladen* bringen und zu der kein Parser passt, liest der Assistent; ein schon vorhandenes
   Dokument übergeben Sie ihm mit *Als Beleg lesen*.
2. **Vorschlag prüfen.** Das Dokument hat den Status *Vorschlag* und steht im Eingang. Die Gruppe
   *Belegvorschlag* zeigt Belegdatum, Belegbetrag, Aussteller, Gegenstand und Belegnummer, das Feld
   *Konto* das Konto, auf das gebucht wird, *Vorgeschlagene Zahlung* die Zahlung, die vervollständigt
   wird. Der *Import-Hinweis* sagt, wie Konto und Zahlung gefunden wurden. Alles lässt sich vor dem
   Annehmen korrigieren.
3. **Annehmen oder ablehnen.** *Vorschlag annehmen* bucht; *Vorschlag ablehnen* bucht nichts, das
   Dokument erhält den Status *Vorschlag abgelehnt*. *Importieren / neu parsen* lässt den Assistenten
   erneut lesen, solange der Vorschlag nicht angenommen ist.

**Die Zahlung wird vervollständigt, nicht neu gebucht.** Meist ist ein Beleg schon bezahlt: Die
Abbuchung steht als offene Zeile aus dem Kontoauszug im Eingang. Die Anwendung sucht sie unter den
offenen Buchungen - derselbe Betrag, höchstens 7 Tage vor und 60 Tage nach dem Belegdatum; nennt
der Text der Zahlung den Aussteller oder die Belegnummer, zählt das zuerst, sonst der kleinste
Abstand zum Belegdatum. Beim Annehmen erhält diese Buchung die Gegenbuchung auf dem Konto des
Belegs und den Beleg als Anhang; sie ist dann ausgeglichen und verlässt den Eingang. *Zuordnung
zurücknehmen* im Journal trennt beide wieder.

- **Mehrere Zahlungen passen gleich gut:** Es wird keine vorgeschlagen. Der Reiter *Belegvorschlag*
  listet sie; wählen Sie eine und *Annehmen: die gewählte Zahlung vervollständigen*.
- **Keine Zahlung passt** (noch nicht bezahlt, oder der Auszug fehlt noch): Annehmen bucht eine neue,
  einseitige Buchung auf dem Konto des Belegs, mit dem Beleg als Anhang. Sie bleibt als offener Fall
  im Eingang. Kommt die Zahlung später mit dem Auszug, weisen Sie ihr dieses Konto als Gegenkonto zu:
  Die Zahlung und die Buchung des Belegs werden zusammengeführt (derselbe Betrag, die Zahlung
  höchstens 7 Tage vor und 60 Tage nach dem Belegdatum).
- *Vorschlag als neue Buchung annehmen* bucht in jedem Fall eine neue Buchung.

**Das Konto findet der Beleg über eine eigene Kennung.** Tragen Sie am Konto (*Konten* →
*Stammdaten*, Tabelle *Kennungen*) eine Kennung der Art *Eigene Kennung* ein, mit ihrem Namen in
*Name der Art* - zum Beispiel am Konto „Auto“ das Kennzeichen, am Konto „Strom“ die Zähler- oder
Vertragsnummer. Nennt ein Beleg den Wert (Leerzeichen, Bindestriche und Groß-/Kleinschreibung
zählen nicht), wird dieses Konto vorgeschlagen. Nennt er keine Kennung, bleibt das Konto, in das Sie
den Beleg hochgeladen haben; sonst schlägt der Assistent ein Konto dem Namen nach vor, und der
Hinweis sagt das. Führt nichts zu einem Konto, hat der Vorschlag keines: Wählen Sie es im Feld
*Konto* oder mit *Konto zuweisen*, vorher lässt sich der Vorschlag nicht annehmen.

Ein Beleg in fremder Währung erhält keinen Belegbetrag: Tragen Sie den gezahlten Betrag in EUR ein.

## Konten

Jedes Konto hat eine Art: *Vermögen* (Bankkonto, Depot, einzelne Wertpapierposition),
*Verbindlichkeit* (Kredit, Kreditkarte), *Einkommen*, *Aufwand* (Kategorien wie Gebühren oder Miete)
und *Eigenkapital* (Anfangsbestände). Ein Saldo wird nie gespeichert: Er ist die Summe der Postings
auf dem Konto. Bei einer Wertpapierposition zählt der Betrag die Stücke, der Wert ist in EUR.

Ein Konto kann sein **Institut** nennen (die Bank oder den Broker, gepflegt unter *Institute*). Der
Kontenbaum und jede Liste von Konten zeigen es dann zusammen mit dem Ende der IBAN oder Nummer, so
dass sich Konten mit ähnlichen Namen unterscheiden lassen. Die Positionen eines Depots zeigen das
Institut ihres Depots ohne eigenen Eintrag.

Ein Konto hat **Inhaber**: die Benutzer, denen es gehört, bei einem Gemeinschaftskonto mehrere
(*Stammdaten*). Unterkonten brauchen keinen eigenen Eintrag, sie zeigen die Inhaber des Kontos
darüber. Kontenbaum und Depotliste zeigen die Inhaber; der Filter *Meine Konten* (*Meine Depots*)
behält Ihre eigenen, der Filter der Spalte *Inhaber* die einer anderen Person. Wird ein Konto aus
einem Dokument angelegt, das seine Inhaber nennt, werden die Benutzer dieser Namen vorgeschlagen.
Alle sehen weiterhin alle Konten.

## Albert oder einen externen Agenten fragen

*Albert* beantwortet Fragen zu Ihren Daten und ändert sie nur nach Ihrer Zustimmung. Ein externer
Agent verbindet sich über *Einstellungen > Verbundene Anwendungen*.
