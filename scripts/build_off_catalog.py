#!/usr/bin/env python3
"""
Baut einen lokalen Lebensmittel-Katalog aus OpenFoodFacts (ODbL 1.0).

Zwei Quellen (in dieser Reihenfolge):
  1) REST-API, paginiert pro Land  – schnell, ~MB statt 13 GB
  2) Optionaler JSONL-Dump         – --input oder --dump-url

Der volle Dump (static.openfoodfacts.org, ~13 GB) ist auf CI oft zu langsam
oder 503. Deshalb ist API der Standardweg.

Nutzung:
    python3 scripts/build_off_catalog.py --countries switzerland --out app/src/main/assets/off_catalog.jsonl.gz
    python3 scripts/build_off_catalog.py --countries switzerland,germany --max 40000 --out ...
    python3 scripts/build_off_catalog.py --input lokal.jsonl.gz --out ...

Ausgabe: JSON Lines (gzip), Schema wie yazio_foods.json.
"""
from __future__ import annotations

from pathlib import Path

import argparse
import gzip
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

DUMP_URL = "https://static.openfoodfacts.org/data/openfoodfacts-products.jsonl.gz"
USER_AGENT = "NutriSnap-Android/1.0 (github.com/sondereggerseverin/NutriSnap; food catalog build)"
COUNTRY_TAGS = {
    "switzerland": "en:switzerland",
    "germany": "en:germany",
    "austria": "en:austria",
}

