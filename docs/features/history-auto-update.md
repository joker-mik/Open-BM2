# Automatische History-Aktualisierung (0.5.0-alpha19)

## Einstellungen im Hamburger-Menue

**Aktualisierung History** (englisch: History updates) hat drei Modi:

- **Immer:** Bei Sichtung des ausgewaehlten Geraetes in Reichweite automatisch synchronisieren. Bei anhaltender Reichweite fruehestens alle 15 Minuten erneut. Jede Synchronisation schliesst GATT am Ende.
- **Nie (Voreinstellung):** Keine automatisch ausgeloesten GATT-History-Verbindungen. Die passive Live-Uebersicht per BLE-Advertising bleibt unveraendert; explizit gestartete Tests und manuelle Lesevorgaenge sind weiter moeglich.
- **Laden erkannt:** Bei Geraetestatus 4 (elektrische Ladeaktivitaet) eine Synchronisation ausloesen. Beim Uebergang von Status 4 auf einen anderen Status nochmals synchronisieren, damit die letzten Messpunkte abgeholt werden. GATT wird nach dem Lesen wieder geschlossen.

**Wichtig:** Status 4 belegt *Laden erkannt*, nicht notwendig Motorlauf (z. B. externe Ladegeraete).

Bei **Laden erkannt** kann **Oder bei 80 % unbekannten Daten** aktiviert werden. Auch ohne Ladeerkennung wird bei Reichweite synchronisiert, sobald die seit der letzten erfolgreichen History-Synchronisation verstrichene Zeit rechnerisch mindestens 20.160 noch unbekannten 2-Minuten-Slots entspricht.

## Herkunft der Schwelle und Unsicherheit

Das BM2-Handbuch nennt eine Aufbewahrungsdauer von *bis zu 35 Tagen* und die History wurde mit 2-Minuten-Raster bestaetigt:

```text
35 Tage * 24 Stunden * 30 Slots/Stunde = 25.200 theoretische Slots
80 % von 25.200 = 20.160 Slots = 28 Tage
```

Die exakte Hardware-Ringkapazitaet und moegliche reservierte Verwaltungsbereiche wurden noch nicht per Ueberlauftest bestaetigt. Die 80-%-Schwelle ist **eine konservative zeitliche Abschaetzung anhand der Herstellerangabe**, **kein Auslesen eines Speicherfuellstands**. Nach dem ersten erfolgreichen Sync wird das Datum im lokalen History-SQLite-Speicher nachgefuehrt. Solange keine erfolgreiche Synchronisation nachgewiesen ist, loest die aktivierte 80-%-Sicherung bei Reichweite vorsorglich einen ersten Abruf aus.

Bei fehlender Reichweite kann die App keinen Datenverlust verhindern.

## Verbindung und Hintergrund

Das bestehende gefilterte passive BLE-Advertising bleibt fuer die Live-Uebersicht, Reichweitenerkennung und Alarme aktiv. Nur fuer das Lesen benoetigter GATT-Daten wird eine temporaere Verbindung aufgebaut. Der Autoabruf verwendet die vorhandenen E8/E9-, E7/E3- und (falls noetig) E6-Protokollpfade, anschliessend wird GATT wieder geschlossen.

- Bei sichtbarer App steuert das ViewModel die automatische Verbindung; laufende manuelle Operationen, Einstellungen und Tests haben Vorrang.
- Bei geschlossener App kann der bestehende PendingIntent-Scan einen kurzzeitigen Android-Foreground-Service vom Typ `connectedDevice` mit sichtbarer Benachrichtigung ausloesen.
- Es wird nur das **aktuell ausgewaehlte Geraet** automatisch synchronisiert; bekannte weitere Geraete werden weiterhin passiv beobachtet.
- Vorherige sync-bezogene Zustandswechsel bleiben bis zum naechsten erfolgreichen Abruf vorgemerkt. Neue Versuche sind mindestens 60 Sekunden auseinander; eine aktive Sitzung ist per Lease geschuetzt und endet spaetestens nach einem Timeout.
- Fehlgeschlagene GATT-/History-Abrufe gelten nicht als erfolgreich. Bereits gespeicherte Daten bleiben erhalten.
- Ein erfolgreicher manueller History-Abruf aktualisiert ebenfalls die Referenzzeit fuer die 80-%-Abschaetzung.
- Das App-Start-/Menueverhalten allein oeffnet keine GATT-Verbindung.

**Android-Einschraenkungen:** Automatische Hintergrund-BLE-Erkennung benoetigt auf modernen Android-Versionen passende Bluetooth- und Hintergrundstandortberechtigungen. Android kann Foreground-Service-Starts aus dem Hintergrund trotz erteilter Berechtigungen sperren bzw. verzögern. Es gibt deshalb keine Garantie einer punktgenauen Ausfuehrung, insbesondere nicht bei gekillter App, Stromsparbeschraenkungen und fehlendem Funksignal. Abgewiesene Startversuche werden nicht als erfolgreicher Download gezaehlt.

## Tests und offene Hardwarefragen

Unit-Tests sichern die Auswahl (Nie/Immer/Laden erkannt), Ladebeginn/-ende, Retry-Sperre und die 28-Tage-Rechnung ab.

Noch auf einem echten Batteriemonitor zu testen:

1. Ladebeginn (Advertising-Status 4), kurzer GATT-Abruf, Rueckkehr zu Advertising.
2. Ende der Ladung (4 -> !=4), zweiter History-Abruf und erhaltene letzte Slots.
3. Ausfall von GATT oder Android-Berechtigungen: vorhandene History wird nicht verworfen.
4. App im Hintergrund und neu gestarteter Prozess, OS-Foreground-Service-Beschraenkungen.
5. 80-%-Fallback nach Zeitversatz/Simulation und tatsaechliche History-Speicherkapazitaet.
