BM2 FIRMWARE QUERY
==================

Kleines Python-Skript zur Abfrage des Quicklynks-Firmware-Servers fuer den
BM2 Battery Monitor. Das Skript fuehrt nur die Serverabfrage aus. Es flasht
keine Firmware und veraendert das BM2 nicht.

WICHTIG ZUM V9-/FEE0-MODUL
===========================

Der tatsaechlich beobachtete OEM-Request des untersuchten V9-Moduls ist in
OEM_V9_REQUEST.md dokumentiert. BM2 3.8.0 klassifiziert dieses Modul als
ptype=bm2ch852. Im beobachteten Request wurde KEIN vflag gesendet.

Alle MAC-Adressen in dieser Dokumentation sind neutrale Beispiele.

VORAUSSETZUNGEN
===============

Python 3. Zusaetzliche Python-Pakete sind nicht erforderlich; das Skript
verwendet die Standardbibliothek.

BEISPIEL FUER DAS V9-/FEE0-PROFIL
=================================

PowerShell:

python .\bm2_firmware_query.py --mac "11:22:33:44:55:66" --vm "9" --ptype "bm2ch852" --lang "cn" --type-code "c4dd4cd7dc0db51e" --local-zone "2" --raw

Wichtig: Fuer die moeglichst genaue Nachbildung des beobachteten V9-Requests
KEIN --vflag ergaenzen. Die OEM-App hatte bei diesem Request keinen
nichtleeren vflag-Wert.

PARAMETER
=========

--mac
    BLE-MAC des BM2. In der Repo-Dokumentation nur neutrale Beispiele
    verwenden, z. B. 11:22:33:44:55:66.

--vm
    Aktuell installierte Firmwareversion, die dem Server gemeldet wird.
    Der Wert ist keine gewuenschte Downloadversion.

--vflag
    Optionales A/B-Firmwareflag. Die OEM-App sendet dieses Feld nur, wenn
    lokal ein nichtleerer Wert vorhanden ist. Beim beobachteten V9-/FEE0-
    Request war es nicht enthalten.

--lang
    Sprache der Anfrage. Bekannte Appwerte: en oder cn. BM2 3.8.0 verwendet
    en nur bei englischer Locale, sonst cn.

--ptype
    Produkttyp. Bekannte Appwerte:
      batterymonitor2
      bm2li
      bm2ch852

    Fuer das untersuchte V9-/FEE0-Modul wurde bm2ch852 tatsaechlich von der
    OEM-App verwendet. vm=9 allein waehlt diesen Typ nicht aus; entscheidend
    ist die OTA-Serviceerkennung.

--type-code
    Quicklynks typeCode. Beobachteter/fester Appwert:
      c4dd4cd7dc0db51e

--local-zone
    UTC-Offset in Stunden. Im beobachteten Request: 2.

--timeout
    HTTP-Timeout in Sekunden; nur eine lokale Skriptoption und kein
    Formularparameter der OEM-App.

--raw
    Gibt die komplette JSON-Antwort aus; nur eine lokale Skriptoption und
    kein Formularparameter der OEM-App.

OEM-REQUEST UND NICHT GESENDETE FELDER
======================================

Siehe OEM_V9_REQUEST.md. Dort sind die tatsaechlich gesendeten Felder sowie
explizit die NICHT im queryFirmUpgrade-Request enthaltenen Angaben wie
Firmware-Dateiname, downFile, fileType, OTA-UUID, Hardware-Revision,
Batterietyp, Android-ID oder GPS-Daten aufgefuehrt.

SICHERHEIT
==========

Ein manuell erzwungenes ptype=batterymonitor2 kann einen klassischen V8-Link
liefern. Das ist kein Kompatibilitaetsnachweis fuer ein Geraet, das die OEM-
App als bm2ch852 klassifiziert. Keine V8-BIN-Datei auf ein solches Modul
schreiben.
