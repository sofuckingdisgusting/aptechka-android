import csv
import io
import json
import os
import re
import sys
import urllib.error
import urllib.request
import zipfile
import xml.etree.ElementTree as ET
from pathlib import Path

UNIT_PATTERNS = [
    (r"таблет", "таб."),
    (r"капсул", "капс."),
    (r"пакет|саше|порошок", "пак."),
    (r"раствор|сироп|суспенз|капли|спрей", "мл"),
]

HEADER_KEYWORDS = ("торговое наименование", "наименование", "мнн", "штрихкод", "gtin", "ean")


def infer_unit(dosage_form: str) -> str:
    low = (dosage_form or "").lower()
    for pat, unit in UNIT_PATTERNS:
        if re.search(pat, low):
            return unit
    return "шт."


def extract_pack_quantity(form_and_pack: str):
    m = re.search(r"(?:№|N)\s*(\d{1,4})\b", form_and_pack or "", flags=re.IGNORECASE)
    if not m:
        m = re.search(r"\b(\d{1,4})\s*(?:шт|таб|капс|пак|амп|фл)\b", form_and_pack or "", flags=re.IGNORECASE)
    if m:
        val = int(m.group(1))
        if 1 <= val <= 1000:
            return val
    return None


def normalize_barcodes(raw_cell: str) -> list[str]:
    found = re.findall(r"\d{8,14}", raw_cell or "")
    out: list[str] = []
    for code in found:
        if len(code) == 14 and code.startswith("0"):
            out.append(code[1:])  # 13-значный EAN-13 без ведущего нуля GTIN
        out.append(code)
    seen: set[str] = set()
    res: list[str] = []
    for c in out:
        if c not in seen:
            seen.add(c)
            res.append(c)
    return res


def read_xlsx_rows(xlsx_path: Path) -> list[list[str]]:
    ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
    with zipfile.ZipFile(xlsx_path, "r") as zf:
        shared: list[str] = []
        if "xl/sharedStrings.xml" in zf.namelist():
            root = ET.fromstring(zf.read("xl/sharedStrings.xml"))
            for si in root.findall("m:si", ns):
                parts = [t.text or "" for t in si.findall(".//m:t", ns)]
                shared.append("".join(parts))

        sheet_names = sorted(
            n for n in zf.namelist()
            if n.startswith("xl/worksheets/sheet") and n.endswith(".xml")
        )
        if not sheet_names:
            return []

        all_rows: list[list[str]] = []
        root = ET.fromstring(zf.read(sheet_names[0]))
        for row_el in root.findall(".//m:sheetData/m:row", ns):
            row_cells: dict[int, str] = {}
            for c_el in row_el.findall("m:c", ns):
                ref = c_el.attrib.get("r", "")
                col_letters = "".join(ch for ch in ref if ch.isalpha())
                col_idx = 0
                for ch in col_letters:
                    col_idx = col_idx * 26 + (ord(ch.upper()) - ord("A") + 1)
                col_idx = max(0, col_idx - 1)

                cell_type = c_el.attrib.get("t", "")
                val_text = ""
                if cell_type == "inlineStr":
                    val_text = "".join(t.text or "" for t in c_el.findall(".//m:t", ns))
                else:
                    v_el = c_el.find("m:v", ns)
                    if v_el is not None and v_el.text is not None:
                        if cell_type == "s":
                            idx = int(v_el.text)
                            val_text = shared[idx] if 0 <= idx < len(shared) else ""
                        else:
                            val_text = v_el.text
                row_cells[col_idx] = val_text.strip()

            if row_cells:
                max_col = max(row_cells.keys())
                all_rows.append([row_cells.get(i, "") for i in range(max_col + 1)])
        return all_rows


def read_csv_rows(csv_path: Path) -> list[list[str]]:
    raw_bytes = csv_path.read_bytes()
    for enc in ("utf-8-sig", "cp1251", "utf-8"):
        try:
            text = raw_bytes.decode(enc)
            break
        except UnicodeDecodeError:
            continue
    else:
        text = raw_bytes.decode("utf-8", errors="replace")

    delimiter = ";" if text.count(";") >= text.count(",") else ","
    return list(csv.reader(io.StringIO(text), delimiter=delimiter))


