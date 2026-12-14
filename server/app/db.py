"""SQLite persistence for users, trails, social."""
from __future__ import annotations

import json
import sqlite3
import time
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import Any, Iterator, Optional

from . import config


def connect(db_path: Path | None = None) -> sqlite3.Connection:
    path = db_path or config.DB_PATH
    config.ensure_dirs()
    conn = sqlite3.connect(str(path), check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    conn.execute("PRAGMA journal_mode = WAL")
    return conn


def init_db(conn: sqlite3.Connection) -> None:
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS users (
          id TEXT PRIMARY KEY NOT NULL,
          username TEXT NOT NULL UNIQUE COLLATE NOCASE,
          display_name TEXT NOT NULL,
          password_hash TEXT NOT NULL,
          created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS trails (
          id TEXT PRIMARY KEY NOT NULL,
          author_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          title TEXT NOT NULL,
          description TEXT NOT NULL DEFAULT '',
          activity TEXT NOT NULL DEFAULT 'hiking',
          difficulty TEXT NOT NULL DEFAULT 'moderate',
          distance_m REAL NOT NULL DEFAULT 0,
          elev_gain_m REAL NOT NULL DEFAULT 0,
          elev_loss_m REAL NOT NULL DEFAULT 0,
          duration_ms INTEGER,
          start_lat REAL,
          start_lon REAL,
          end_lat REAL,
          end_lon REAL,
          min_lat REAL,
          max_lat REAL,
          min_lon REAL,
          max_lon REAL,
          peak_name TEXT,
          geometry_json TEXT NOT NULL DEFAULT '[]',
          gpx_path TEXT,
          visibility TEXT NOT NULL DEFAULT 'public',
          moderation_state TEXT NOT NULL DEFAULT 'visible',
          likes_count INTEGER NOT NULL DEFAULT 0,
          comments_count INTEGER NOT NULL DEFAULT 0,
          created_at INTEGER NOT NULL,
          updated_at INTEGER NOT NULL
        );

        CREATE INDEX IF NOT EXISTS idx_trails_author ON trails(author_id);
        CREATE INDEX IF NOT EXISTS idx_trails_created ON trails(created_at DESC);
        CREATE INDEX IF NOT EXISTS idx_trails_activity ON trails(activity);
        CREATE INDEX IF NOT EXISTS idx_trails_start ON trails(start_lat, start_lon);
        CREATE INDEX IF NOT EXISTS idx_trails_bbox ON trails(min_lat, max_lat, min_lon, max_lon);

        CREATE TABLE IF NOT EXISTS trail_likes (
          trail_id TEXT NOT NULL REFERENCES trails(id) ON DELETE CASCADE,
          user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          created_at INTEGER NOT NULL,
          PRIMARY KEY (trail_id, user_id)
        );

        CREATE TABLE IF NOT EXISTS trail_comments (
          id TEXT PRIMARY KEY NOT NULL,
          trail_id TEXT NOT NULL REFERENCES trails(id) ON DELETE CASCADE,
          user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          body TEXT NOT NULL,
          created_at INTEGER NOT NULL
        );

        CREATE INDEX IF NOT EXISTS idx_comments_trail ON trail_comments(trail_id, created_at);

        CREATE TABLE IF NOT EXISTS trail_photos (
          id TEXT PRIMARY KEY NOT NULL,
          trail_id TEXT NOT NULL REFERENCES trails(id) ON DELETE CASCADE,
          user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
          path TEXT NOT NULL,
          created_at INTEGER NOT NULL
        );

        CREATE TABLE IF NOT EXISTS trail_reports (
          id TEXT PRIMARY KEY NOT NULL,
          trail_id TEXT NOT NULL REFERENCES trails(id) ON DELETE CASCADE,
          user_id TEXT REFERENCES users(id) ON DELETE SET NULL,
          reason TEXT NOT NULL,
          details TEXT NOT NULL DEFAULT '',
          status TEXT NOT NULL DEFAULT 'open',
          created_at INTEGER NOT NULL
        );

        CREATE INDEX IF NOT EXISTS idx_reports_status ON trail_reports(status, created_at DESC);
        CREATE INDEX IF NOT EXISTS idx_reports_trail ON trail_reports(trail_id);
        """
    )
    # Phase 2 migration: moderation is separate from author visibility.
    cols = {r[1] for r in conn.execute("PRAGMA table_info(trails)")}
    if "moderation_state" not in cols:
        conn.execute(
            "ALTER TABLE trails ADD COLUMN moderation_state TEXT NOT NULL DEFAULT 'visible'"
        )
    # Legacy rows used visibility='hidden' for moderation/auto-hide. Preserve
    # the hide as moderation and restore a conservative author visibility.
    conn.execute(
        "UPDATE trails SET moderation_state='hidden', visibility='private' "
        "WHERE visibility='hidden'"
    )
    # One open report per authenticated user per trail (dedupe at DB level).
    conn.execute(
        "CREATE UNIQUE INDEX IF NOT EXISTS idx_reports_open_unique "
        "ON trail_reports(trail_id, user_id) "
        "WHERE status='open' AND user_id IS NOT NULL"
    )
    conn.commit()


@contextmanager
def get_db() -> Iterator[sqlite3.Connection]:
    conn = connect()
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def new_id() -> str:
    return uuid.uuid4().hex


def now_ms() -> int:
    return int(time.time() * 1000)


def row_to_dict(row: sqlite3.Row | None) -> Optional[dict[str, Any]]:
    if row is None:
        return None
    return {k: row[k] for k in row.keys()}


def user_public(row: sqlite3.Row | dict) -> dict:
    d = dict(row) if not isinstance(row, dict) else row
    return {
        "id": d["id"],
        "username": d["username"],
        "display_name": d["display_name"],
        "created_at": d["created_at"],
    }


def trail_summary(row: sqlite3.Row | dict, author: dict | None = None) -> dict:
    d = dict(row) if not isinstance(row, dict) else row
    return {
        "id": d["id"],
        "author_id": d["author_id"],
        "author": author,
        "title": d["title"],
        "description": d.get("description") or "",
        "activity": d["activity"],
        "difficulty": d["difficulty"],
        "distance_m": d["distance_m"],
        "elev_gain_m": d["elev_gain_m"],
        "elev_loss_m": d["elev_loss_m"],
        "duration_ms": d.get("duration_ms"),
        "start_lat": d.get("start_lat"),
        "start_lon": d.get("start_lon"),
        "end_lat": d.get("end_lat"),
        "end_lon": d.get("end_lon"),
        "peak_name": d.get("peak_name"),
        "visibility": d.get("visibility") or "public",
        "moderation_state": d.get("moderation_state") or "visible",
        "likes_count": d.get("likes_count") or 0,
        "comments_count": d.get("comments_count") or 0,
        "created_at": d["created_at"],
        "updated_at": d["updated_at"],
        "point_count": _point_count(d.get("geometry_json")),
    }


def trail_detail(row: sqlite3.Row | dict, author: dict | None = None, liked: bool = False) -> dict:
    d = dict(row) if not isinstance(row, dict) else row
    base = trail_summary(d, author)
    try:
        geom = json.loads(d.get("geometry_json") or "[]")
    except json.JSONDecodeError:
        geom = []
    base["geometry"] = geom
    base["liked_by_me"] = liked
    base["bbox"] = {
        "min_lat": d.get("min_lat"),
        "max_lat": d.get("max_lat"),
        "min_lon": d.get("min_lon"),
        "max_lon": d.get("max_lon"),
    }
    return base


def _point_count(geometry_json: Any) -> int:
    if not geometry_json:
        return 0
    try:
        return len(json.loads(geometry_json))
    except Exception:
        return 0
