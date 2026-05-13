"""
Spike: Parser für ING-DiBa "Wertpapierabrechnung" (Kauf/Verkauf).

Quelldokument für die Rekonstruktion des Depots — jede solche Abrechnung
ist eine einzelne Transaktion. Layout-Anker: feste Labels in der linken
Spalte ("Ordernummer", "ISIN (WKN)", "Nominale", "Kurs", ...).
"""

from __future__ import annotations

import json
import re
import sys
from dataclasses import dataclass, asdict, field
from datetime import date, datetime
from decimal import Decimal

import pdfplumber


# --- Helfer (deutsche Formate) ----------------------------------------------


def parse_decimal(s: str) -> Decimal:
    """'1.267,10' / '- 7,87' / '+27,05' -> Decimal."""
    s = s.strip().replace(" ", "").replace(".", "").replace(",", ".")
    return Decimal(s)


def parse_date(s: str) -> date:
    return datetime.strptime(s.strip(), "%d.%m.%Y").date()


def parse_execution_date(s: str) -> date:
    """'07.04.2026 um 17:55:06 Uhr' oder '15.04.2026' -> date."""
    m = re.match(r"^(\d{2}\.\d{2}\.\d{4})", s.strip())
    if not m:
        raise ValueError(f"Date expected: {s!r}")
    return parse_date(m.group(1))


def split_camel(s: str) -> str:
    """'BernhardHaumacher' -> 'Bernhard Haumacher'."""
    return re.sub(r"(?<=[a-zäöüß])(?=[A-ZÄÖÜ])", " ", s)


# --- Datenmodell ------------------------------------------------------------


@dataclass
class SecuritiesSettlement:
    """Wertpapierabrechnung (Kauf/Verkauf einer Position)."""

    document_date: date  # "Datum" im Briefkopf — Ausstellungsdatum
    order_type: str  # z.B. "Kauf aus Sparplan", "Kauf", "Verkauf"
    order_number: str
    isin: str
    wkn: str
    security_name: str  # Wertpapierbezeichnung (alle Zeilen zusammengefügt)
    quantity: Decimal  # Nominale
    quantity_unit: str  # i.d.R. "Stück", bei Anleihen "EUR" o.ä.
    price: Decimal
    price_currency: str
    trading_venue: str  # Handelsplatz
    execution_date: date  # Ausführungstag
    gross_value: Decimal  # Kurswert
    net_total: Decimal  # "Endbetrag zu Ihren Lasten / Gunsten"
    net_direction: str  # "Lasten" (Kauf) oder "Gunsten" (Verkauf)
    settlement_iban: str
    value_date: date  # Valuta
    depot_id: str
    depot_holders: list[str]
    adjustments: list[tuple[str, Decimal]] = field(default_factory=list)
    # Frei-Text-Hinweise am Fuß ("Der reguläre Ausgabeaufschlag ..."), unstrukturiert.
    notes: list[str] = field(default_factory=list)


# --- Parser -----------------------------------------------------------------


# Bekannte Labels im Abrechnungs-Block. Reihenfolge ist im PDF stabil, aber
# der Parser sucht per Label (robust gegen Umsortierungen).
# Werte, die nicht hier stehen, gehören als Fortsetzung zum vorherigen Feld.
_KNOWN_LABELS: tuple[str, ...] = (
    "Ordernummer",
    "ISIN (WKN)",
    "Wertpapierbezeichnung",
    "Nominale",
    "Kurs",
    "Handelsplatz",
    # Zwei Varianten: nur Datum ("Ausführungstag") oder Datum+Zeit
    # ("Ausführungstag / -zeit ... um HH:MM:SS Uhr").
    "Ausführungstag / -zeit",
    "Ausführungstag",
    "Kurswert",
    "Rabatt",
    "Provision",
    "Courtage",
    "Zwischensumme",
    "Endbetrag zu Ihren Lasten",
    "Endbetrag zu Ihren Gunsten",
    "Abrechnungs-IBAN",
    "Valuta",
)

# Werte aus Briefkopf rechts oben.
_HEADER_LABELS: tuple[str, ...] = (
    "Depotinhaber:",
    "Direkt-Depot Nr.:",
    "Datum:",
    "Seite:",
)

