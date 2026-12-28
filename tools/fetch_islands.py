#!/usr/bin/env python3
"""Builds islands.json and ferries.json from OpenStreetMap (ODbL) using the Overpass API.

Run by .github/workflows/islands.yml. Nothing here is typed by hand: an island or place is
listed only if OpenStreetMap has it.
"""
import json
import math
import pathlib
import time
import urllib.parse
import urllib.request

OUT = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets"
BOX = "(-0.9,72.4,7.2,74.0)"  # the whole Maldives
SERVERS = ["https://overpass-api.de/api/interpreter", "https://overpass.kumi.systems/api/interpreter"]


def query(q):
    data = urllib.parse.urlencode({"data": "[out:json][timeout:240];" + q}).encode()
    last = None
    for attempt in range(6):
        server = SERVERS[attempt % len(SERVERS)]
        try:
            request = urllib.request.Request(server, data=data, headers={"User-Agent": "RTLLiveTracker data build (personal, non-commercial)"})
            with urllib.request.urlopen(request, timeout=300) as response:
                return json.load(response)["elements"]
        except Exception as error:  # busy servers are common; wait and try again
            last = error
            print(server, error)
            time.sleep(30 * (attempt + 1))
    raise SystemExit(f"Overpass failed: {last}")


def box_of(e):
    b = e.get("bounds")
    if b:
        return b["minlat"], b["minlon"], b["maxlat"], b["maxlon"]
    lat, lon = e.get("lat"), e.get("lon")
    return None if lat is None else (lat, lon, lat, lon)


def metres(a, b, c, d):
    return math.hypot((c - a) * 111320, (d - b) * 111320 * math.cos(math.radians(a)))


def category(tags):
    amenity, tourism, aeroway = tags.get("amenity"), tags.get("tourism"), tags.get("aeroway")
    if amenity in ("hospital", "clinic", "pharmacy", "police", "school", "bank", "atm", "cafe", "restaurant", "fuel", "post_office", "ferry_terminal"):
        return amenity
    if amenity == "place_of_worship":
        return "mosque" if tags.get("religion") == "muslim" else None
    if tourism in ("resort", "hotel", "guest_house"):
        return tourism
    if aeroway == "aerodrome":
        return "airport"
    if tags.get("leisure") == "resort":
        return "resort"
    if tags.get("shop") in ("supermarket", "convenience"):
        return "shop"
    return None


def inside(lat, lon, rings):
    hit = False
    for ring in rings:
        for (y1, x1), (y2, x2) in zip(ring, ring[1:]):
            if (y1 > lat) != (y2 > lat) and lon < (x2 - x1) * (lat - y1) / (y2 - y1) + x1:
                hit = not hit
    return hit


islands = query(f'nwr["place"~"^(island|islet)$"]["name"]{BOX};out tags bb;')
# Nodes carry coordinates rather than bounds; "out tags bb" omits them, so ask again for nodes.
nodes = {e["id"]: e for e in query(f'node["place"~"^(island|islet)$"]["name"]{BOX};out;')}
settlements = query(f'nwr["place"~"^(city|town|village)$"]{BOX};out tags center;')
pois = query(
    f'(nwr["amenity"~"^(hospital|clinic|pharmacy|police|school|bank|atm|cafe|restaurant|fuel|post_office|ferry_terminal|place_of_worship)$"]{BOX};'
    f'nwr["tourism"~"^(resort|hotel|guest_house)$"]{BOX};nwr["leisure"="resort"]{BOX};'
    f'nwr["aeroway"="aerodrome"]{BOX};nwr["shop"~"^(supermarket|convenience)$"]{BOX};);out tags center;')
atolls = query(f'relation["boundary"="administrative"]["admin_level"="4"]{BOX};out geom;')
ferries = query(f'way["route"="ferry"]{BOX};out tags geom;')


def point(e):
    c = e.get("center", e)
    return (c["lat"], c["lon"]) if "lat" in c else None


areas = []
for a in atolls:
    # Each outer way is tested edge by edge (even-odd), so ways need not be stitched into rings.
    rings = [[(p["lat"], p["lon"]) for p in m.get("geometry", []) if p] for m in a.get("members", []) if m.get("role") == "outer"]
    name = a.get("tags", {}).get("name:en") or a.get("tags", {}).get("name")
    if name and rings:
        areas.append((name, rings))

result = []
for e in islands:
    if e["type"] == "node":
        e = {**nodes.get(e["id"], e), "tags": e.get("tags", {})}
    box = box_of(e)
    if not box:
        continue
    tags = e.get("tags", {})
    name = tags.get("name:en") or tags.get("int_name") or tags.get("name")
    lat, lon = (box[0] + box[2]) / 2, (box[1] + box[3]) / 2
    result.append({
        "n": name.strip(), "d": tags.get("name:dv", ""), "a": next((n for n, r in areas if inside(lat, lon, r)), ""),
        "y": round(lat, 5), "x": round(lon, 5),
        "l": round(metres(box[0], box[1], box[2], box[1])), "w": round(metres(box[0], box[1], box[0], box[3])),
        "p": int(tags["population"]) if tags.get("population", "").isdigit() else 0,
        "t": False, "c": {}, "s": [], "_box": box,
    })

# A node with no size covers a small circle around itself.
def on_island(island, lat, lon):
    s, w, n, e = island["_box"]
    if s == n:
        return metres(s, w, lat, lon) < 350
    pad = 0.001
    return s - pad <= lat <= n + pad and w - pad <= lon <= e + pad


def owner(lat, lon):
    found = [i for i in result if on_island(i, lat, lon)]
    return min(found, key=lambda i: metres(i["y"], i["x"], lat, lon), default=None)


for e in settlements:
    p = point(e)
    island = p and owner(*p)
    if island:
        island["t"] = True
        population = e.get("tags", {}).get("population", "")
        if population.isdigit():
            island["p"] = max(island["p"], int(population))

for e in pois:
    p = point(e)
    kind = category(e.get("tags", {}))
    island = p and kind and owner(*p)
    if not island:
        continue
    island["c"][kind] = island["c"].get(kind, 0) + 1
    name = e["tags"].get("name:en") or e["tags"].get("name")
    if name and len(island["s"]) < 60:
        island["s"].append({"k": kind, "n": name.strip(), "y": round(p[0], 5), "x": round(p[1], 5)})

for island in result:
    del island["_box"]
result.sort(key=lambda i: (i["n"].lower(), i["y"]))
lines = [{"n": f.get("tags", {}).get("name:en") or f.get("tags", {}).get("name", ""),
          "g": [[round(p["lat"], 5), round(p["lon"], 5)] for p in f.get("geometry", [])]} for f in ferries]

if len(result) < 500:
    raise SystemExit(f"Only {len(result)} islands returned; refusing to overwrite the data")
OUT.mkdir(parents=True, exist_ok=True)
for name, value in (("islands", result), ("ferries", [l for l in lines if len(l["g"]) > 1])):
    (OUT / f"{name}.json").write_text(json.dumps(value, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
print(len(result), "islands,", sum(i["t"] for i in result), "with a town or village,",
      sum(bool(i["a"]) for i in result), "with an atoll,", len(lines), "ferry ways")
