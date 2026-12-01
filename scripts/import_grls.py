import csv
import json
import os
import re
import sys
import urllib.request
from pathlib import Path

UNIT_PATTERNS = [
    (r"таблет", "таб."),
    (r"капсул", "капс."),
    (r"пакет|саше|порошок", "пак."),
    (r"раствор|сироп|суспенз|капли|спрей", "мл"),
]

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
    out = []
    for code in found:
        if len(code) == 14 and code.startswith("0"):
            out.append(code[1:])
        out.append(code)
    seen = set()
    res = []
    for c in out:
        if c not in seen:
            seen.add(c)
            res.append(c)
    return res

def pick_column(row: dict, candidates: list[str]) -> str:
    for key in row.keys():
        low = key.lower().strip()
        for c in candidates:
            if c in low:
                return (row[key] or "").strip()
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
    with urllib.request.urlopen(req, timeout=30) as resp:
        if resp.status not in (200, 201, 204):
            raise RuntimeError(f"Supabase HTTP {resp.status}")

def main():
    if len(sys.argv) < 2:
        print("Использование: python import_grls.py <путь_к_grls.csv>")
        sys.exit(1)

    csv_path = Path(sys.argv[1])
    if not csv_path.exists():
        print(f"Файл не найден: {csv_path}")
        sys.exit(1)

    supabase_url = os.environ.get("SUPABASE_URL", "").strip()
    service_key = os.environ.get("SUPABASE_SERVICE_ROLE_KEY", "").strip()
    if not supabase_url or not service_key:
        print("Задай переменные окружения SUPABASE_URL и SUPABASE_SERVICE_ROLE_KEY")
        sys.exit(1)

    raw_text = csv_path.read_text(encoding="utf-8-sig", errors="replace")
    delimiter = ";" if raw_text.count(";") >= raw_text.count(",") else ","
    reader = csv.DictReader(io.StringIO(raw_text), delimiter=delimiter)

    dedup: dict[str, dict] = {}
    for row in reader:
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

    batch_size = 500
    for i in range(0, len(records), batch_size):
        chunk = records[i : i + batch_size]
        upload_batch(supabase_url, service_key, chunk)
        print(f"Загружено {min(i + batch_size, len(records))} / {len(records)}")

    print("Импорт ГРЛС завершён.")

if __name__ == "__main__":
    import io
    main()