# Generische DACH-Staples, die in OFF-API-Top-Scans oft fehlen (Komposita, Schweizer Namen).
# Werden immer vor API-Treffer gemerged, damit lokale Suche sie zuverlässig findet.
STAPLES = [
    {"name": "Leinsamenbrot", "brand": None, "barcode": None, "caloriesPer100g": 220, "proteinPer100g": 10, "carbsPer100g": 28, "fatPer100g": 8, "fiberPer100g": 9, "sugarPer100g": 1.5, "saltPer100g": 1.1, "category": "bread", "imageUrl": None},
    {"name": "Leinsamen-Brot", "brand": None, "barcode": None, "caloriesPer100g": 220, "proteinPer100g": 10, "carbsPer100g": 28, "fatPer100g": 8, "fiberPer100g": 9, "sugarPer100g": 1.5, "saltPer100g": 1.1, "category": "bread", "imageUrl": None},
    {"name": "Vollkornbrot", "brand": None, "barcode": None, "caloriesPer100g": 220, "proteinPer100g": 8, "carbsPer100g": 38, "fatPer100g": 3.5, "fiberPer100g": 7, "sugarPer100g": 2, "saltPer100g": 1.2, "category": "bread", "imageUrl": None},
    {"name": "Dinkelbrot", "brand": None, "barcode": None, "caloriesPer100g": 230, "proteinPer100g": 9, "carbsPer100g": 40, "fatPer100g": 3, "fiberPer100g": 5, "sugarPer100g": 2, "saltPer100g": 1.1, "category": "bread", "imageUrl": None},
    {"name": "Proteinbrot", "brand": None, "barcode": None, "caloriesPer100g": 240, "proteinPer100g": 22, "carbsPer100g": 8, "fatPer100g": 12, "fiberPer100g": 10, "sugarPer100g": 1, "saltPer100g": 1.3, "category": "bread", "imageUrl": None},
    {"name": "Vollkornbrötchen", "brand": None, "barcode": None, "caloriesPer100g": 250, "proteinPer100g": 9, "carbsPer100g": 45, "fatPer100g": 3.5, "fiberPer100g": 6, "sugarPer100g": 3, "saltPer100g": 1.2, "category": "bread", "imageUrl": None},
    {"name": "Chiasamen", "brand": None, "barcode": None, "caloriesPer100g": 444, "proteinPer100g": 20, "carbsPer100g": 5, "fatPer100g": 31, "fiberPer100g": 34, "sugarPer100g": 0, "saltPer100g": 0, "category": "seeds", "imageUrl": None},
    {"name": "Leinsamen", "brand": None, "barcode": None, "caloriesPer100g": 534, "proteinPer100g": 18, "carbsPer100g": 2, "fatPer100g": 42, "fiberPer100g": 27, "sugarPer100g": 1.5, "saltPer100g": 0.1, "category": "seeds", "imageUrl": None},
    {"name": "Walnüsse", "brand": None, "barcode": None, "caloriesPer100g": 654, "proteinPer100g": 15, "carbsPer100g": 7, "fatPer100g": 65, "fiberPer100g": 6, "sugarPer100g": 2.5, "saltPer100g": 0, "category": "nuts", "imageUrl": None},
    {"name": "Mandeln", "brand": None, "barcode": None, "caloriesPer100g": 579, "proteinPer100g": 21, "carbsPer100g": 9, "fatPer100g": 50, "fiberPer100g": 12, "sugarPer100g": 4, "saltPer100g": 0, "category": "nuts", "imageUrl": None},
    {"name": "Haferflocken", "brand": None, "barcode": None, "caloriesPer100g": 367, "proteinPer100g": 13, "carbsPer100g": 59, "fatPer100g": 7, "fiberPer100g": 10, "sugarPer100g": 1, "saltPer100g": 0.02, "category": "cereal", "imageUrl": None},
    {"name": "Magerquark", "brand": None, "barcode": None, "caloriesPer100g": 67, "proteinPer100g": 12, "carbsPer100g": 4, "fatPer100g": 0.3, "fiberPer100g": 0, "sugarPer100g": 4, "saltPer100g": 0.1, "category": "dairy", "imageUrl": None},
    {"name": "Hüttenkäse", "brand": None, "barcode": None, "caloriesPer100g": 98, "proteinPer100g": 12, "carbsPer100g": 3.5, "fatPer100g": 4, "fiberPer100g": 0, "sugarPer100g": 3.5, "saltPer100g": 0.8, "category": "dairy", "imageUrl": None},
    {"name": "Cottage Cheese", "brand": None, "barcode": None, "caloriesPer100g": 98, "proteinPer100g": 12, "carbsPer100g": 3.5, "fatPer100g": 4, "fiberPer100g": 0, "sugarPer100g": 3.5, "saltPer100g": 0.8, "category": "dairy", "imageUrl": None},
    {"name": "Skyr Natur", "brand": None, "barcode": None, "caloriesPer100g": 63, "proteinPer100g": 11, "carbsPer100g": 4, "fatPer100g": 0.2, "fiberPer100g": 0, "sugarPer100g": 4, "saltPer100g": 0.1, "category": "dairy", "imageUrl": None},
    {"name": "Pouletbrust", "brand": None, "barcode": None, "caloriesPer100g": 110, "proteinPer100g": 23, "carbsPer100g": 0, "fatPer100g": 1.5, "fiberPer100g": 0, "sugarPer100g": 0, "saltPer100g": 0.1, "category": "meat", "imageUrl": None},
    {"name": "Hähnchenbrust", "brand": None, "barcode": None, "caloriesPer100g": 110, "proteinPer100g": 23, "carbsPer100g": 0, "fatPer100g": 1.5, "fiberPer100g": 0, "sugarPer100g": 0, "saltPer100g": 0.1, "category": "meat", "imageUrl": None},
    {"name": "Pouletbrustfilet", "brand": None, "barcode": None, "caloriesPer100g": 110, "proteinPer100g": 23, "carbsPer100g": 0, "fatPer100g": 1.5, "fiberPer100g": 0, "sugarPer100g": 0, "saltPer100g": 0.1, "category": "meat", "imageUrl": None},
    {"name": "Rinderhackfleisch", "brand": None, "barcode": None, "caloriesPer100g": 200, "proteinPer100g": 20, "carbsPer100g": 0, "fatPer100g": 13, "fiberPer100g": 0, "sugarPer100g": 0, "saltPer100g": 0.15, "category": "meat", "imageUrl": None},
    {"name": "Karotte", "brand": None, "barcode": None, "caloriesPer100g": 41, "proteinPer100g": 1, "carbsPer100g": 7, "fatPer100g": 0.2, "fiberPer100g": 2.8, "sugarPer100g": 4.7, "saltPer100g": 0.07, "category": "vegetables", "imageUrl": None},
    {"name": "Rüebli", "brand": None, "barcode": None, "caloriesPer100g": 41, "proteinPer100g": 1, "carbsPer100g": 7, "fatPer100g": 0.2, "fiberPer100g": 2.8, "sugarPer100g": 4.7, "saltPer100g": 0.07, "category": "vegetables", "imageUrl": None},
    {"name": "Süßkartoffel", "brand": None, "barcode": None, "caloriesPer100g": 86, "proteinPer100g": 1.6, "carbsPer100g": 20, "fatPer100g": 0.1, "fiberPer100g": 3, "sugarPer100g": 4.2, "saltPer100g": 0.04, "category": "vegetables", "imageUrl": None},
    {"name": "Süßkartoffelpommes", "brand": None, "barcode": None, "caloriesPer100g": 180, "proteinPer100g": 2, "carbsPer100g": 28, "fatPer100g": 7, "fiberPer100g": 3.5, "sugarPer100g": 8, "saltPer100g": 0.5, "category": "vegetables", "imageUrl": None},
    {"name": "Banane", "brand": None, "barcode": None, "caloriesPer100g": 89, "proteinPer100g": 1.1, "carbsPer100g": 20, "fatPer100g": 0.3, "fiberPer100g": 2.6, "sugarPer100g": 12, "saltPer100g": 0, "category": "fruit", "imageUrl": None},
    {"name": "Apfel", "brand": None, "barcode": None, "caloriesPer100g": 52, "proteinPer100g": 0.3, "carbsPer100g": 11, "fatPer100g": 0.2, "fiberPer100g": 2.4, "sugarPer100g": 10, "saltPer100g": 0, "category": "fruit", "imageUrl": None},
    {"name": "Ei", "brand": None, "barcode": None, "caloriesPer100g": 155, "proteinPer100g": 13, "carbsPer100g": 1.1, "fatPer100g": 11, "fiberPer100g": 0, "sugarPer100g": 1.1, "saltPer100g": 0.3, "category": "eggs", "imageUrl": None},
    {"name": "Hühnerei", "brand": None, "barcode": None, "caloriesPer100g": 155, "proteinPer100g": 13, "carbsPer100g": 1.1, "fatPer100g": 11, "fiberPer100g": 0, "sugarPer100g": 1.1, "saltPer100g": 0.3, "category": "eggs", "imageUrl": None},
    {"name": "Herdöpfel", "brand": None, "barcode": None, "caloriesPer100g": 70, "proteinPer100g": 1.8, "carbsPer100g": 15, "fatPer100g": 0.1, "fiberPer100g": 1.5, "sugarPer100g": 0.8, "saltPer100g": 0.01, "category": "vegetables", "imageUrl": None},
    {"name": "Olivenöl", "brand": None, "barcode": None, "caloriesPer100g": 884, "proteinPer100g": 0, "carbsPer100g": 0, "fatPer100g": 100, "fiberPer100g": 0, "sugarPer100g": 0, "saltPer100g": 0, "category": "oils", "imageUrl": None},
    {"name": "Butter", "brand": None, "barcode": None, "caloriesPer100g": 717, "proteinPer100g": 0.7, "carbsPer100g": 0.1, "fatPer100g": 81, "fiberPer100g": 0, "sugarPer100g": 0.1, "saltPer100g": 0.02, "category": "dairy", "imageUrl": None},
]

