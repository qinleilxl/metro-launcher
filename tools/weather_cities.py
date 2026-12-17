"""Build the local weather index. Pass the path to wp-newtab's geonames-cities.json."""
import argparse
import json
from pathlib import Path
import re
import unicodedata

ASSETS = Path(__file__).resolve().parents[1] / "app/src/main/assets"
REGIONS = {"CN": "", "HK": "香港", "MO": "澳门", "TW": "台湾"}
HAN = re.compile(r"[\u3400-\u9fff]{2,}")
# Prefer a modern local name when GeoNames also lists a historic or Japanese spelling.
PREFERRED = {1790587: "襄阳", 1806776: "惠州", 1791121: "常德", 2038300: "本溪",
             2033370: "营口", 1789262: "新沂", 1796989: "长沙街道"}
EXTRA = {1819729: ["xianggang"], 1821274: ["aomen", "macao"],
         1668341: ["taibei"], 1529102: ["wulumuqi"]}


def normalized(name):
    return "".join(c for c in unicodedata.normalize("NFD", name.lower()) if c.isalnum())


def display(geoid, aliases, fallback):
    if PREFERRED.get(geoid) in aliases:
        return PREFERRED[geoid]
    for suffix in ("市", "区", "县"):
        for alias in aliases:
            if len(alias) > 2 and alias.endswith(suffix):
                return alias[:-1]
    return aliases[0] if aliases else fallback


def build(path):
    source = json.loads(path.read_text(encoding="utf-8"))
    if source["source"] != "GeoNames" or source["license"] != "CC BY 4.0":
        raise ValueError("Unexpected source or license")
    rows = []
    # Population order makes same-name matches stable without shipping population figures.
    for row in sorted(source["cities"], key=lambda r: (-r[8], r[0])):
        geoid, name, ascii_name, aliases, lat, lon, code, admin, _ = row
        if code not in REGIONS:
            continue
        chinese = [a for a in aliases if HAN.fullmatch(a)]
        title = display(geoid, chinese, ascii_name)
        region = REGIONS[code] or admin
        terms = [name, ascii_name, title, *chinese, *EXTRA.get(geoid, [])]
        keys = "|".join(dict.fromkeys(filter(None, map(normalized, terms))))
        columns = [str(geoid), str(lat), str(lon), code, region, title, keys]
        if any(re.search(r"[\t\r\n]", c) for c in columns):
            raise ValueError(f"Invalid character for GeoNames ID {geoid}")
        rows.append("\t".join(columns))
    (ASSETS / "weather-cities.tsv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    print(f"Exported {len(rows)} local places")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("geonames_cities", type=Path)
    build(parser.parse_args().geonames_cities)
