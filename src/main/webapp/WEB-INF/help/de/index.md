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

   Über die Kennungen findet ein importiertes Dokument sein Konto. Fehlt eine, hält der Import an
   und nennt die Kennung, die einzutragen ist.
3. **Ein Konto für Anfangsbestände anlegen**, Art *Eigenkapital*, zum Beispiel "Anfangsbestände".
4. **Anfangsbestände buchen**, als Buchungen mit dem Datum des Starttags (Art *Eröffnung*):
   - Bankkonto: ein Posting auf dem Konto mit seinem Stand an diesem Tag (Betrag und Wert in EUR)
     und eines auf "Anfangsbestände" mit dem entgegengesetzten Wert.
   - Jede Wertpapierposition: ein Posting auf dem Positionskonto mit der Stückzahl als Betrag und
     ihrem Wert in EUR an diesem Tag als Wert, und eines auf "Anfangsbestände" mit dem
     entgegengesetzten Wert. Laden Sie zuerst den Depotauszug zum Starttag hoch: Er legt die
     Wertpapiere an, und sein Grund nennt die Stückzahl jeder Position. Legen Sie für jede ein
     Unterkonto des Depots an (*Neues Unterkonto*) und wählen Sie darin das Wertpapier; das ist das
     Positionskonto. Ein später importierter Kauf legt sein Positionskonto selbst an.
5. **Prüfen.** Wählen Sie am Auszug zum Starttag *Importieren / neu parsen*. Stimmen die
   Anfangsbestände, ist er nicht mehr *Inkonsistent*: Die Bücher passen zu dem, was die Bank nennt.
6. **Ab dann** jedes Dokument hochladen, das nach dem Starttag datiert ist. Ein später
   hochgeladener Auszug prüft die Bücher erneut.

Worauf zu achten ist:

- Wer ohne Anfangsbestände beginnt, kann buchen, aber jeder Auszug der Bank weicht dann von den
  Büchern ab und bleibt im Eingang.
- Nehmen Sie für Wertpapiere den Wert am Starttag, nicht den einstigen Kaufpreis, es sei denn, Sie
  kennen Ihre Anschaffungskosten: Mit dem Wert einer Position werden spätere Verkäufe verglichen.
- Eine Umsatzanzeige darf sich mit einer schon importierten überschneiden; jede Zeile wird einmal
  gebucht. Kommt eine Zeile erneut, werden nur die Angaben der Bank dazu aktualisiert; Ihre
  Beschreibung, die Art und die von Ihnen ergänzten Postings bleiben.
- Mehrere Depots oder Bankkonten sind einfach mehrere Konten. Dasselbe Wertpapier in zwei Depots
  hat in jedem ein Positionskonto.

## Der übliche Ablauf

1. **Dokumente hochladen.** Öffnen Sie *Dokumente* und laden Sie die Dateien Ihrer Bank hoch
   (Wertpapierabrechnungen, Depotauszüge, Umsatzanzeigen als CSV). Jede Datei wird sofort gelesen
   und gebucht. Dieselbe Datei wird nie zweimal importiert.
2. **Eingang abarbeiten.** Der *Eingang* zeigt, was Ihre Aufmerksamkeit braucht:
   - *Dokumente*, die nicht gebucht werden konnten oder nicht zu den Büchern passen, mit dem Grund.
   - *Buchungen*, die nicht ausgeglichen sind, zum Beispiel die Zeilen einer Umsatzanzeige, die nur
     die Seite Ihres Kontos kennen.
3. **Ergebnis ansehen.** *Konten* zeigt den Kontenbaum mit Kontoblatt und Saldo je Konto,
   *Buchungen* das Journal, *Bestandsabgleich* die Bestände, die Ihre Bank genannt hat.

   Das Kontoblatt zeigt jede Zeile Ihrer Auszüge mit Buchungstag, Auftraggeber/Empfänger,
   Verwendungszweck und Betrag. Alles Weitere, was die Bank zu einer Zeile angibt - Valuta,
   Buchungstext, Referenz, der Saldo nach der Zeile, das Dokument, aus dem sie stammt - ist
   ebenfalls gespeichert: Blenden Sie diese Spalten über die Spaltenauswahl im Tabellenkopf ein.

   *Depots* listet die Wertpapiere je Depot: die Stückzahl und den Wert, die auf jeder Position
   gebucht sind, und daneben, was der letzte Auszug Ihrer Bank nennt. Die Differenz ist 0, wenn die
   Buchungen den Auszug erklären. Das Öffnen einer Position führt zu ihrem Kontoblatt.