PAGE_SIZE = 100
REQUEST_PAUSE_S = 0.35


def num(n: dict, *keys):
    for k in keys:
        v = n.get(k)
        if v is None or v == "":
            continue
        try:
            return float(v)
        except (TypeError, ValueError):
            continue
    return None


def parse_serving(raw: str | None) -> tuple[float, str]:
    """OFF serving_size Freitext → (Menge, Einheit), Default 100 g."""
    if not raw:
        return 100.0, "g"
    import re
    m = re.search(r"(\d+(?:[.,]\d+)?)\s*(g|ml|kg|l)\b", str(raw), re.I)
    if not m:
        return 100.0, "g"
    try:
        amount = float(m.group(1).replace(",", "."))
    except ValueError:
        return 100.0, "g"
    unit = m.group(2).lower()
    if amount <= 0 or amount > 5000:
        return 100.0, "g"
    return amount, unit


def map_product(p: dict) -> dict | None:
    name = (p.get("product_name_de") or p.get("product_name") or "").strip()
    if len(name) < 2:
        return None
    # OFF enthält viele GROSSGESCHRIEBENE Namen (Kassenbon-Stil) → lesbar machen
    if len(name) > 6 and name.isupper():
        name = " ".join(w.capitalize() for w in name.split(" "))
    n = p.get("nutriments") or {}
    kcal = num(n, "energy-kcal_100g")
    if kcal is None:
        kj = num(n, "energy_100g", "energy-kj_100g")
        kcal = kj / 4.184 if kj else None
    protein = num(n, "proteins_100g")
    carbs = num(n, "carbohydrates_100g")
    fat = num(n, "fat_100g")
    if kcal is None or kcal <= 0 or kcal > 900:
        return None
    if protein is None or carbs is None or fat is None:
        return None
    if protein > 100 or carbs > 100 or fat > 100 or protein + carbs + fat > 105:
        return None

    brand = (p.get("brands") or "").split(",")[0].strip() or None
    serving_size, serving_unit = parse_serving(p.get("serving_size"))
    return {
        "name": name[:120],
        "brand": brand,
        "barcode": (p.get("code") or "").strip() or None,
        "caloriesPer100g": round(kcal, 1),
        "proteinPer100g": round(protein, 1),
        "carbsPer100g": round(carbs, 1),
        "fatPer100g": round(fat, 1),
        "fiberPer100g": round(num(n, "fiber_100g") or 0.0, 1),
        "sugarPer100g": round(num(n, "sugars_100g") or 0.0, 1),
        "saltPer100g": round(num(n, "salt_100g") or 0.0, 2),
        "servingSize": serving_size,
        "servingUnit": serving_unit,
        "_scans": int(p.get("unique_scans_n") or 0),
        "_ch": "en:switzerland" in (p.get("countries_tags") or []),
    }


