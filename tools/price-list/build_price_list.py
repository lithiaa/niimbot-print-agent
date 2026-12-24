"""Builds one normalized price list CSV from the supplier price list files.

Usage:
    python tools/price-list/build_price_list.py --fuso Price_List_Update.xlsx \
        --mmksi MMKSI_All_New_Price_List_May_2026.xlsx --wtb PL_WTB_2604.pdf \
        --out tools/price-list/output/price_list_items.csv

Only the newest list of each line is used:
  * FUSO  - "Price_List_Update.xlsx", column "New PL 2026". It already contains the
            Jan 2026 dealer list and the Nov 2025 adjustment, so those files are not read.
  * MMKSI - "MMKSI All New Price List May 2026", effective 1 May 2026.
  * WTB   - "PL WTB 2604" PDF, effective 1 April 2026 (needs xpdf/poppler `pdftotext`).

Needs only the Python standard library (plus `pdftotext` for the PDF).
"""
import argparse
import csv
import os
import re
import subprocess
import sys
import tempfile
import zipfile
import xml.etree.ElementTree as ET

NS = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main",
      "r": "http://schemas.openxmlformats.org/officeDocument/2006/relationships"}

SOURCES = {
    "FUSO_2026": {"name": "Fuso (KTB) Price List 2026", "brand": "Mitsubishi Fuso", "effective_date": "2026-01-01"},
    "MMKSI_2026_05": {"name": "MMKSI Price List Mei 2026", "brand": "Mitsubishi Motors", "effective_date": "2026-05-01"},
    "WTB_2026_04": {"name": "WTB Price List April 2026", "brand": "WTB", "effective_date": "2026-04-01"},
}
COLUMNS = ["source_code", "part_no", "part_name", "model", "alt_part_no", "price", "previous_price"]


def column_index(ref):
    n = 0
    for ch in re.match(r"[A-Z]+", ref).group(0):
        n = n * 26 + ord(ch) - 64
    return n - 1


def read_sheet(path, sheet_name):
    """Returns the rows of one sheet as lists of strings, skipping empty rows."""
    z = zipfile.ZipFile(path)
    shared = []
    if "xl/sharedStrings.xml" in z.namelist():
        for si in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", NS):
            shared.append("".join(t.text or "" for t in si.iter("{%s}t" % NS["m"])))
    workbook = ET.fromstring(z.read("xl/workbook.xml"))
    rels = {r.get("Id"): r.get("Target") for r in ET.fromstring(z.read("xl/_rels/workbook.xml.rels"))}
    for sheet in workbook.find("m:sheets", NS):
        if sheet.get("name") != sheet_name:
            continue
        target = rels[sheet.get("{%s}id" % NS["r"])].lstrip("/")
        target = target if target.startswith("xl/") else "xl/" + target
        rows = []
        for row in ET.fromstring(z.read(target)).iter("{%s}row" % NS["m"]):
            values = {}
            for cell in row.findall("m:c", NS):
                kind, value = cell.get("t"), cell.find("m:v", NS)
                if kind == "s" and value is not None:
                    text = shared[int(value.text)]
                elif kind == "inlineStr":
                    text = "".join(t.text or "" for t in cell.iter("{%s}t" % NS["m"]))
                else:
                    text = value.text if value is not None else ""
                values[column_index(cell.get("r"))] = (text or "").strip()
            if any(values.values()):
                rows.append([values.get(i, "") for i in range(max(values) + 1)])
        return rows
    raise SystemExit(f"Sheet {sheet_name!r} tidak ada di {path}")


def cell(row, index):
    return row[index].strip() if index < len(row) else ""


def clean_name(text):
    text = re.sub(r"\s+", " ", text.strip())
    if len(text) >= 2 and text[0] == text[-1] == '"':
        text = text[1:-1].strip()
    return text


def clean_part(text):
    return re.sub(r"\s+", "", text.strip()).upper()


def rupiah(text):
    """Parses '1,234,000', '1234000' or '1555200.0' into whole rupiah; None when blank or invalid."""
    text = text.strip().replace(",", "")
    if not text:
        return None
    try:
        value = round(float(text))
    except ValueError:
        return None
    return value if value > 0 else None


def expect_header(row, expected, path):
    lowered = [c.lower() for c in row]
    for index, name in expected.items():
        if index >= len(lowered) or not lowered[index].startswith(name):
            raise SystemExit(f"Header {path} tidak sesuai: kolom {index} = {row[index] if index < len(row) else ''!r}, harusnya {name!r}")


