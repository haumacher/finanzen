---
description: Wie man in wenigen Schritten mit Finanzen arbeitet - Bankdokumente hochladen, den Eingang abarbeiten, Konten und Depots ansehen.
order: 10
---

# Mit Finanzen arbeiten

Finanzen ist eine doppelte Buchführung für die privaten Finanzen. Sie wird aus den Dokumenten der
Bank gespeist: Sie laden sie hoch, die Anwendung liest sie und bucht, was darin steht. Jede Buchung
hat zwei Seiten (woher das Geld kommt, wohin es geht), und die Werte einer Buchung summieren sich
zu null.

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

## Wenn ein Dokument nicht gebucht wird

Der Grund steht im Eingang und am Dokument.

| Status | Bedeutung | Was zu tun ist |
|--------|-----------|----------------|
| Fehlgeschlagen, unbekanntes Bankkonto oder Depot | Das Dokument nennt ein Konto, das die Anwendung nicht kennt. | Unter *Konten* das Konto anlegen (Art Vermögen) oder ein vorhandenes öffnen, die im Grund genannte Kennung (IBAN oder Depot-Nr.) eintragen und am Dokument *Importieren / neu parsen* wählen. |
| Fehlgeschlagen, kein Parser passt | Diese Art von Dokument wird noch nicht unterstützt. | Es wird nichts gebucht; das Dokument bleibt im Eingang. |
| Inkonsistent | Die Zahlen des Dokuments gehen nicht auf, oder eine Angabe Ihrer Bank weicht vom Gebuchten ab. | Den Grund lesen: Er nennt die Prüfung und beide Werte. Ein Depotauszug weicht ab, solange die Anfangsbestände nicht gebucht sind. |

Wertpapiere und ihre Positionskonten unter einem Depot sowie Konten für Gebühren werden
automatisch angelegt.

## Eine Buchung vervollständigen

Eine Zeile einer Umsatzanzeige wird nur auf Ihrem Konto gebucht und ist *Unausgeglichen*. Öffnen
Sie sie unter *Buchungen*, ergänzen Sie ein Posting auf der Gegenseite (ein Aufwands- oder
Einkommenskonto, bei einem Übertrag ein anderes eigenes Konto) mit dem entgegengesetzten Wert und
speichern Sie. Sobald die Werte sich zu null summieren, ist die Buchung *Ausgeglichen* und
verschwindet aus dem Eingang.

## Konten

Jedes Konto hat eine Art: *Vermögen* (Bankkonto, Depot, einzelne Wertpapierposition),
*Verbindlichkeit* (Kredit, Kreditkarte), *Einkommen*, *Aufwand* (Kategorien wie Gebühren oder Miete)
und *Eigenkapital* (Anfangsbestände). Ein Saldo wird nie gespeichert: Er ist die Summe der Postings
auf dem Konto. Bei einer Wertpapierposition zählt der Betrag die Stücke, der Wert ist in EUR.

## Albert oder einen externen Agenten fragen

*Albert* beantwortet Fragen zu Ihren Daten und ändert sie nur nach Ihrer Zustimmung. Ein externer
Agent verbindet sich über *Einstellungen > Verbundene Anwendungen*.