def http_json(url: str, retries: int = 3) -> dict | None:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(1, retries + 1):
        try:
            with urllib.request.urlopen(req, timeout=45) as resp:
                return json.loads(resp.read().decode("utf-8", errors="replace"))
        except urllib.error.HTTPError as e:
            print(f"  HTTP {e.code} für {url[:80]}… (Versuch {attempt}/{retries})", flush=True)
            if e.code in (429, 502, 503, 504) and attempt < retries:
                time.sleep(2 ** attempt)
                continue
            return None
        except Exception as e:
            print(f"  Fehler {e!r} (Versuch {attempt}/{retries})", flush=True)
            if attempt < retries:
                time.sleep(2 ** attempt)
                continue
            return None
    return None


def fetch_country_api(country_tag: str, max_products: int) -> list[dict]:
    slug = country_tag.split(":")[-1]
    kept: list[dict] = []
    page = 1
    total_reported = None
    while True:
        if max_products and len(kept) >= max_products:
            break
        qs = urllib.parse.urlencode(
            {
                "action": "process",
                "tagtype_0": "countries",
                "tag_contains_0": "contains",
                "tag_0": slug,
                "page_size": PAGE_SIZE,
                "page": page,
                "json": 1,
                "sort_by": "unique_scans_n",
                "fields": "code,product_name,product_name_de,brands,nutriments,"
                "categories_tags,countries_tags,unique_scans_n,serving_size",
            }
        )
        # world zuerst (stabiler); de nur als Fallback
        hosts = (
            "https://world.openfoodfacts.org/cgi/search.pl",
            "https://de.openfoodfacts.org/cgi/search.pl",
        )
        data = None
        for host in hosts:
            data = http_json(f"{host}?{qs}")
            if data and data.get("products") is not None:
                break
        if not data or not data.get("products"):
            print(f"  Seite {page}: keine Produkte mehr / API down – Stop.", flush=True)
            break
        if total_reported is None:
            total_reported = data.get("count")
            print(f"  OFF meldet ~{total_reported} Produkte für {slug}", flush=True)
        batch = 0
        for p in data["products"]:
            m = map_product(p)
            if m is None:
                continue
            kept.append(m)
            batch += 1
            if max_products and len(kept) >= max_products:
                break
        print(f"  Seite {page}: +{batch} behalten (gesamt {len(kept)})", flush=True)
        total = int(data.get("count") or 0)
        total_pages = (total + PAGE_SIZE - 1) // PAGE_SIZE if total else 0
        if (total_pages and page >= total_pages) or not data["products"]:
            break
        page += 1
        time.sleep(REQUEST_PAUSE_S)
    return kept