# Adjustments-Labels zwischen Kurswert und Endbetrag (alles, was Kurswert -> Endbetrag transformiert).
_ADJUSTMENT_LABELS: tuple[str, ...] = ("Rabatt", "Zwischensumme", "Provision", "Courtage")


def _strip_label(line: str, label: str) -> str:
    return line[len(label):].strip()


def _parse_money(s: str) -> tuple[Decimal, str]:
    """'EUR 87,67325' -> (Decimal('87.67325'), 'EUR'); 'EUR - 7,87' -> (Decimal('-7.87'), 'EUR')."""
    m = re.match(r"^([A-Z]{3})\s+([+\-]?\s*[\d.,]+)$", s.strip())
    if not m:
        raise ValueError(f"Money expected: {s!r}")
    return parse_decimal(m.group(2)), m.group(1)


def _parse_quantity(s: str) -> tuple[Decimal, str]:
    """'Stück 1,80072' -> (Decimal('1.80072'), 'Stück')."""
    m = re.match(r"^(\S+)\s+([\d.,]+)$", s.strip())
    if not m:
        raise ValueError(f"Quantity expected: {s!r}")
    return parse_decimal(m.group(2)), m.group(1)


def _collect_fields(lines: list[str], start: int, end: int) -> dict[str, list[str]]:
    """Sammle Label -> Value(s). Fortsetzungszeilen ohne Label gehören zum letzten Label."""
    fields: dict[str, list[str]] = {}
    current: str | None = None
    # Längstes Label zuerst testen, sonst matcht "Kurs" auch "Kurswert".
    labels_by_len = sorted(_KNOWN_LABELS, key=len, reverse=True)
    for ln in lines[start:end]:
        label = next((lab for lab in labels_by_len if ln.startswith(lab)), None)
        if label is not None:
            fields.setdefault(label, []).append(_strip_label(ln, label))
            current = label
        elif current is not None:
            fields[current].append(ln)
    return fields


def _find_line(lines: list[str], needle: str, start: int = 0) -> int:
    for i in range(start, len(lines)):
        if needle in lines[i]:
            return i
    raise ValueError(f"Marker not found: {needle!r}")


