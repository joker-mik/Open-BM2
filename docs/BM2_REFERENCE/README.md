# Open BM2 - Kanonische technische Referenz

Stand: 2026-09-09, Dokumentversion 3.0.

Diese Kapitel bilden zusammen die kanonische, diff-freundliche Entwicklerdokumentation fuer Open BM2. Sie konsolidieren die frueher getrennten Reverse-Engineering-Dokumente und enthalten die Erkenntnisse aus V8-Firmware, V9-HCI-Snoop und BM2-3.8.0-Android-App.

Konfidenzsprache: **Bestaetigt**, **Glaube ich**, **Unsicher**, **Weiss ich nicht**.

## Kapitel

1. [Grundlage, Hardware, BLE und AES](00_04.md)
2. [Advertising und F5-Livedaten](05_06.md)
3. [Befehle, Firmware, Crank und History](07_10.md)
4. [Batterietyp, SOC-Kennlinie und Ladetest](11_13.md)
5. [MEMS, reale Zeitreihe und Original-App](14_16.md)
6. [Advertising-first-Architektur, Datenmodell und Fehlerstrategie](17_19.md)
7. [OTA, Varianten und offene Felder](20_22.md)
8. [Naechste Schritte, Referenzen und Schlussfolgerung](23_25.md)

## Leitentscheidung fuer Open BM2

Advertising wird zuerst passiv entschluesselt und sofort angezeigt. Eine aktive GATT-Verbindung wird nur bei Bedarf aufgebaut, insbesondere zur Bestaetigung eines Motorlauf-Kandidaten ueber F5 `activityFlag`, zur History-Synchronisation oder fuer Start-/Ladetests.

Die zusammengefuehrte DOCX `BM2_Reverse_Engineering_Konsolidiert_v3.0.docx` wird aus derselben Referenz erzeugt.
