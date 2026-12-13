#!/usr/bin/env python3
"""Seed demo users + sample Iranian hiking trails (synthetic GPX).

Development only. Refuses to run unless PEAKS_SEED_DEMO=1 and
PEAKS_DEMO_PASSWORD are set, and never when PEAKS_ENV=production.
"""
from __future__ import annotations

import json
import math
import os
import sys
from pathlib import Path

# package path
sys.path.insert(0, str(Path(__file__).resolve().parent))

from app import config
from app.auth import hash_password
from app.db import get_db, init_db, new_id, now_ms
from app.gpx_utils import parse_gpx, points_to_json

SAMPLES = [
    {
        "title": "صعود دماوند — جبهه جنوبی (نمونه)",
        "description": "مسیر نمونه از گوسفندسرا به سمت پناهگاه سیمرغ. دادهٔ دمو برای تست کاتالوگ PeaksTracker.",
        "activity": "mountaineering",
        "difficulty": "very_difficult",
        "peak_name": "دماوند",
        # rough south face approach
        "start": (35.8780, 52.1090),
        "end": (35.9550, 52.1090),
        "points": 80,
        "elev_start": 2980,
        "elev_end": 4200,
    },
    {
        "title": "توچال — ایستگاه ۷ به قله",
        "description": "مسیر محبوب تهران. نمونه برای نمایش فاصله و صعود.",
        "activity": "hiking",
        "difficulty": "moderate",
        "peak_name": "توچال",
        "start": (35.8230, 51.4100),
        "end": (35.8840, 51.4190),
        "points": 60,
        "elev_start": 2900,
        "elev_end": 3960,
    },
    {
        "title": "سبلان — مسیر عمومی (نمونه)",
        "description": "مسیر نمونه اطراف سبلان برای تست جستجوی نزدیک.",
        "activity": "mountaineering",
        "difficulty": "difficult",
        "peak_name": "سبلان",
        "start": (38.2100, 47.8300),
        "end": (38.2670, 47.8370),
        "points": 70,
        "elev_start": 3200,
        "elev_end": 4811,
    },
    {
        "title": "علم‌کوه — حصارچال (نمونه)",
        "description": "مسیر نمونه دروازه‌های علم‌کوه.",
        "activity": "hiking",
        "difficulty": "difficult",
        "peak_name": "علم‌کوه",
        "start": (36.3350, 50.9600),
        "end": (36.3750, 50.9620),
        "points": 55,
        "elev_start": 2800,
        "elev_end": 3800,
    },
    {
        "title": "درهٔ اوشان — فشم پیاده‌روی سبک",
        "description": "مسیر سبک دره برای تست سطح Easy.",
        "activity": "walking",
        "difficulty": "easy",
        "peak_name": None,
        "start": (35.9200, 51.5300),
        "end": (35.9500, 51.5600),
        "points": 40,
        "elev_start": 1900,
        "elev_end": 2100,
    },
]


def make_gpx(title: str, start, end, n: int, elev_start: float, elev_end: float) -> str:
    lat1, lon1 = start
    lat2, lon2 = end
    lines = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        '<gpx version="1.1" creator="PeaksTracker-Seed" xmlns="http://www.topografix.com/GPX/1/1">',
        f"  <metadata><name>{title}</name></metadata>",
        "  <trk>",
        f"    <name>{title}</name>",
        "    <trkseg>",
    ]
    for i in range(n):
        t = i / max(1, n - 1)
        # slight curve
        lat = lat1 + (lat2 - lat1) * t + 0.002 * math.sin(t * math.pi)
        lon = lon1 + (lon2 - lon1) * t + 0.001 * math.cos(t * math.pi * 2)
        ele = elev_start + (elev_end - elev_start) * t
        # fake timestamps: 1 point / 60s
        sec = i * 60
        h, m, s = sec // 3600, (sec % 3600) // 60, sec % 60
        time = f"2024-07-15T{h:02d}:{m:02d}:{s:02d}Z"
        lines.append(
            f'      <trkpt lat="{lat:.6f}" lon="{lon:.6f}"><ele>{ele:.1f}</ele><time>{time}</time></trkpt>'
        )
    lines += ["    </trkseg>", "  </trk>", "</gpx>"]
    return "\n".join(lines)


def main() -> None:
    if os.environ.get("PEAKS_ENV") == "production":
        raise SystemExit("seed.py must never run in production")
    if os.environ.get("PEAKS_SEED_DEMO") != "1":
        raise SystemExit("set PEAKS_SEED_DEMO=1 to seed demo data (development only)")
    demo_password = os.environ.get("PEAKS_DEMO_PASSWORD", "")
    if len(demo_password) < 12:
        raise SystemExit("set PEAKS_DEMO_PASSWORD to at least 12 characters")
    config.ensure_dirs()
    with get_db() as conn:
        init_db(conn)
        # demo user
        u = conn.execute(
            "SELECT id FROM users WHERE username = ?", ("demo",)
        ).fetchone()
        if u:
            uid = u["id"]
            print("demo user exists:", uid)
        else:
            uid = new_id()
            conn.execute(
                "INSERT INTO users (id, username, display_name, password_hash, created_at) VALUES (?,?,?,?,?)",
                (uid, "demo", "Demo Hiker", hash_password(demo_password), now_ms()),
            )
            print("created demo user (password from PEAKS_DEMO_PASSWORD)")

        existing = conn.execute("SELECT COUNT(*) AS c FROM trails").fetchone()["c"]
        if existing >= len(SAMPLES):
            print(f"already have {existing} trails — skip seed")
            return

        for s in SAMPLES:
            # skip if same title exists
            if conn.execute(
                "SELECT id FROM trails WHERE title = ?", (s["title"],)
            ).fetchone():
                continue
            gpx = make_gpx(
                s["title"],
                s["start"],
                s["end"],
                s["points"],
                s["elev_start"],
                s["elev_end"],
            )
            parsed = parse_gpx(gpx)
            tid = new_id()
            gpx_path = config.GPX_DIR / f"{tid}.gpx"
            gpx_path.write_text(gpx, encoding="utf-8")
            geom = points_to_json(parsed.points)
            ts = now_ms()
            conn.execute(
                """
                INSERT INTO trails (
                  id, author_id, title, description, activity, difficulty,
                  distance_m, elev_gain_m, elev_loss_m, duration_ms,
                  start_lat, start_lon, end_lat, end_lon,
                  min_lat, max_lat, min_lon, max_lon,
                  peak_name, geometry_json, gpx_path, visibility,
                  likes_count, comments_count, created_at, updated_at
                ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0,0,?,?)
                """,
                (
                    tid,
                    uid,
                    s["title"],
                    s["description"],
                    s["activity"],
                    s["difficulty"],
                    parsed.distance_m,
                    parsed.elev_gain_m,
                    parsed.elev_loss_m,
                    parsed.duration_ms,
                    parsed.start_lat,
                    parsed.start_lon,
                    parsed.end_lat,
                    parsed.end_lon,
                    parsed.min_lat,
                    parsed.max_lat,
                    parsed.min_lon,
                    parsed.max_lon,
                    s["peak_name"],
                    json.dumps(geom, ensure_ascii=False),
                    str(gpx_path),
                    "public",
                    ts,
                    ts,
                ),
            )
            print("seeded:", s["title"])
        print("done. trails:", conn.execute("SELECT COUNT(*) AS c FROM trails").fetchone()["c"])


if __name__ == "__main__":
    main()