def read_fuso(path, problems):
    rows = read_sheet(path, "prtnw")
    expect_header(rows[0], {0: "part nomor", 1: "part name", 2: "part nomor 2", 3: "model",
                            5: "new retail price jun 25", 7: "new pl 2026"}, path)
    for row in rows[1:]:
        part = clean_part(cell(row, 0))
        if not part:
            continue
        price = rupiah(cell(row, 7))
        if price is None:
            problems.append(f"FUSO_2026 {part}: tidak ada harga New PL 2026, dilewati")
            continue
        yield {"source_code": "FUSO_2026", "part_no": part, "part_name": clean_name(cell(row, 1)),
               "model": cell(row, 3), "alt_part_no": clean_part(cell(row, 2)),
               "price": price, "previous_price": rupiah(cell(row, 5))}


def read_mmksi(path, problems):
    rows = read_sheet(path, "Sheet1")
    expect_header(rows[0], {0: "part number", 1: "part name", 2: "new retail price", 3: "current retail price"}, path)
    for row in rows[1:]:
        part = clean_part(cell(row, 0))
        if not part:
            continue
        price = rupiah(cell(row, 2))
        if price is None:
            problems.append(f"MMKSI_2026_05 {part}: tidak ada harga baru, dilewati")
            continue
        yield {"source_code": "MMKSI_2026_05", "part_no": part, "part_name": clean_name(cell(row, 1)),
               "model": "", "alt_part_no": "", "price": price, "previous_price": rupiah(cell(row, 3))}


# A WTB record ends with: MODEL OLD_PRICE NEW_PRICE CHANGE%
WTB_TAIL = re.compile(r"^(?P<body>.*?)\s+(?P<model>\S+)\s+(?P<old>[\d,]+)\s+(?P<new>[\d,]+)\s+(?P<pct>-?[\d.]+%)$")
WTB_START = re.compile(r"^(?P<no>\d+)\s+(?P<part>[0-9A-Z][0-9A-Z\-]{4,})\b\s*(?P<rest>.*)$")


def read_wtb(path, problems):
    with tempfile.TemporaryDirectory() as tmp:
        text_path = os.path.join(tmp, "wtb.txt")
        subprocess.run(["pdftotext", "-raw", path, text_path], check=True)
        with open(text_path, encoding="utf-8", errors="replace") as handle:
            lines = [line.strip() for line in handle]
    records, current = [], None
    for line in lines:
        start = WTB_START.match(line)
        if start and (current is None or WTB_TAIL.match(current)):
            if current is not None:
                records.append(current)
            current = line
        elif current is not None and line and not line.startswith(("No Part", "Retail Price", "Old", "New (", "26)", "+/-")):
            current += " " + line
    if current is not None:
        records.append(current)

    expected_no = 1
    for record in records:
        start = WTB_START.match(record)
        number = int(start.group("no"))
        if number != expected_no:
            problems.append(f"WTB_2026_04: nomor urut loncat dari {expected_no} ke {number}")
        expected_no = number + 1
        tail = WTB_TAIL.match(start.group("rest"))
        if not tail:
            problems.append(f"WTB_2026_04 no {number} {start.group('part')}: format tidak terbaca, dilewati ({record[:90]})")
            continue
        price = rupiah(tail.group("new"))
        if price is None:
            problems.append(f"WTB_2026_04 {start.group('part')}: tidak ada harga baru, dilewati")
            continue
        yield {"source_code": "WTB_2026_04", "part_no": clean_part(start.group("part")),
               "part_name": clean_name(tail.group("body")), "model": tail.group("model"), "alt_part_no": "",
               "price": price, "previous_price": rupiah(tail.group("old"))}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--fuso", required=True)
    parser.add_argument("--mmksi", required=True)
    parser.add_argument("--wtb", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args()

    problems, items, seen = [], [], set()
    for reader, path in ((read_fuso, args.fuso), (read_mmksi, args.mmksi), (read_wtb, args.wtb)):
        for item in reader(path, problems):
            key = (item["source_code"], item["part_no"])
            if key in seen:
                problems.append(f"{key[0]} {key[1]}: nomor part ganda, baris berikutnya dilewati")
                continue
            seen.add(key)
            items.append(item)

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=COLUMNS)
        writer.writeheader()
        for item in items:
            writer.writerow({k: ("" if item[k] is None else item[k]) for k in COLUMNS})
    sources_path = os.path.join(os.path.dirname(os.path.abspath(args.out)), "price_list_sources.csv")
    with open(sources_path, "w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(["code", "name", "brand", "effective_date", "item_count"])
        for code, meta in SOURCES.items():
            writer.writerow([code, meta["name"], meta["brand"], meta["effective_date"],
                             sum(1 for i in items if i["source_code"] == code)])

    for code in SOURCES:
        print(f"{code}: {sum(1 for i in items if i['source_code'] == code)} item")
    print(f"Total: {len(items)} item -> {args.out}")
    for problem in problems:
        print("CATATAN:", problem, file=sys.stderr)


if __name__ == "__main__":
    main()
