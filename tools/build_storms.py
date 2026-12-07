#!/usr/bin/env python3
"""Pre-process NOAA HURDAT2 (Atlantic) and Natural Earth 1:110m coastlines
into compact JSON assets for Hurricane Atlas XR.

Usage:
  python3 tools/build_storms.py data-raw/hurdat2-1851-2025-092326.txt \
      data-raw/ne_110m_coastline.geojson app/src/main/assets

Selection rules (storms.json):
  * season >= 1980
  * reached hurricane strength at least once (max sustained wind >= 64 kt,
    i.e. Saffir-Simpson category 1+)
  * the track enters the box 10-20 N / 66-58 W (Lesser Antilles), tested on
    every 6-hourly fix and on points linearly interpolated between fixes.

Sources (public domain):
  NOAA NHC HURDAT2  https://www.nhc.noaa.gov/data/hurdat/
  Natural Earth     https://www.naturalearthdata.com/
"""
import json
import sys
from pathlib import Path

BOX = dict(lat_min=10.0, lat_max=20.0, lon_min=-66.0, lon_max=-58.0)
MAP = dict(lat_min=5.0, lat_max=40.0, lon_min=-100.0, lon_max=-40.0)
MIN_YEAR = 1980


def parse_coord(s):
    s = s.strip()
    v = float(s[:-1])
    return -v if s[-1] in "SW" else v


def category(kt):
    if kt is None or kt < 64:
        return 0
    if kt < 83:
        return 1
    if kt < 96:
        return 2
    if kt < 113:
        return 3
    if kt < 137:
        return 4
    return 5


def in_box(lat, lon):
    return BOX["lat_min"] <= lat <= BOX["lat_max"] and BOX["lon_min"] <= lon <= BOX["lon_max"]


def track_enters_box(pts):
    for i, p in enumerate(pts):
        if in_box(p[1], p[2]):
            return True
        if i:
            q = pts[i - 1]
            for k in range(1, 12):
                f = k / 12
                if in_box(q[1] + (p[1] - q[1]) * f, q[2] + (p[2] - q[2]) * f):
                    return True
    return False


def read_hurdat(path):
    storms = []
    lines = Path(path).read_text().splitlines()
    i = 0
    while i < len(lines):
        head = [x.strip() for x in lines[i].split(",")]
        sid, name, n = head[0], head[1], int(head[2])
        pts = []
        for line in lines[i + 1 : i + 1 + n]:
            c = [x.strip() for x in line.split(",")]
            date, hhmm, _rec, _status = c[0], c[1], c[2], c[3]
            lat, lon = parse_coord(c[4]), parse_coord(c[5])
            wind = int(c[6])
            pres = int(c[7])
            t = f"{date[:4]}-{date[4:6]}-{date[6:8]}T{hhmm[:2]}:{hhmm[2:]}Z"
            pts.append([t, lat, lon, None if wind < 0 else wind, None if pres < 0 else pres])
        storms.append((sid, name, pts))
        i += 1 + n
    return storms


def build_storms(hurdat_path):
    out = []
    for sid, name, pts in read_hurdat(hurdat_path):
        year = int(sid[4:8])
        if year < MIN_YEAR:
            continue
        winds = [p[3] for p in pts if p[3] is not None]
        pres = [p[4] for p in pts if p[4] is not None]
        vmax = max(winds) if winds else None
        if vmax is None or vmax < 64:
            continue
        if not track_enters_box(pts):
            continue
        out.append(
            {
                "id": sid,
                "name": name.title(),
                "year": year,
                "maxWindKt": vmax,
                "minPressureMb": min(pres) if pres else None,
                "maxCategory": category(vmax),
                "start": pts[0][0],
                "end": pts[-1][0],
                # [isoTimeUTC, lat, lon, windKt|null, pressureMb|null]
                "points": [[p[0], round(p[1], 1), round(p[2], 1), p[3], p[4]] for p in pts],
            }
        )
    out.sort(key=lambda s: (s["year"], s["id"]))
    return out


def clip_polyline(coords):
    """Split a polyline into runs that stay inside the MAP extent."""
    runs, cur = [], []
    for lon, lat in coords:
        inside = MAP["lon_min"] <= lon <= MAP["lon_max"] and MAP["lat_min"] <= lat <= MAP["lat_max"]
        if inside:
            cur.append([round(lon, 3), round(lat, 3)])
        elif cur:
            if len(cur) > 1:
                runs.append(cur)
            cur = []
    if len(cur) > 1:
        runs.append(cur)
    return runs


def build_coast(geojson_path):
    gj = json.loads(Path(geojson_path).read_text())
    lines = []
    for f in gj["features"]:
        g = f["geometry"]
        parts = [g["coordinates"]] if g["type"] == "LineString" else g["coordinates"]
        for part in parts:
            lines.extend(clip_polyline(part))
    return {"extent": MAP, "lines": lines}


def main():
    if len(sys.argv) != 4:
        print(__doc__)
        sys.exit(2)
    hurdat, coast, outdir = sys.argv[1:]
    outdir = Path(outdir)
    outdir.mkdir(parents=True, exist_ok=True)
    storms = build_storms(hurdat)
    meta = {
        "source": "NOAA NHC HURDAT2 Atlantic, file " + Path(hurdat).name,
        "selection": "season>=1980, max wind>=64 kt, track enters 10-20N/66-58W",
        "count": len(storms),
    }
    (outdir / "storms.json").write_text(json.dumps({"meta": meta, "storms": storms}, separators=(",", ":")))
    (outdir / "coast.json").write_text(json.dumps(build_coast(coast), separators=(",", ":")))
    years = sorted({s["year"] for s in storms})
    print(f"{len(storms)} storms, {years[0]}-{years[-1]}")


if __name__ == "__main__":
    main()
