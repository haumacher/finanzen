"""
Spike: Parser für ING-DiBa "Bestandsdetails"-PDFs.

Strategie: pdfplumber extrahiert Text in Leserichtung; wir parsen den Text
zeilenweise an festen Ankerpunkten (Labels und Section-Überschriften).
Tabellen-Extraktion von pdfplumber funktioniert auf diesem Layout nicht
zuverlässig, deshalb regex über die Umsätze-Zeilen.
"""

from __future__ import annotations

import re
import sys
from dataclasses import dataclass, asdict, field
from datetime import date, datetime
from decimal import Decimal
import json

import pdfplumber


# --- Hilfsfunktionen für deutsche Zahlen-/Datumsformate ---------------------

_NUM_RE = re.compile(r"[+\-]?\d{1,3}(?:\.\d{3})*(?:,\d+)?")
_PCT_RE = re.compile(r"([+\-]?\d{1,3}(?:\.\d{3})*(?:,\d+)?)\s*%")


def parse_decimal(s: str) -> Decimal:
    """'1.267,10' -> Decimal('1267.10'); '234,195' -> Decimal('234.195')."""
    s = s.strip().replace(".", "").replace(",", ".")
    return Decimal(s)


def parse_date(s: str) -> date:
    return datetime.strptime(s.strip(), "%d.%m.%Y").date()


def parse_datetime_de(s: str) -> datetime:
    """'13.05.2026 15:33 Uhr' -> datetime."""
    s = s.replace(" Uhr", "").strip()
    return datetime.strptime(s, "%d.%m.%Y %H:%M")


# --- Datenmodell ------------------------------------------------------------


@dataclass
class Transaction:
    date: date
    type: str
    quantity: Decimal
    price: Decimal
    total: Decimal


@dataclass
class Position:
    name: str
    isin: str
    wkn: str
    quantity: Decimal
    altbestand: Decimal
    cost_per_unit: Decimal
    cost_total: Decimal
    price: Decimal
    market_value: Decimal
    gain_abs: Decimal
    gain_pct: Decimal


@dataclass
class DepotSnapshot:
    owner: str
    snapshot_at: datetime
    depot_type: str
    depot_id: str
    depot_total_value: Decimal
    position: Position
    transactions: list[Transaction] = field(default_factory=list)


# --- Parser -----------------------------------------------------------------


# Zeile vor der Umsatzart in Umsätze-Tabelle:
# "20.12.2024 Kauf 20Stück 234,00EUR 4.683,90EUR"
_UMSATZ_RE = re.compile(
    r"^(?P<date>\d{2}\.\d{2}\.\d{4})\s+"
    r"(?P<type>\S+(?:\s\S+)*?)\s+"
    r"(?P<qty>[\d.,]+)\s*Stück\s+"
    r"(?P<price>[\d.,]+)\s*EUR\s+"
    r"(?P<total>[\d.,]+)\s*EUR\s*$"
)


def _find_line(lines: list[str], needle: str, start: int = 0) -> int:
    for i in range(start, len(lines)):
        if needle in lines[i]:
            return i
    raise ValueError(f"Marker not found: {needle!r}")