## Wenn ein Dokument nicht gebucht wird

Der Grund steht im Eingang und am Dokument.

| Status | Bedeutung | Was zu tun ist |
|--------|-----------|----------------|
| Fehlgeschlagen, unbekanntes Bankkonto oder Depot | Das Dokument nennt ein Konto, das die Anwendung nicht kennt. | Unter *Konten* das Konto anlegen (Art Vermögen) oder ein vorhandenes öffnen, die im Grund genannte Kennung (IBAN oder Depot-Nr.) eintragen und am Dokument *Importieren / neu parsen* wählen. |
| Fehlgeschlagen, kein Parser passt | Diese Art von Dokument wird noch nicht unterstützt. | Es wird nichts gebucht; das Dokument bleibt im Eingang. |
| Inkonsistent | Die Zahlen des Dokuments gehen nicht auf, oder eine Angabe Ihrer Bank weicht vom Gebuchten ab. | Den Grund lesen: Er nennt die Prüfung und beide Werte. Ein Depotauszug weicht ab, solange die Anfangsbestände nicht gebucht sind. Bei einem Bankkonto vergleicht „Balance of ...“ die Summe Ihrer Postings mit dem Saldo, den die Bank nennt; „opening difference ... before ...“ heißt, dass dem Konto die Buchungen (oder der Anfangsbestand) für die Zeit vor dem Auszug fehlen; „Stated balance ... on ...“ nennt den Tag, ab dem Bücher und Bank voneinander abweichen. |

Wertpapiere und ihre Positionskonten unter einem Depot sowie Konten für Gebühren werden
automatisch angelegt.

## Eine Buchung vervollständigen

Eine Zeile einer Umsatzanzeige wird nur auf Ihrem Konto gebucht und ist *Unausgeglichen*. Öffnen
Sie sie unter *Buchungen*, ergänzen Sie ein Posting auf der Gegenseite (ein Aufwands- oder
Einkommenskonto, bei einem Übertrag ein anderes eigenes Konto) mit dem entgegengesetzten Wert und
speichern Sie. Sobald die Werte sich zu null summieren, ist die Buchung *Ausgeglichen* und
verschwindet aus dem Eingang.

Die Beschreibung ist ein Titel, den Sie frei ändern können: Der Import belegt sie einmal aus
Auftraggeber/Empfänger und Verwendungszweck vor und überschreibt sie nie. Die Angaben der Bank
stehen am Posting Ihres Kontos und lassen sich nicht bearbeiten.

## Konten

Jedes Konto hat eine Art: *Vermögen* (Bankkonto, Depot, einzelne Wertpapierposition),
*Verbindlichkeit* (Kredit, Kreditkarte), *Einkommen*, *Aufwand* (Kategorien wie Gebühren oder Miete)
und *Eigenkapital* (Anfangsbestände). Ein Saldo wird nie gespeichert: Er ist die Summe der Postings
auf dem Konto. Bei einer Wertpapierposition zählt der Betrag die Stücke, der Wert ist in EUR.

Ein Konto kann sein **Institut** nennen (die Bank oder den Broker, gepflegt unter *Institute*). Der
Kontenbaum und jede Liste von Konten zeigen es dann zusammen mit dem Ende der IBAN oder Nummer, so
dass sich Konten mit ähnlichen Namen unterscheiden lassen. Die Positionen eines Depots zeigen das
Institut ihres Depots ohne eigenen Eintrag.

## Albert oder einen externen Agenten fragen

*Albert* beantwortet Fragen zu Ihren Daten und ändert sie nur nach Ihrer Zustimmung. Ein externer
Agent verbindet sich über *Einstellungen > Verbundene Anwendungen*.
