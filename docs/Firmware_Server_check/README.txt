BM2 FIRMWARE QUERY
==================

Kleines Python-Skript zur Abfrage des Quicklynks-Firmware-Servers
für den BM2 Battery Monitor.

Das Skript sendet eine Firmware-Upgrade-Abfrage an den Server und zeigt
die vom Server angebotene Firmware inklusive Version, Variante,
Dateiname und Download-URL an.


VORAUSSETZUNGEN
===============

Python 3 wird benötigt.

Zusätzliche Python-Pakete sind nicht erforderlich.
Das Skript verwendet ausschließlich die Python-Standardbibliothek.

Python-Version prüfen:

python --version


START
=====

Einfacher Aufruf mit den Standardwerten:

python .\bm2_firmware_query.py


Standardmäßig werden folgende Werte verwendet:

MAC:        20:34:7B:75:C6:45
vm:         9
lang:       en
ptype:      batterymonitor2
type-code:  c4dd4cd7dc0db51e
local-zone: 2


BEISPIEL MIT EIGENEN PARAMETERN
===============================

PowerShell:

python .\bm2_firmware_query.py --mac "20:34:7B:75:C6:45" --vm "7" --vflag "A" --lang "en" --ptype "batterymonitor2" --type-code "c4dd4cd7dc0db51e" --local-zone "2"


PARAMETER
=========

--mac
    MAC-Adresse des BM2.

    Beispiel:
    --mac "20:34:7B:75:C6:45"


--vm
    Firmware-Version, die dem Server als aktuell installierte
    Firmware gemeldet wird.

    Beispiel:
    --vm "7"

    Wichtig:
    Der Wert bedeutet NICHT, dass Firmware V7 heruntergeladen
    werden soll.

    Der Server bekommt damit lediglich mitgeteilt, dass das
    anfragende Gerät derzeit Firmware V7 besitzt.


--vflag
    Optionaler Firmware-Flag.

    Beispiele:
    --vflag "A"
    --vflag "B"

    In bisherigen Tests scheint der Server ungültige oder unbekannte
    Werte teilweise zu ignorieren bzw. auf Variante A zurückzufallen.


--lang
    Sprache der Anfrage.

    Mögliche bekannte Werte:

    en
    cn

    Beispiel:
    --lang "en"


--ptype
    Produkttyp.

    Standard:

    batterymonitor2

    Weitere aus der BM2-App bekannte Werte:

    bm2li
    bm2ch852


--type-code
    Quicklynks Type-Code.

    Standard:

    c4dd4cd7dc0db51e

    Beispiel:

    --type-code "c4dd4cd7dc0db51e"


--local-zone
    UTC-Zeitzonenoffset.

    Beispiel für UTC+2:

    --local-zone "2"


--timeout
    Timeout der Serveranfrage in Sekunden.

    Standard:

    15

    Beispiel:

    --timeout 30


--raw
    Zeigt die komplette JSON-Antwort des Servers an.

    Beispiel:

    python .\bm2_firmware_query.py --vm "7" --raw


WICHTIG BEI DEN PARAMETERN
==========================

Die Kommandozeilenparameter heißen:

--type-code
--local-zone

Nicht:

--typeCode
--localZone


NORMALE ABFRAGE
===============

Beispiel:

python .\bm2_firmware_query.py --vm "7"


Mögliche Ausgabe:

BM2 Firmware-Abfrage
--------------------

MAC: 20:34:7B:75:C6:45
vm:  7

code:    0
msgcode: Success
method:  queryFirmUpgrade

Firmware-Angebot:
  Version:      8.0
  Variante:     A
  Name:         BatteryMonitor2_20220401_V0008_0_A
  Changelog:    V8
  Erstellt:     2022-04-20 10:41:58
  Dateityp:     bin
  ID:           300
  Force:        0
  Download-URL: https://...
  Pfad:         https://...


KOMPLETTE SERVERANTWORT ANZEIGEN
================================

Für Analysezwecke empfiehlt sich die Option --raw.

Beispiel:

python .\bm2_firmware_query.py --vm "7" --raw


Dann wird die komplette JSON-Antwort ausgegeben.


BEISPIEL FÜR EINE SERVERANTWORT
===============================

{
  "msgcode": "Success",
  "code": 0,
  "method": "queryFirmUpgrade",
  "data": {
    "ptype": "batterymonitor2",
    "vflag": "A",
    "vm": "8.0",
    "vname": "BatteryMonitor2_20220401_V0008_0_A",
    "vlog": "V8",
    "fileType": "bin",
    "id": 300
  }
}


VERSCHIEDENE FIRMWAREVERSIONEN TESTEN
=====================================

Beispiel mit gemeldeter Firmware V1:

python .\bm2_firmware_query.py --vm "1"


Beispiel mit gemeldeter Firmware V7:

python .\bm2_firmware_query.py --vm "7"


Beispiel mit gemeldeter Firmware V8:

python .\bm2_firmware_query.py --vm "8"


Beispiel mit gemeldeter Firmware V9:

python .\bm2_firmware_query.py --vm "9"


SERVERLOGIK / BISHERIGE ERKENNTNISSE
====================================

Bestätigt:

Bei bisherigen Tests wird für den Produkttyp "batterymonitor2"
bei älteren gemeldeten Firmware-Versionen Firmware V8 angeboten.


Bestätigt:

Ein reales BM2-Gerät kann Firmware V9 installiert haben.


Bestätigt:

Mit den bisher getesteten Parametern konnte über den bekannten
Firmware-Server trotzdem maximal Firmware V8 gefunden werden.


Bestätigt:

Verschiedene frei gewählte Werte für unter anderem

MAC
lang
type-code
local-zone
vflag

führten in bisherigen Tests nicht dazu, dass Firmware V9
angeboten wurde.


Beispiel:

Auch ungewöhnliche Werte wie

vflag=C

oder andere beliebige Inhalte führten weiterhin zur
Serverantwort mit Variante A.


Glaube ich:

Variante A scheint bei vielen unbekannten oder nicht passenden
Parameterkombinationen ein Default- bzw. Fallback-Wert des Servers
zu sein.


Unsicher:

Es ist bisher nicht bekannt, über welchen Serverpfad oder welche
zusätzlichen Parameter Firmware V9 verteilt wurde oder wird.


HILFE ANZEIGEN
==============

Alle verfügbaren Optionen des Skripts anzeigen:

python .\bm2_firmware_query.py --help


SICHERHEIT
==========

Das Skript führt ausschließlich eine Firmware-Abfrage beim
Quicklynks-Server durch.

Es schreibt keine Firmware auf das BM2-Gerät.

Es verändert keine Einstellungen des BM2.

Es führt kein Firmwareupdate durch.

Der Download einer Firmwaredatei erfolgt ebenfalls nicht automatisch.