def parse_bestandsdetails(pdf_path: str) -> DepotSnapshot:
    with pdfplumber.open(pdf_path) as pdf:
        text = "\n".join(p.extract_text() for p in pdf.pages)

    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]

    # Header: erste Zeile ist Dokumenttitel, dann Owner, dann Zeitstempel.
    title_idx = _find_line(lines, "Bestandsdetails")
    owner = lines[title_idx + 1]
    snapshot_at = parse_datetime_de(lines[title_idx + 2])

    # Depot-Block: "Direkt-Depot Gesamtwert" gefolgt von "<depot-id> <value> EUR"
    depot_hdr_idx = _find_line(lines, "Gesamtwert")
    depot_type = lines[depot_hdr_idx].replace("Gesamtwert", "").strip()
    m = re.match(r"^(\d+)\s+([\d.,]+)\s*EUR$", lines[depot_hdr_idx + 1])
    if not m:
        raise ValueError(f"Unexpected depot line: {lines[depot_hdr_idx + 1]!r}")
    depot_id = m.group(1)
    depot_total = parse_decimal(m.group(2))

    # Details-Block: nach "Details" bis "Umsätze"
    details_start = _find_line(lines, "Details")
    umsaetze_start = _find_line(lines, "Umsätze", details_start)
    details = lines[details_start + 1 : umsaetze_start]

    # Wertpapiername: erste Zeile NACH "Details", bevor "Wertpapier" auftaucht.
    # Im Layout: Name | "Wertpapier" | "(https://...)" | "isin=...)" | "ISIN ... / WKN ..."
    name = details[0]
    # ISIN / WKN
    isin_line = next(ln for ln in details if ln.startswith("ISIN "))
    m = re.match(r"ISIN\s+(\S+)\s+/\s+WKN\s+(\S+)", isin_line)
    isin, wkn = m.group(1), m.group(2)

    def _value_after(label: str) -> str:
        line = next(ln for ln in details if ln.startswith(label))
        return line[len(label):].strip()

    bestand = parse_decimal(_value_after("Bestand").replace("Stück", "").strip())
    altbestand = parse_decimal(_value_after("Altbestand").replace("Stück", "").strip())

    # "Einstandskurs / Einstandswert 234,195 EUR / 4.683,90 EUR"
    eink = _value_after("Einstandskurs / Einstandswert")
    m = re.match(r"([\d.,]+)\s*EUR\s*/\s*([\d.,]+)\s*EUR", eink)
    cost_per_unit = parse_decimal(m.group(1))
    cost_total = parse_decimal(m.group(2))

    kurs = _value_after("Kurs / Kurswert")
    m = re.match(r"([\d.,]+)\s*EUR\s*/\s*([\d.,]+)\s*EUR", kurs)
    price = parse_decimal(m.group(1))
    market_value = parse_decimal(m.group(2))

    # "+1.267,10 EUR(+27,05 %)" — Space vor '(' fehlt manchmal
    gv = _value_after("Gewinn / Verlust")
    m = re.match(r"([+\-]?[\d.,]+)\s*EUR\s*\(([+\-]?[\d.,]+)\s*%\)", gv)
    gain_abs = parse_decimal(m.group(1))
    gain_pct = parse_decimal(m.group(2))

    position = Position(
        name=name,
        isin=isin,
        wkn=wkn,
        quantity=bestand,
        altbestand=altbestand,
        cost_per_unit=cost_per_unit,
        cost_total=cost_total,
        price=price,
        market_value=market_value,
        gain_abs=gain_abs,
        gain_pct=gain_pct,
    )

    # Umsätze-Tabelle: Zeilen nach Header "Datum Umsatzart ..." bis Fußnote "*inkl."
    txns: list[Transaction] = []
    for ln in lines[umsaetze_start + 1 :]:
        if ln.startswith("*"):
            break
        if ln.startswith("Datum "):
            continue
        m = _UMSATZ_RE.match(ln)
        if not m:
            continue
        txns.append(
            Transaction(
                date=parse_date(m.group("date")),
                type=m.group("type"),
                quantity=parse_decimal(m.group("qty")),
                price=parse_decimal(m.group("price")),
                total=parse_decimal(m.group("total")),
            )
        )

    snapshot = DepotSnapshot(
        owner=owner,
        snapshot_at=snapshot_at,
        depot_type=depot_type,
        depot_id=depot_id,
        depot_total_value=depot_total,
        position=position,
        transactions=txns,
    )

    _validate(snapshot)
    return snapshot


# --- Plausibilitätschecks ---------------------------------------------------


def _approx(a: Decimal, b: Decimal, tol: Decimal = Decimal("0.05")) -> bool:
    return abs(a - b) <= tol


def _validate(s: DepotSnapshot) -> None:
    """Cross-checks. Reine Warnungen — Parse-Fehler werfen woanders."""
    p = s.position
    problems: list[str] = []

    # Bestand × Kurs ≈ Kurswert
    if not _approx(p.quantity * p.price, p.market_value):
        problems.append(
            f"quantity*price={p.quantity * p.price} != market_value={p.market_value}"
        )

    # Bestand × Einstandskurs ≈ Einstandswert (Rundung in cost_per_unit beachten)
    if not _approx(p.quantity * p.cost_per_unit, p.cost_total, tol=Decimal("0.5")):
        problems.append(
            f"quantity*cost_per_unit={p.quantity * p.cost_per_unit} != cost_total={p.cost_total}"
        )

    # Kurswert - Einstandswert ≈ Gewinn
    if not _approx(p.market_value - p.cost_total, p.gain_abs):
        problems.append(
            f"market_value-cost_total={p.market_value - p.cost_total} != gain_abs={p.gain_abs}"
        )

    if problems:
        print("WARN: Plausibilitätsfehler:", file=sys.stderr)
        for x in problems:
            print(f"  - {x}", file=sys.stderr)


# --- CLI --------------------------------------------------------------------


def _json_default(o):
    if isinstance(o, Decimal):
        return str(o)
    if isinstance(o, (date, datetime)):
        return o.isoformat()
    raise TypeError(type(o))


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: parse_ing_bestand.py <pdf>", file=sys.stderr)
        return 2
    snap = parse_bestandsdetails(sys.argv[1])
    print(json.dumps(asdict(snap), default=_json_default, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
