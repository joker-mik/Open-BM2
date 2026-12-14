# Ladetest: Ueberarbeitung (Arbeitsstand)

## Anforderungen
1. Das letzte erfolgreich abgeschlossene Testergebnis wird je Geraeteadresse dauerhaft gespeichert und nach App-Neustart wieder angezeigt.
2. Das letzte Ergebnis wird im Hamburger-Menue unter Datenexport als CSV exportierbar. Ohne Ergebnis kein leerer Erfolgs-Export.
3. Der Ladetest baut eine benoetigte GATT-Verbindung selbst auf und nach Abschluss/Abbruch wieder ab. Bereits bestehende Verbindungen werden nicht ungefragt getrennt.
4. Tab-Startseite: letzter Test mit Messwerten und Bewertung, darunter **Erneut testen**. Ohne bisheriges Ergebnis: neutraler Leerzustand und **Test vorbereiten**. Danach Ablaufuebersicht mit **Abbrechen** (zurueck zum letzten Ergebnis) und **Test starten**. Hinweise zu den Grenzen der Diagnose ins Fragezeichen.
5. Kein sichtbarer Platzhalter `$number` oder `$title` in Stufenueberschriften; statt `1 · Titel` z. B. `1 – Leerlaufmessung`.
6. Benutzertexte im Ladetest ohne das Wort BM2, in beiden Sprachen.

## Ablauf und Fehlerbehandlung
- Ergebnis bei erfolgreichem E2-Reply sofort mit Zeitstempel, Geraeteadresse, Status, Leerlauf- und Hochdrehzahlspannung und Rohtelegramm persistieren.
- Laufenden Test nicht durch Navigieren auf eine andere Registerkarte abbrechen; nach Rueckkehr Fortschritt anzeigen.
- Abbruch vor Beginn der E1-Messung: altes Ergebnis unveraendert lassen.
- Fehler/Timeout/Verbindungsverlust: bisheriges Ergebnis behalten und verstaendliche Fehlermeldung anzeigen; Wiederholung erlauben.
- Auto-GATT nur nach ausdruecklichem Teststart; nicht beim bloßen Oeffnen des Tabs.
- Bei automatisch aufgebauter Verbindung nach Abschluss/Fehler/Abbruch die Verbindung schliessen und passiven Broadcast-Scan wieder aufnehmen.
- Vorpruefung soll nach GATT-Verbindungsaufbau frische F5-Daten abwarten, damit kein veralteter Ladestatus eine falsche Warnung erzeugt.

## Abnahmetests
- Letzten Test abschliessen, App beenden, neu starten: identische Werte und Zeitstempel sichtbar.
- Zwei Geraete mit verschiedenen Ergebnissen auswaehlen: keine Datenvermischung.
- Ergebnis-CSV mit und ohne gespeicherten Test pruefen.
- Test aus passivem Scan heraus starten: automatisch verbinden, E1/E2, Ergebnis, automatisch trennen.
- E1/E2-Timeout und Verbindungsverlust: altes Ergebnis bleibt erhalten.
- Sprachwechsel DE/EN: keine sichtbaren BM2-Nennungen, keine Stringinterpolations-Platzhalter.

## Vorbereitung der Leerlaufmessung (0.5.8)

Gemaess der in der OEM-App angezeigten Anleitung: Motor starten und im
Leerlauf laufen lassen, Scheinwerfer einschalten, Klimaanlage und andere
nicht benoetigte Verbraucher ausschalten, dann die Leerlaufmessung starten.
Die Hinweise stehen in der Ablaufuebersicht und direkt vor Schritt 1 (DE/EN).
Messablauf, BLE-Kommandos, Drehzahlvorgabe und Bewertungsgrenzen bleiben
unveraendert.
