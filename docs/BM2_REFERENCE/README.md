# Open BM2 - Kanonische technische Referenz

Stand: 2026-09-09, Dokumentversion 3.0.

Diese Kapitel bilden zusammen die kanonische, diff-freundliche Entwicklerdokumentation fuer Open BM2. Sie konsolidieren die frueher getrennten Reverse-Engineering-Dokumente und enthalten die Erkenntnisse aus V8-Firmware, V9-HCI-Snoop und BM2-3.8.0-Android-App.

Konfidenzsprache: **Bestaetigt**, **Glaube ich**, **Unsicher**, **Weiss ich nicht**.

## Kapitel

1. [Grundlage, Hardware, BLE und AES](00_04.md)
2. [Advertising und F5-Livedaten](05_06.md)
3. [Befehle, Firmware, Crank, History, Batterietyp, SOC und Ladetest](07_13.md)
4. [MEMS, reale Zeitreihe, Original-App, Advertising-first-Architektur und Datenmodell](14_19.md)
5. [OTA, Varianten, offene Felder und naechste Schritte](20_25.md)

## Leitentscheidung fuer Open BM2

Advertising wird zuerst passiv entschluesselt und sofort angezeigt. Eine aktive GATT-Verbindung wird nur bei Bedarf aufgebaut, insbesondere zur Bestaetigung eines Motorlauf-Kandidaten ueber F5 `activityFlag`, zur History-Synchronisation oder fuer Start-/Ladetests.

Die zusammengefuehrte DOCX `BM2_Reverse_Engineering_Konsolidiert_v3.0.docx` wird aus derselben Referenz erzeugt.