def fetch_dump(path: str | None, dump_url: str | None, wanted: set[str], max_products: int) -> list[dict]:
    """Streamt den OFF-JSONL-Dump und behält die populärsten DACH-Produkte.

    Speichert nicht alle Treffer im RAM, sondern nur die Top-(max*2) nach Scans
    (Heap), damit CI bei DE+CH+AT nicht aus dem Speicher läuft.
    """
    import heapq

    if path:
        src = gzip.open(path, "rt", encoding="utf-8", errors="replace")
    else:
        url = dump_url or DUMP_URL
        print(f"  Lade Dump {url} …", flush=True)
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        # 30 Min. Timeout für den Stream-Start; S3-Redirect wird von urllib gefolgt
        resp = urllib.request.urlopen(req, timeout=1800)
        src = gzip.open(resp, "rt", encoding="utf-8", errors="replace")

    # needles: JSON-Substring-Match auf countries_tags
    needles = [f'"{t}"' for t in wanted]
    # zusätzlich unquoted / alternative Schreibweisen
    needles += [t for t in wanted]

    # Min-Heap (scans, seq, product) – behält die besten max_keep Einträge
    max_keep = max(max_products * 2, 5000) if max_products else 100_000
    heap: list[tuple[int, int, dict]] = []
    total = 0
    matched = 0
    seq = 0
    with src:
        for line in src:
            total += 1
            if total % 500_000 == 0:
                print(f"  {total} Zeilen, {matched} DACH-Roh, {len(heap)} im Heap", flush=True)
            if not any(n in line for n in needles):
                continue
            try:
                p = json.loads(line)
            except ValueError:
                continue
            tags = p.get("countries_tags") or []
            if not wanted.intersection(tags):
                continue
            m = map_product(p)
            if m is None:
                continue
            matched += 1
            scans = int(m.get("_scans") or 0)
            seq += 1
            if len(heap) < max_keep:
                heapq.heappush(heap, (scans, seq, m))
            elif scans > heap[0][0]:
                heapq.heapreplace(heap, (scans, seq, m))
    kept = [m for _, _, m in heap]
    print(f"  Dump: {len(kept)} Kandidaten ({matched} DACH mit Makros) aus {total} Zeilen", flush=True)
    return kept


def fetch_parquet(path: str, wanted: set[str]) -> list[dict]:
    """Liest DACH-Produkte aus dem OFF-Parquet (HuggingFace food.parquet) per DuckDB.

    Nur die nötigen Spalten werden gelesen; die Zeilen werden in das JSON-Format des
    JSONL-Dumps übersetzt, damit map_product() unverändert gilt.
    """
    import duckdb

    def nut(key: str) -> str:
        return f"struct_extract(list_filter(nutriments, lambda x: x.name = '{key}')[1], '100g')"

    tags = ", ".join(f"'{t}'" for t in sorted(wanted))
    sql = f"""
        SELECT code,
               COALESCE(list_filter(product_name, lambda x: x.lang = 'de')[1].text,
                        list_filter(product_name, lambda x: x.lang = 'main')[1].text,
                        product_name[1].text) AS pname,
               brands, serving_size, COALESCE(unique_scans_n, 0) AS scans,
               categories_tags[-1] AS cat,
               list_contains(countries_tags, 'en:switzerland') AS is_ch,
               {nut('energy-kcal')} AS kcal, {nut('energy')} AS kj,
               {nut('proteins')} AS protein, {nut('carbohydrates')} AS carbs, {nut('fat')} AS fat,
               {nut('fiber')} AS fiber, {nut('sugars')} AS sugars, {nut('salt')} AS salt
        FROM read_parquet('{path}')
        WHERE list_has_any(countries_tags, [{tags}])
    """
    con = duckdb.connect()
    rows = con.execute(sql).fetchall()
    out: list[dict] = []
    for (code, pname, brands, serving, scans, cat, is_ch, kcal, kj, prot, carbs, fat, fiber, sugars, salt) in rows:
        if not pname:
            continue
        n = {}
        for k, v in (("energy-kcal_100g", kcal), ("energy_100g", kj), ("proteins_100g", prot),
                     ("carbohydrates_100g", carbs), ("fat_100g", fat), ("fiber_100g", fiber),
                     ("sugars_100g", sugars), ("salt_100g", salt)):
            if v is not None:
                n[k] = v
        m = map_product({
            "code": code, "product_name": pname, "brands": brands, "serving_size": serving,
            "unique_scans_n": scans, "categories_tags": [cat] if cat else [],
            "countries_tags": ["en:switzerland"] if is_ch else [], "nutriments": n,
        })
        if m is not None:
            out.append(m)
    print(f"  Parquet: {len(rows)} DACH-Zeilen, {len(out)} mit gültigen Makros", flush=True)
    return out


