#!/usr/bin/env python3
"""
BM2 Firmware-Abfrage gegen den Quicklynks-Server.

Standardbibliothek only - keine zusätzlichen Python-Pakete nötig.

Beispiele:
    python bm2_firmware_query.py --mac "11:22:33:44:55:66" --vm 9
    python bm2_firmware_query.py --mac "11:22:33:44:55:66" --vm 9 --raw
    python .\bm2_firmware_query.py  --mac "11:22:33:44:55:66" --vm "7" --vflag "A" --lang "en" --ptype "batterymonitor2"  --type-code "c4dd4cd7dc0db51e" --local-zone "2" --timeout "15"
"""

import argparse
import json
import sys
import urllib.error
import urllib.parse
import urllib.request


ENDPOINT = "https://api.quicklynks.com/v1/versionInterface?"
DEFAULT_TYPE_CODE = "c4dd4cd7dc0db51e"


def query_firmware(
    mac: str,
    vm: str,
    lang: str = "en",
    ptype: str = "batterymonitor2",
    type_code: str = DEFAULT_TYPE_CODE,
    local_zone: str = "2",
    vflag: str | None = None,
    timeout: int = 15,
) -> dict:
    form = {
        "method": "queryFirmUpgrade",
        "mac": mac,
        "vm": vm,
        "lang": lang,
        "ptype": ptype,
        "typeCode": type_code,
        "localZone": local_zone,
    }

    if vflag:
        form["vflag"] = vflag

    body = urllib.parse.urlencode(form).encode("utf-8")

    request = urllib.request.Request(
        ENDPOINT,
        data=body,
        method="POST",
        headers={
            "Content-Type": "application/x-www-form-urlencoded",
            "Accept": "application/json",
            "User-Agent": "BM2-Firmware-Query/1.0",
        },
    )

    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as exc:
        error_body = exc.read().decode("utf-8", errors="replace")
        raise RuntimeError(
            f"HTTP-Fehler {exc.code}: {exc.reason}\n{error_body}"
        ) from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"Verbindungsfehler: {exc.reason}") from exc

    try:
        return json.loads(raw)
    except json.JSONDecodeError as exc:
        raise RuntimeError(
            "Der Server hat kein gueltiges JSON geliefert:\n" + raw
        ) from exc


def print_summary(result: dict) -> None:
    print(f"code:    {result.get('code')}")
    print(f"msgcode: {result.get('msgcode')}")
    print(f"method:  {result.get('method')}")

    data = result.get("data")

    if not data:
        print("\nKeine Firmware im Feld 'data' angeboten.")
        print("Das kann z.B. bedeuten, dass fuer die angegebene vm kein Upgrade angeboten wird.")
        return

    print("\nFirmware-Angebot:")
    print(f"  Version:     {data.get('vm')}")
    print(f"  Variante:    {data.get('vflag')}")
    print(f"  Name:        {data.get('vname')}")
    print(f"  Changelog:   {data.get('vlog')}")
    print(f"  Erstellt:    {data.get('createTime')}")
    print(f"  Dateityp:    {data.get('fileType')}")
    print(f"  ID:          {data.get('id')}")
    print(f"  Force:       {data.get('force')}")
    print(f"  Download-URL:{' ' if data.get('url') else ''}{data.get('url')}")
    print(f"  Pfad:        {' ' if data.get('path') else ''}{data.get('path')}")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="BM2-Firmware beim Quicklynks-Server abfragen."
    )
    parser.add_argument(
        "--mac",
        default="11:22:33:44:55:66",
        help="BLE-MAC des BM2",
    )
    parser.add_argument(
        "--vm",
        default="9",
        help="Aktuelle Firmwareversion, die an den Server gemeldet wird (Default: 9)",
    )
    parser.add_argument(
        "--lang",
        default="en",
        choices=["en", "cn"],
        help="Sprache fuer die Serverabfrage (Default: en)",
    )
    parser.add_argument(
        "--ptype",
        default="batterymonitor2",
        help="Produkttyp (Default: batterymonitor2)",
    )
    parser.add_argument(
        "--type-code",
        default=DEFAULT_TYPE_CODE,
        help=f"typeCode (Default: {DEFAULT_TYPE_CODE})",
    )
    parser.add_argument(
        "--local-zone",
        default="2",
        help="UTC-Offset in Stunden (Default: 2)",
    )
    parser.add_argument(
        "--vflag",
        default=None,
        help="Optionaler vflag, z.B. A oder B",
    )
    parser.add_argument(
        "--timeout",
        type=int,
        default=15,
        help="Timeout in Sekunden (Default: 15)",
    )
    parser.add_argument(
        "--raw",
        action="store_true",
        help="Komplette JSON-Antwort ausgeben",
    )
    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()

    print("BM2 Firmware-Abfrage")
    print("--------------------")
    print(f"MAC: {args.mac}")
    print(f"vm:  {args.vm}")
    if args.vflag:
        print(f"vflag: {args.vflag}")
    print()

    try:
        result = query_firmware(
            mac=args.mac,
            vm=args.vm,
            lang=args.lang,
            ptype=args.ptype,
            type_code=args.type_code,
            local_zone=args.local_zone,
            vflag=args.vflag,
            timeout=args.timeout,
        )
    except RuntimeError as exc:
        print(f"Fehler: {exc}", file=sys.stderr)
        return 1

    if args.raw:
        print(json.dumps(result, indent=2, ensure_ascii=False))
    else:
        print_summary(result)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