def parse_wertpapierabrechnung(pdf_path: str) -> SecuritiesSettlement:
    with pdfplumber.open(pdf_path) as pdf:
        text = "\n".join(p.extract_text() for p in pdf.pages)
    lines = [ln.rstrip() for ln in text.splitlines() if ln.strip()]

    # --- Briefkopf: Depotinhaber, Depot-Nr., Datum ---------------------------
    holders: list[str] = []
    depot_id = ""
    document_date: date | None = None

    i = _find_line(lines, "Depotinhaber:")
    # Erste Zeile: "Depotinhaber: BernhardHaumacher"
    first_holder = _strip_label(lines[i].strip(), "Depotinhaber:")
    holders.append(split_camel(first_holder))
    # Folgezeilen (Co-Inhaber) bis nächstes Label
    j = i + 1
    while j < len(lines) and not any(lines[j].startswith(lab) for lab in _HEADER_LABELS):
        # Solange wir noch im Header-Block sind: Folgezeile ist Co-Inhaber.
        # Heuristik: rein alphabetisch (Umlaute erlaubt).
        if re.match(r"^[A-Za-zÄÖÜäöüß\-]+$", lines[j].strip()):
            holders.append(split_camel(lines[j].strip()))
            j += 1
        else:
            break

    depot_line_idx = _find_line(lines, "Direkt-Depot Nr.:", i)
    depot_id = _strip_label(lines[depot_line_idx], "Direkt-Depot Nr.:")

    date_line_idx = _find_line(lines, "Datum:", i)
    document_date = parse_date(_strip_label(lines[date_line_idx], "Datum:"))

    # --- Dokumenttyp-Block ---------------------------------------------------
    wpa_idx = _find_line(lines, "Wertpapierabrechnung")
    # "Wertpapierabrechnung Kauf aus Sparplan" — Suffix ist der Order-Typ
    order_type = _strip_label(lines[wpa_idx], "Wertpapierabrechnung")

    # --- Felder-Block --------------------------------------------------------
    # Ende des Felder-Blocks: nach "Valuta" kommen Frei-Text-Hinweise.
    valuta_idx = _find_line(lines, "Valuta", wpa_idx)
    fields = _collect_fields(lines, wpa_idx + 1, valuta_idx + 1)

    order_number = fields["Ordernummer"][0]

    m = re.match(r"^(\S+)\s+\((\S+)\)$", fields["ISIN (WKN)"][0])
    if not m:
        raise ValueError(f"Unexpected ISIN (WKN) line: {fields['ISIN (WKN)'][0]!r}")
    isin, wkn = m.group(1), m.group(2)

    security_name = " ".join(fields["Wertpapierbezeichnung"]).strip()

    quantity, quantity_unit = _parse_quantity(fields["Nominale"][0])
    price, price_currency = _parse_money(fields["Kurs"][0])
    trading_venue = fields["Handelsplatz"][0]
    exec_field = fields.get("Ausführungstag / -zeit") or fields["Ausführungstag"]
    execution_date = parse_execution_date(exec_field[0])
    gross_value, _ = _parse_money(fields["Kurswert"][0])

    # Adjustments: alles zwischen Kurswert und Endbetrag (Rabatt, Zwischensumme, ...).
    adjustments: list[tuple[str, Decimal]] = []
    for lab in _ADJUSTMENT_LABELS:
        if lab in fields:
            val, _ = _parse_money(fields[lab][0])
            adjustments.append((lab, val))

    if "Endbetrag zu Ihren Lasten" in fields:
        net_total, _ = _parse_money(fields["Endbetrag zu Ihren Lasten"][0])
        net_direction = "Lasten"
    elif "Endbetrag zu Ihren Gunsten" in fields:
        net_total, _ = _parse_money(fields["Endbetrag zu Ihren Gunsten"][0])
        net_direction = "Gunsten"
    else:
        raise ValueError("Kein Endbetrag gefunden")

    settlement_iban = fields["Abrechnungs-IBAN"][0]
    value_date = parse_date(fields["Valuta"][0])

    # --- Frei-Text-Hinweise nach Valuta -------------------------------------
    notes: list[str] = []
    for ln in lines[valuta_idx + 1:]:
        # Briefkopf-Fußzeilen / Adressblock / ING-Footer ausblenden.
        if ln.startswith("ING-DiBa AG") or ln.startswith("Bei Fragen"):
            break
        if re.search(r"\d{5}\s", ln):  # PLZ-Zeile der Empfänger-Adresse
            break
        notes.append(ln)

    settlement = SecuritiesSettlement(
        document_date=document_date,
        order_type=order_type,
        order_number=order_number,
        isin=isin,
        wkn=wkn,
        security_name=security_name,
        quantity=quantity,
        quantity_unit=quantity_unit,
        price=price,
        price_currency=price_currency,
        trading_venue=trading_venue,
        execution_date=execution_date,
        gross_value=gross_value,
        net_total=net_total,
        net_direction=net_direction,
        settlement_iban=settlement_iban,
        value_date=value_date,
        depot_id=depot_id,
        depot_holders=holders,
        adjustments=adjustments,
        notes=notes,
    )
    _validate(settlement)
    return settlement


# --- Plausibilitätschecks ---------------------------------------------------


def _approx(a: Decimal, b: Decimal, tol: Decimal = Decimal("0.01")) -> bool:
    return abs(a - b) <= tol


def _validate(s: SecuritiesSettlement) -> None:
    problems: list[str] = []

    # 1) Kurs × Nominale ≈ Kurswert
    # (Nominale ist Stückzahl oder bei Anleihen Nominalbetrag → Modell ist dasselbe.)
    expected_gross = (s.quantity * s.price).quantize(Decimal("0.01"))
    if not _approx(expected_gross, s.gross_value):
        problems.append(
            f"quantity*price={expected_gross} != gross_value={s.gross_value}"
        )

    # 2) Kurswert + Σ Adjustments = Endbetrag.
    # ("Zwischensumme" ist eine Zwischen-Anzeige, kein Adjustment — rausnehmen.)
    adj_sum = sum(
        (val for lab, val in s.adjustments if lab != "Zwischensumme"),
        start=Decimal("0"),
    )
    expected_net = s.gross_value + adj_sum
    if not _approx(expected_net, s.net_total):
        problems.append(
            f"gross+adjustments={expected_net} != net_total={s.net_total}"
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
        print("usage: parse_ing_kauf.py <pdf>", file=sys.stderr)
        return 2
    s = parse_wertpapierabrechnung(sys.argv[1])
    print(json.dumps(asdict(s), default=_json_default, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