def popularity_score(scans: int) -> int:
    """Log-skalierte Beliebtheit 0–100 (10^5 Scans ≈ 100)."""
    import math
    return max(0, min(100, int(round(20 * math.log10(1 + max(scans, 0))))))


# Mit 285k Produkten haben 97.6% null Scans – vorher schnitt die 80k-Grenze genau die
# gescannten heraus, jetzt ist das Popularitätssignal für fast alles weg. Schweizer
# Produkte bekommen deshalb einen Sockel: sie landen über der ungescannten Masse, aber
# unter allem mit echten Scans.
CH_POPULARITY_FLOOR = 15


def dedup_sort(products: list[dict], max_products: int) -> list[dict]:
    seen_bc: set[str] = set()
    seen_key: set[str] = set()
    ranked: list[tuple[float, dict]] = []
    for m in products:
        bc = m.get("barcode")
        if bc and bc in seen_bc:
            continue
        key = f"{m['name'].lower()}|{(m.get('brand') or '').lower()}"
        if key in seen_key:
            continue
        if bc:
            seen_bc.add(bc)
        seen_key.add(key)
        scans = int(m.pop("_scans", 0) or 0)
        is_ch = bool(m.pop("_ch", False))
        is_staple = not bc and scans == 0 and m.get("brand") is None
        if is_staple:
            # Staples (kein Barcode, keine Scans) immer behalten und hoch einstufen
            m["popularity"] = 70
            ranked.append((float(10**9), m))
            continue
        m["popularity"] = popularity_score(scans)
        if is_ch and m["popularity"] < CH_POPULARITY_FLOOR:
            m["popularity"] = CH_POPULARITY_FLOOR
        # Schweizer Produkte beim Schneiden bevorzugen (global wenig gescannt)
        ranked.append((scans * 3.0 if is_ch else float(scans), m))
    ranked.sort(key=lambda t: t[0], reverse=True)
    if max_products and len(ranked) > max_products:
        ranked = ranked[:max_products]
    return [m for _, m in ranked]


# Pflichtfelder: der Importer verwirft Zeilen ohne kcal und liest Makros ohne Default.
REQUIRED_KEYS = ("name", "caloriesPer100g", "proteinPer100g", "carbsPer100g", "fatPer100g")
# Felder, die der Importer gar nicht liest.
DROP_KEYS = ("category", "imageUrl")
# Werte, bei denen der Importer denselben Default setzt -> nicht mitschreiben.
OMIT_IF = {"fiberPer100g": 0, "sugarPer100g": 0, "saltPer100g": 0, "popularity": 0,
           "servingSize": 100, "servingUnit": "g"}


