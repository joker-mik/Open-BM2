# Battery Monitor 0.4.2-re - Testplan fuer den naechsten Messtag

Stand: 10.09.2026. APK BatteryMonitor-0.4.2-RE.apk, GitHub-Build 79, Commit 709227b136f6613dce26888749bb1fb6df4c1e30.

## Ziel

V9-Verhalten gegen den untersuchten V8-Code pruefen: hohe Spannung ohne Bewegung, MEMS-Einfluss beim Abschalten, passive Daten und nachtraegliches Abholen von Startkurven. Auf dem Tisch laeuft physikalisch niemals ein Motor, auch wenn der BM2 sein Aktivitaetsflag setzt.

## Vorbereitung

- Vor einer eventuell notwendigen Neuinstallation alte History/Exporte sichern. Signaturkonflikt moeglich; nicht ungesichert deinstallieren.
- Nur das ausgebaute BM2-Modul an ein geregeltes, strombegrenztes Labornetzteil anschliessen. Keine Fahrzeugbatterie parallel. Polaritaet kontrollieren, Leitungen entlasten. In diesen Versuchen nicht ueber 14,5 V gehen.
- Sollspannung und moeglichst reale Klemmenspannung notieren. Ein Sollwert beweist weder Tiefe noch Dauer eines kurzen Einbruchs.
- HCI-Snoop einschalten und eingeschaltet lassen. Original-BM2, JMP und andere BLE-Clients schliessen.
- Neue APK oeffnen. Sie startet direkt im RE-Testmonitor. Bluetooth und angeforderte Standortberechtigungen erlauben. Keine Internetberechtigung, keine GPS-Aufzeichnung.
- RE im Vordergrund lassen. Appwechsel/Sperren beendet Scan und GATT. Nach Rueckkehr bewusst erneut starten. Im Vordergrund bleibt das Display an.

## Aufnahme pruefen - vor dem ersten eigentlichen Versuch

1. Bei 12,5 V **Scan starten**, gegebenenfalls gefundenes BM2 auswaehlen. Danach muss der ADV-Zaehler steigen und das Empfangsalter regelmaessig klein werden. GATT bleibt getrennt.
2. Marker `TESTBEGINN, 12,5 V, ruhig` speichern.
3. **GATT verbinden**: Scan endet. F5-Zaehler muss steigen, timeB sich aendern. Flag/timeC sichtbar.
4. **Trennen**: F5-Alter steigt weiter; alte Werte sind nicht live. **Scan starten** muss wieder neue ADV-Pakete liefern.
5. Einmal **Alle Testlogs exportieren** und Erfolg pruefen. Export beendet Scan/GATT; anschliessend fuer den Versuch neu starten.

Bei fehlenden Paketen hier stoppen. HCI-Snoop allein startet keinen BLE-Scan. Screenshots sind optional; automatische Rohdatenlogs sind der Hauptnachweis.

## Pflichtversuche

Spannungen und Zeiten sind Versuchsparameter, keine allgemeinen Diagnosegrenzen. Jeden Schritt per Marker kennzeichnen.

| Test | Handy-Modus | Ablauf | Frage |
|---|---|---|---|
| A | Nur Scan | 12,5 V ruhig 60 s; 14,5 V ruhig 60 s; 12,5 V ruhig 180 s | Welche ADV-Felder aendern sich ohne Motor/Bewegung? |
| B | GATT/F5 | Gleicher Ablauf: 12,5 V 60 s; 14,5 V 60 s; 12,5 V 180 s, alles ruhig | Setzt hohe Spannung das Flag ohne Bewegung? Wann faellt es? |
| C | GATT/F5 | 12,5 V ruhig 60 s; 30 s kontrolliert bewegen/neigen; 30 s ruhig, Spannung konstant | Setzt Bewegung allein das Flag? Ausgangswert festhalten. Keine Reaktion beweist keinen fehlenden Sensor. |
| D | GATT/F5 | 14,5 V 60 s; Bewegung beginnen; auf 12,5 V gehen und 30 s weiterbewegen; dann 60 s ruhig | Verzoegert Bewegung das Ende bei niedriger Spannung? Nicht nur bei weiterhin 14,5 V beobachten. |
| E | Zuerst nur Scan, GATT getrennt | Nach 180 s bei 12,5 V: Einbruch auf ca. 9,0 V fuer 0,5-1 s, dann 14,5 V. Mindestens 10 s warten. Erst danach verbinden und E6 lesen. | Entsteht eine neue Detailkurve ganz ohne GATT waehrend des Starts? Nicht bloss einen alten gespeicherten Start sehen. |
| F | Wieder zuerst nur Scan | Zurueck 12,5 V, 180 s warten. Zweiter Einbruch ca. 10,5 V fuer 0,5-1 s, dann 14,5 V. Erst anschliessend verbinden/E6 lesen. | Neue Kurve und lokale Aufbewahrung beider Abrufe pruefen. Nicht erkannter zweiter Start ist ebenfalls ein Ergebnis. |

Bei F alternativ ca. 9,5 V verwenden, falls 10,5 V keinen neuen Start erzeugt; eigenen Marker setzen. Bei manueller Netzteilverstellung keine exakte Impulsform unterstellen. Jeder Abruf muss mit Ergebnis oder explizitem Timeout enden.

**Die RE-App zeigt die letzten zwei erfolgreichen E6-Abrufe, nicht automatisch zwei verschiedene Starts.** Alle Abrufe werden getrennt aufbewahrt. Testzeitpunkte, Kurvenform und Startspannungswerte gegenpruefen.

## Abschluss

- Nach letztem Schritt mindestens 180 s bei 12,5 V ruhig warten. Dann GATT verbinden und **History 60 Slots** lesen. Nominell zwei Stunden; bei laengerem Versuch zwischendurch zusaetzlich abrufen.
- Optional **E9 nur lesen** (`E9 01`). Kein E9 03/E9 E3, keine Batterietyp-/Kennlinienwrites, kein Firmwareupdate.
- `TESTENDE` markieren. Alle Testlogs exportieren. ZIP enthaelt JSONL-Sitzungen sowie E6-Binaertransfers. HCI-Datei separat sichern.
- Notieren: Netzteilmodell, Strombegrenzung, reale Einbruchsdauer soweit bekannt, besondere Zwischenfaelle. Screenshots nur optional bei unerwartetem Verhalten.

## Optional am Fahrzeug

Nur im Freien und sicher im Stand. Nicht fahren und gleichzeitig das Handy bedienen. Einen Durchlauf nur mit Scan und einen getrennten mit F5 aufzeichnen. Knoepfe **Motor tatsaechlich AN/AUS** dokumentieren die reale Beobachtung, sie schalten keine Diagnose frei. Nichts am laufenden Ladesystem abklemmen und keinen Fehler kuenstlich erzeugen.

## Erwartungen nicht mit Messungen verwechseln

Advertising-Byte 13 ist Starttest-Bewertung, kein Start-/Stop-Ereignis. Es muss nach Abstellen nicht auf 3 wechseln. activityFlag ist kein Drehzahlsensor. Die Test-APK ist auf GitHub gebaut und statisch geprueft, aber noch nicht am echten Nutzergeraet ausgefuehrt.