def rows_to_dicts(rows: list[list[str]]) -> list[dict[str, str]]:
    header_idx = None
    for idx, row in enumerate(rows[:25]):
        joined = " ".join(cell.lower() for cell in row)
        matches = sum(1 for kw in HEADER_KEYWORDS if kw in joined)
        if matches >= 2:
            header_idx = idx
            break

    if header_idx is None:
        raise RuntimeError("Не найдена строка заголовков таблицы (ожидались колонки Наименование / МНН / Штрихкод)")

    headers = [h.strip() for h in rows[header_idx]]
    dicts: list[dict[str, str]] = []
    for row in rows[header_idx + 1:]:
        if not any(cell.strip() for cell in row):
            continue
        item: dict[str, str] = {}
        for col_i, h in enumerate(headers):
            if h:
                item[h] = row[col_i].strip() if col_i < len(row) else ""
        dicts.append(item)
    return dicts


def pick_column(row: dict[str, str], candidates: list[str]) -> str:
    for key, val in row.items():
        low = key.lower().strip()
        for c in candidates:
            if c in low and val:
                return val.strip()
    return ""


def upload_batch(supabase_url: str, service_key: str, batch: list[dict]):
    url = f"{supabase_url.rstrip('/')}/rest/v1/medicine_cache"
    data = json.dumps(batch, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={
            "apikey": service_key,
            "Authorization": f"Bearer {service_key}",
            "Content-Type": "application/json; charset=utf-8",
            "Prefer": "resolution=merge-duplicates",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            if resp.status not in (200, 201, 204):
                raise RuntimeError(f"Supabase HTTP {resp.status}")
    except urllib.error.HTTPError as e:
        err_body = e.read().decode("utf-8", errors="replace")
        raise RuntimeError(f"Supabase HTTP {e.code}: {err_body[:300]}") from e


def main():
    if len(sys.argv) < 2:
        print("Использование: python import_grls.py <путь_к_grls.xlsx_или_csv>")
        sys.exit(1)

    input_path = Path(sys.argv[1])
    if not input_path.exists():
        print(f"Файл не найден: {input_path}")
        sys.exit(1)

    supabase_url = os.environ.get("SUPABASE_URL", "").strip()
    service_key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "").strip()
    if not supabase_url or not service_key:
        print("Задай переменные окружения SUPABASE_URL и SUPABASE_SERVICE_ROLE_KEY")
        sys.exit(1)

    print(f"Читаю файл {input_path.name}...")
    if input_path.suffix.lower() == ".xlsx":
        raw_rows = read_xlsx_rows(input_path)
    else:
        raw_rows = read_csv_rows(input_path)

    dict_rows = rows_to_dicts(raw_rows)
    dedup: dict[str, dict] = {}

    for row in dict_rows:
        trade_name = pick_column(row, ["торговое наименование", "наименование", "name"])
        inn = pick_column(row, ["мнн", "действующее", "inn"])
        form = pick_column(row, ["лекарственная форма", "форма", "form"])
        dose = pick_column(row, ["дозировка", "dose"])
        pack = pick_column(row, ["упаковка", "pack"])
        raw_codes = pick_column(row, ["штрихкод", "gtin", "ean", "barcode"])

        if not trade_name or not raw_codes:
            continue

        codes = normalize_barcodes(raw_codes)
        if not codes:
            continue

        full_name = f"{trade_name} {dose}".strip() if dose and dose.lower() not in trade_name.lower() else trade_name
        unit = infer_unit(form)
        qty = extract_pack_quantity(f"{form} {pack}")
        note = f"{form} ({dose})".strip(" ()")

        for bc in codes:
            dedup[bc] = {
                "barcode": bc,
                "name": full_name[:220],
                "active_substance": inn[:220],
                "dosage_note": note[:300],
                "quantity": qty,
                "unit": unit,
                "tags": [],
                "source": "grls",
            }

    records = list(dedup.values())
    print(f"Подготовлено уникальных штрихкодов из ГРЛС: {len(records)}")
    if not records:
        print("В файле не найдено строк со штрихкодами. Проверь, что в выгрузке есть колонка со штрихкодом / GTIN.")
        sys.exit(1)

    batch_size = 500
    for i in range(0, len(records), batch_size):
        chunk = records[i : i + batch_size]
        upload_batch(supabase_url, service_key, chunk)
        print(f"Загружено {min(i + batch_size, len(records))} / {len(records)}")

    print("Импорт ГРЛС успешно завершён.")


if __name__ == "__main__":
    main()