def slim(m: dict) -> dict:
    """Leere und Default-Felder weglassen. Bei 400k Produkten sind das ~17% Asset-Grösse."""
    out = {k: m[k] for k in REQUIRED_KEYS}
    for k, v in m.items():
        if k in REQUIRED_KEYS or k in DROP_KEYS or v is None:
            continue
        if k in OMIT_IF and v == OMIT_IF[k]:
            continue
        out[k] = v
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--countries", default="switzerland")
    ap.add_argument("--max", type=int, default=400000)
    ap.add_argument("--input", help="Lokaler JSONL.GZ-Dump")
    ap.add_argument("--dump-url", help="Dump-URL statt API (langsam)")
    ap.add_argument("--prefer-dump", action="store_true", help="Dump vor API versuchen")
    ap.add_argument("--parquet", help="Lokales OFF food.parquet (bevorzugt, via DuckDB)")
    ap.add_argument("--out", required=True)
    args = ap.parse_args()

    wanted = set()
    countries = []
    for c in args.countries.split(","):
        c = c.strip().lower()
        if c not in COUNTRY_TAGS:
            sys.exit(f"Unbekanntes Land: {c}")
        wanted.add(COUNTRY_TAGS[c])
        countries.append(c)

    products: list[dict] = []
    use_dump = bool(args.input or args.dump_url or args.prefer_dump)

    if args.parquet:
        try:
            products = fetch_parquet(args.parquet, wanted)
        except Exception as e:
            print(f"Parquet fehlgeschlagen: {e!r} – weiter mit Dump/API", flush=True)
            products = []
    elif use_dump:
        try:
            products = fetch_dump(args.input, args.dump_url, wanted, args.max)
            print(f"Dump lieferte {len(products)} Kandidaten", flush=True)
        except Exception as e:
            print(f"Dump fehlgeschlagen: {e!r} – fallback API", flush=True)
            products = []

    if len(products) < 200:
        if products:
            print(f"Dump zu dünn ({len(products)}) – ergänze per REST-API …", flush=True)
        else:
            print("Baue Katalog über REST-API …", flush=True)
        for c in countries:
            tag = COUNTRY_TAGS[c]
            print(f"Land: {c} ({tag})", flush=True)
            part = fetch_country_api(tag, args.max)
            products.extend(part)
            if args.max and len(products) >= args.max:
                break

    if not products:
        sys.exit("Keine Produkte gefunden (API und Dump leer/fehlerhaft).")

    # Staples + optionale yazio_foods.json (DACH-Alltag) zuerst, dann API/Dump
    extras: list[dict] = list(STAPLES)
    yazio_path = Path(__file__).resolve().parent.parent / "app/src/main/assets/yazio_foods.json"
    if yazio_path.is_file():
        try:
            yazio = json.loads(yazio_path.read_text(encoding="utf-8"))
            n_y = 0
            for raw in yazio:
                try:
                    extras.append({
                        "name": str(raw["name"])[:120],
                        "brand": raw.get("brand") or None,
                        "barcode": raw.get("barcode") or None,
                        "caloriesPer100g": round(float(raw["caloriesPer100g"]), 1),
                        "proteinPer100g": round(float(raw["proteinPer100g"]), 1),
                        "carbsPer100g": round(float(raw["carbsPer100g"]), 1),
                        "fatPer100g": round(float(raw["fatPer100g"]), 1),
                        "fiberPer100g": round(float(raw.get("fiberPer100g") or 0), 1),
                        "sugarPer100g": round(float(raw.get("sugarPer100g") or 0), 1),
                        "saltPer100g": round(float(raw.get("saltPer100g") or 0), 2),
                        "category": raw.get("category"),
                        "imageUrl": raw.get("imageUrl"),
                        "_scans": 0,
                        "_ch": True,
                    })
                    n_y += 1
                except (KeyError, TypeError, ValueError):
                    continue
            print(f"  yazio_foods.json: {n_y} Einträge geladen", flush=True)
        except Exception as e:
            print(f"  yazio_foods.json übersprungen: {e!r}", flush=True)

    products = extras + products
    final = dedup_sort(products, args.max if args.max else 0)
    with gzip.open(args.out, "wt", encoding="utf-8", compresslevel=9) as out:
        for m in final:
            out.write(json.dumps(slim(m), ensure_ascii=False, separators=(",", ":")) + "\n")
    print(f"FERTIG: {len(final)} Produkte (inkl. Staples/Yazio) → {args.out}", flush=True)
    # Nur-Staples ist kein brauchbarer Katalog – Workflow soll dann nicht committen.
    if len(final) <= len(STAPLES) + 20:
        sys.exit(
            f"Katalog praktisch nur Seed/Staples ({len(final)} Einträge) – "
            "Dump/API haben nichts geliefert."
        )


if __name__ == "__main__":
    main()
