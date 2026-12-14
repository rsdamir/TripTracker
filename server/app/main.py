"""PeaksTracker Community Trails API — Wikiloc-style catalog + publish."""
from __future__ import annotations

import json
import math
import re
import shutil
import sqlite3
import urllib.request
from pathlib import Path
from typing import Any, Optional

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Query, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse, Response
from pydantic import BaseModel, Field

from . import config
from .auth import (
    create_access_token,
    hash_password,
    optional_user,
    require_user,
    verify_password,
)
from .db import (
    get_db,
    init_db,
    new_id,
    now_ms,
    trail_detail,
    trail_summary,
    user_public,
)
from .gpx_utils import parse_gpx, points_to_json
from .ratelimit import (
    auth_ip_limiter,
    auth_user_ip_limiter,
    get_client_ip,
    proxy_ip_limiter,
    report_ip_limiter,
    report_user_limiter,
    trail_create_limiter,
)

# Resolve JWT secret before first request
config.JWT_SECRET = config.load_or_create_jwt_secret()
config.ADMIN_TOKEN = config.load_or_create_admin_token()
config.ensure_dirs()

app = FastAPI(
    title="PeaksTracker Community API",
    version="0.2.0",
    description="Community hiking trails for PeaksTracker (Wikiloc-style MVP)",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# Photos and GPX are access-controlled (private/unlisted/moderated trails must
# not leak through static files). Both are served only through handlers below
# that enforce the central visibility + moderation check.

DEM_CACHE_DIR = config.DATA_DIR / "dem"
DEM_UPSTREAM = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"
# Whitelisted raster tile providers for the app's offline-map downloads.
# Key = the app's MapTileSources provider name; values = upstream URL templates
# (several = subdomain mirrors, tried in order). Esri services use z/y/x order.
TILE_PROVIDERS: dict[str, list[str]] = {
    "OpenTopoMap": [
        "https://a.tile.opentopomap.org/{z}/{x}/{y}.png",
        "https://b.tile.opentopomap.org/{z}/{x}/{y}.png",
        "https://c.tile.opentopomap.org/{z}/{x}/{y}.png",
    ],
    "OSMFrance": [
        "https://a.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png",
        "https://b.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png",
        "https://c.tile.openstreetmap.fr/osmfr/{z}/{x}/{y}.png",
    ],
    "OSMStandard": [
        "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
        "https://a.tile.openstreetmap.org/{z}/{x}/{y}.png",
        "https://b.tile.openstreetmap.org/{z}/{x}/{y}.png",
        "https://c.tile.openstreetmap.org/{z}/{x}/{y}.png",
    ],
    "WikimediaMaps": ["https://maps.wikimedia.org/osm-intl/{z}/{x}/{y}.png"],
    "CartoVoyager": [
        "https://a.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png",
        "https://b.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png",
        "https://c.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png",
    ],
    "CartoDark": [
        "https://a.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png",
        "https://b.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png",
        "https://c.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}.png",
    ],
    "OsmHot": [
        "https://a.tile.openstreetmap.fr/hot/{z}/{x}/{y}.png",
        "https://b.tile.openstreetmap.fr/hot/{z}/{x}/{y}.png",
        "https://c.tile.openstreetmap.fr/hot/{z}/{x}/{y}.png",
    ],
    "CyclOSM": [
        "https://a.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
        "https://b.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
        "https://c.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
    ],
    "OsmDe": ["https://tile.openstreetmap.de/{z}/{x}/{y}.png"],
    "OepnvKarte": ["https://tileserver.memomaps.de/tilegen/{z}/{x}/{y}.png"],
    "EsriWorldTopo": [
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/{z}/{y}/{x}"
    ],
    "EsriSatellite": [
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    ],
    "EsriStreets": [
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/{z}/{y}/{x}"
    ],
    "EsriHillshade": [
        "https://server.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}"
    ],
    "EsriTerrain": [
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Terrain_Base/MapServer/tile/{z}/{y}/{x}"
    ],
}

TILE_CACHE_DIR = config.DATA_DIR / "tiles"
TILE_UA = (
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/126.0.6478.71 Mobile Safari/537.36"
)


async def _read_upload_capped(upload: UploadFile, cap: int) -> bytes:
    """Stream an upload in chunks, aborting as soon as it exceeds cap.

    The whole body is never buffered beyond cap + one chunk, so an
    oversized upload cannot exhaust memory before the size check.
    """
    chunks: list[bytes] = []
    total = 0
    while True:
        chunk = await upload.read(64 * 1024)
        if not chunk:
            break
        total += len(chunk)
        if total > cap:
            raise HTTPException(413, "Upload too large")
        chunks.append(chunk)
    return b"".join(chunks)


def _fetch_capped(url: str, headers: dict, cap: int) -> tuple[int, bytes | None]:
    """GET url streaming with a hard byte cap. Returns (status, data|None)."""
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=25) as resp:
            status = resp.status
            declared = resp.headers.get("Content-Length")
            if declared and declared.isdigit() and int(declared) > cap:
                return status, None
            chunks: list[bytes] = []
            total = 0
            while True:
                chunk = resp.read(64 * 1024)
                if not chunk:
                    break
                total += len(chunk)
                if total > cap:
                    return status, None
                chunks.append(chunk)
            return status, b"".join(chunks)
    except urllib.error.HTTPError as e:
        return e.code, None
    except Exception:
        return 502, None


def _looks_like_image(data: bytes) -> bool:
    return (
        data.startswith(b"\x89PNG\r\n\x1a\n")
        or data.startswith(b"\xff\xd8\xff")
        or (data[:4] == b"RIFF" and data[8:12] == b"WEBP")
    )


def _cache_write_capped(cache_root: Path, cache_file: Path, data: bytes, cap: int) -> None:
    """Atomically write a cache object, pruning oldest objects over cap."""
    if len(data) > cap:
        return
    cache_file.parent.mkdir(parents=True, exist_ok=True)
    tmp = cache_file.with_suffix(cache_file.suffix + ".tmp")
    tmp.write_bytes(data)
    tmp.replace(cache_file)
    # Prune oldest-first until the whole cache tree fits the cap.
    files = [f for f in cache_root.rglob("*") if f.is_file()]
    total = sum(f.stat().st_size for f in files)
    if total <= cap:
        return
    for f in sorted(files, key=lambda f: f.stat().st_mtime):
        if total <= cap:
            break
        if f == cache_file:
            continue
        try:
            total -= f.stat().st_size
            f.unlink()
        except OSError:
            pass


def _proxy_rate_limit(request: Request) -> None:
    allowed, _ = proxy_ip_limiter.check(
        get_client_ip(request), config.RATE_PROXY_IP_PER_MIN
    )
    if not allowed:
        raise HTTPException(429, "Too many tile requests")


@app.get("/tile/{provider}/{z}/{x}/{y}")
def tile_proxy(provider: str, z: int, x: int, y: int, request: Request) -> Response:
    """Raster tile proxy for the app's offline downloads.

    Upstream fetches are streamed with a byte cap, validated as images,
    rate-limited per IP, and cached under a total disk cap with
    oldest-first pruning. Upstream 404 passes through (ocean/empty).
    """
    _proxy_rate_limit(request)
    templates = TILE_PROVIDERS.get(provider)
    if not templates:
        raise HTTPException(status_code=404, detail="unknown provider")
    if not (1 <= z <= 20):
        raise HTTPException(status_code=404)
    n = 1 << z
    if not (0 <= x < n and 0 <= y < n):
        raise HTTPException(status_code=404)
    cache = TILE_CACHE_DIR / provider / f"{z}/{x}/{y}"
    if not cache.exists():
        data: bytes | None = None
        status = 502
        for tpl in templates:
            status, data = _fetch_capped(
                tpl.format(z=z, x=x, y=y),
                {
                    "User-Agent": TILE_UA,
                    "Referer": "https://www.opentopomap.org/",
                    "Accept": "image/webp,image/apng,image/png,image/*,*/*;q=0.8",
                },
                config.MAX_TILE_BYTES,
            )
            if data and len(data) >= 100 and _looks_like_image(data):
                break
            if status == 404:
                break
            data = None
            status = 502
        if not data:
            raise HTTPException(status_code=404 if status == 404 else 502)
        _cache_write_capped(TILE_CACHE_DIR, cache, data, config.TILE_CACHE_MAX_BYTES)
        if not cache.exists():  # cache cap smaller than one tile: serve uncached
            return Response(
                content=data,
                media_type="application/octet-stream",
                headers={"Cache-Control": "public, max-age=31536000, immutable"},
            )
    return FileResponse(
        cache,
        media_type="application/octet-stream",
        headers={"Cache-Control": "public, max-age=31536000, immutable"},
    )


@app.get("/dem/{z}/{x}/{y}.png")
def dem_tile(z: int, x: int, y: int, request: Request) -> Response:
    """Terrarium DEM proxy: capped streaming fetch + capped disk cache."""
    _proxy_rate_limit(request)
    if not (1 <= z <= 15):
        raise HTTPException(status_code=404)
    n = 1 << z
    if not (0 <= x < n and 0 <= y < n):
        raise HTTPException(status_code=404)
    cache = DEM_CACHE_DIR / f"{z}/{x}/{y}.png"
    if not cache.exists():
        status, data = _fetch_capped(
            DEM_UPSTREAM.format(z=z, x=x, y=y),
            {"User-Agent": "PeaksTracker-DemProxy/1.0"},
            config.MAX_DEM_BYTES,
        )
        if not data or len(data) < 100 or not data.startswith(b"\x89PNG"):
            raise HTTPException(status_code=502, detail="dem upstream unavailable")
        _cache_write_capped(DEM_CACHE_DIR, cache, data, config.DEM_CACHE_MAX_BYTES)
        if not cache.exists():
            return Response(
                content=data,
                media_type="image/png",
                headers={"Cache-Control": "public, max-age=31536000, immutable"},
            )
    return FileResponse(
        cache,
        media_type="image/png",
        headers={"Cache-Control": "public, max-age=31536000, immutable"},
    )


@app.on_event("startup")
def _startup() -> None:
    config.ensure_dirs()
    with get_db() as conn:
        init_db(conn)


# ─── Schemas ───────────────────────────────────────────────────────────────

class RegisterBody(BaseModel):
    username: str = Field(min_length=3, max_length=32)
    password: str = Field(min_length=6, max_length=128)
    display_name: Optional[str] = Field(default=None, max_length=64)


class LoginBody(BaseModel):
    username: str
    password: str


class CommentBody(BaseModel):
    body: str = Field(min_length=1, max_length=2000)


class TrailMetaUpdate(BaseModel):
    title: Optional[str] = Field(default=None, max_length=200)
    description: Optional[str] = Field(default=None, max_length=8000)
    activity: Optional[str] = None
    difficulty: Optional[str] = None
    visibility: Optional[str] = None
    peak_name: Optional[str] = Field(default=None, max_length=200)


class ReportBody(BaseModel):
    reason: str = Field(min_length=2, max_length=40)
    details: str = Field(default="", max_length=2000)


class AdminVisibilityBody(BaseModel):
    visibility: str


ACTIVITIES = {
    "hiking",
    "mountaineering",
    "trail_running",
    "walking",
    "cycling",
    "other",
}
DIFFICULTIES = {"easy", "moderate", "difficult", "very_difficult"}
VISIBILITIES = {"public", "unlisted", "private", "hidden"}  # admin/legacy input
AUTHOR_VISIBILITIES = {"public", "unlisted", "private"}
MODERATION_STATES = {"visible", "hidden"}
REPORT_REASONS = {
    "spam",
    "unsafe",
    "wrong_location",
    "duplicate",
    "offensive",
    "other",
}

USERNAME_RE = re.compile(r"^[a-zA-Z0-9_\u0600-\u06FF]{3,32}$")


def _require_admin(x_admin_token: Optional[str] = Header(default=None, alias="X-Admin-Token")) -> None:
    token = (x_admin_token or "").strip()
    if not config.ADMIN_TOKEN or token != config.ADMIN_TOKEN:
        raise HTTPException(status_code=403, detail="Admin token required")


def _public_base(request: Request) -> str:
    """Build absolute origin, honoring reverse-proxy headers (Caddy / nginx)."""
    proto = request.headers.get("x-forwarded-proto") or request.url.scheme or "http"
    if proto not in ("http", "https"):
        proto = "https"
    requested = request.headers.get("x-forwarded-host") or request.headers.get("host") or ""
    fallback = request.client.host if request.client else "localhost"
    host = config.allowed_host(requested, fallback)
    # When mounted under handle_path /peaks-api, Caddy does not forward a prefix;
    # clients use full base URL including /peaks-api/ themselves.
    return f"{proto}://{host}".rstrip("/")


def _abs_url(request: Request, path: str) -> str:
    if not path:
        return path
    if path.startswith("http://") or path.startswith("https://"):
        return path
    base = _public_base(request)
    # Prefer X-Forwarded-Prefix if a proxy sets it (optional)
    prefix = (request.headers.get("x-forwarded-prefix") or "").rstrip("/")
    if not path.startswith("/"):
        path = "/" + path
    return f"{base}{prefix}{path}"


def _downsample_geometry(geometry_json: str, max_points: int) -> list:
    try:
        pts = json.loads(geometry_json or "[]")
    except json.JSONDecodeError:
        return []
    if not isinstance(pts, list) or len(pts) <= max_points:
        return pts if isinstance(pts, list) else []
    step = max(1, len(pts) // max_points)
    sel = pts[::step]
    if sel and pts and sel[-1] != pts[-1]:
        sel = list(sel) + [pts[-1]]
    return sel


def _valid_username(u: str) -> bool:
    return bool(USERNAME_RE.match(u))


def _haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6_371_000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def _fetch_author(conn, user_id: str) -> Optional[dict]:
    row = conn.execute("SELECT * FROM users WHERE id = ?", (user_id,)).fetchone()
    return user_public(row) if row else None


def _moderation_state(row) -> str:
    try:
        return row["moderation_state"] or "visible"
    except Exception:
        return "visible"


def _can_view_trail(row, user: Optional[dict]) -> bool:
    """Central visibility + moderation gate for every trail surface."""
    if _moderation_state(row) == "hidden" or row["visibility"] == "hidden":
        return False
    if row["visibility"] == "private":
        return bool(user and user["id"] == row["author_id"])
    return row["visibility"] in ("public", "unlisted")


def _require_viewable_trail(conn, trail_id: str, user: Optional[dict]):
    row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
    if not row or not _can_view_trail(row, user):
        raise HTTPException(404, "Trail not found")
    return row


# ─── Health ────────────────────────────────────────────────────────────────

@app.get("/health")
def health():
    return {"ok": True, "service": "peaks-community", "version": "0.2.0"}


@app.get("/")
def root():
    return {
        "name": "PeaksTracker Community API",
        "docs": "/docs",
        "health": "/health",
        "endpoints": [
            "POST /auth/register",
            "POST /auth/login",
            "GET  /auth/me",
            "GET  /trails",
            "GET  /trails/{id}",
            "POST /trails",
            "POST /trails/{id}/like",
            "POST /trails/{id}/comments",
            "GET  /trails/{id}/gpx",
        ],
    }


# ─── Auth ──────────────────────────────────────────────────────────────────

@app.post("/auth/register")
def register(body: RegisterBody, request: Request):
    # Rate limit: per username+IP and per IP
    ip = get_client_ip(request)
    username = body.username.strip()
    user_ip_key = f"{username.lower()}:{ip}"
    allowed, _ = auth_user_ip_limiter.check(
        user_ip_key, config.RATE_AUTH_USER_IP_PER_MIN
    )
    if not allowed:
        raise HTTPException(429, "Too many registration attempts for this user from this IP")
    allowed, _ = auth_ip_limiter.check(ip, config.RATE_AUTH_IP_PER_MIN)
    if not allowed:
        raise HTTPException(429, "Too many registration attempts from this IP")

    if not _valid_username(username):
        raise HTTPException(400, "Invalid username (3-32 letters/digits/underscore/Persian)")
    display = (body.display_name or username).strip()[:64]
    with get_db() as conn:
        exists = conn.execute(
            "SELECT id FROM users WHERE username = ? COLLATE NOCASE", (username,)
        ).fetchone()
        if exists:
            raise HTTPException(409, "Username already taken")
        uid = new_id()
        ts = now_ms()
        try:
            conn.execute(
                "INSERT INTO users (id, username, display_name, password_hash, created_at) VALUES (?,?,?,?,?)",
                (uid, username, display, hash_password(body.password), ts),
            )
        except sqlite3.IntegrityError:
            # Lost the check-then-insert race against a concurrent registration.
            raise HTTPException(409, "Username already taken") from None
        token = create_access_token(uid, username)
        return {
            "token": token,
            "user": {"id": uid, "username": username, "display_name": display, "created_at": ts},
        }


@app.post("/auth/login")
def login(body: LoginBody, request: Request):
    # Rate limit: per username+IP and per IP
    ip = get_client_ip(request)
    username = body.username.strip().lower()
    user_ip_key = f"{username}:{ip}"
    allowed, _ = auth_user_ip_limiter.check(
        user_ip_key, config.RATE_AUTH_USER_IP_PER_MIN
    )
    if not allowed:
        raise HTTPException(429, "Too many login attempts for this user from this IP")
    allowed, _ = auth_ip_limiter.check(ip, config.RATE_AUTH_IP_PER_MIN)
    if not allowed:
        raise HTTPException(429, "Too many login attempts from this IP")

    with get_db() as conn:
        row = conn.execute(
            "SELECT * FROM users WHERE username = ? COLLATE NOCASE",
            (username,),
        ).fetchone()
        if not row or not verify_password(body.password, row["password_hash"]):
            raise HTTPException(401, "Invalid username or password")
        token = create_access_token(row["id"], row["username"])
        return {"token": token, "user": user_public(row)}


@app.get("/auth/me")
def me(user: dict = Depends(require_user)):
    with get_db() as conn:
        row = conn.execute("SELECT * FROM users WHERE id = ?", (user["id"],)).fetchone()
        if not row:
            raise HTTPException(401, "User not found")
        return user_public(row)


# ─── Trails list / search ──────────────────────────────────────────────────

@app.get("/trails")
def list_trails(
    lat: Optional[float] = None,
    lon: Optional[float] = None,
    radius_m: float = Query(default=config.DEFAULT_NEAR_RADIUS_M, ge=100, le=config.MAX_NEAR_RADIUS_M),
    activity: Optional[str] = None,
    difficulty: Optional[str] = None,
    q: Optional[str] = None,
    author: Optional[str] = None,
    bbox: Optional[str] = Query(default=None, description="minLon,minLat,maxLon,maxLat"),
    include_geometry: bool = Query(default=False, description="Attach downsampled geometry for map"),
    sort: str = Query(
        default="auto",
        description="auto|nearby|popular|recent — auto picks nearby when lat/lon set else popular",
    ),
    limit: int = Query(default=40, ge=1, le=config.MAX_LIST),
    offset: int = Query(default=0, ge=0),
    user: Optional[dict] = Depends(optional_user),
):
    # Moderated trails never appear in lists, including for their author.
    clauses = ["moderation_state = 'visible' AND (visibility = 'public'"]
    params: list[Any] = []
    if user:
        clauses[0] = (
            "moderation_state = 'visible' AND "
            "(visibility = 'public' OR author_id = ?"
        )
        params.append(user["id"])
    clauses[0] += ")"

    if activity:
        clauses.append("activity = ?")
        params.append(activity.lower())
    if difficulty:
        clauses.append("difficulty = ?")
        params.append(difficulty.lower())
    if q:
        clauses.append("(title LIKE ? OR description LIKE ? OR peak_name LIKE ?)")
        like = f"%{q.strip()}%"
        params.extend([like, like, like])
    if author:
        clauses.append(
            "author_id IN (SELECT id FROM users WHERE username = ? COLLATE NOCASE)"
        )
        params.append(author.strip())

    if bbox:
        try:
            parts = [float(x) for x in bbox.split(",")]
            if len(parts) != 4:
                raise ValueError
            min_lon, min_lat, max_lon, max_lat = parts
            clauses.append(
                "min_lon <= ? AND max_lon >= ? AND min_lat <= ? AND max_lat >= ?"
            )
            params.extend([max_lon, min_lon, max_lat, min_lat])
        except ValueError:
            raise HTTPException(400, "bbox must be minLon,minLat,maxLon,maxLat")

    sort_key = (sort or "auto").lower().strip()
    if sort_key not in ("auto", "nearby", "popular", "recent"):
        raise HTTPException(400, "sort must be auto|nearby|popular|recent")
    if sort_key == "auto":
        sort_key = "nearby" if lat is not None and lon is not None else "popular"

    where = " AND ".join(clauses)
    if sort_key == "popular":
        order_sql = "ORDER BY likes_count DESC, comments_count DESC, created_at DESC"
    elif sort_key == "recent":
        order_sql = "ORDER BY created_at DESC"
    else:
        # nearby: fetch recent-ish then sort in Python by distance
        order_sql = "ORDER BY created_at DESC"

    fetch_n = limit * 3 if (sort_key == "nearby" and lat is not None) else limit
    sql = f"SELECT * FROM trails WHERE {where} {order_sql} LIMIT ? OFFSET ?"
    params_q = list(params) + [fetch_n, offset if sort_key != "nearby" else 0]

    with get_db() as conn:
        rows = conn.execute(sql, params_q).fetchall()
        items = []
        for row in rows:
            if lat is not None and lon is not None and row["start_lat"] is not None:
                dist = _haversine_m(lat, lon, row["start_lat"], row["start_lon"])
                if sort_key == "nearby" and dist > radius_m:
                    continue
            else:
                dist = None
            author_obj = _fetch_author(conn, row["author_id"])
            item = trail_summary(row, author_obj)
            if dist is not None:
                item["distance_from_me_m"] = dist
            if include_geometry:
                item["geometry"] = _downsample_geometry(
                    row["geometry_json"], config.MAP_GEOMETRY_MAX_POINTS
                )
            items.append(item)
            if len(items) >= limit and sort_key != "nearby":
                break

        if sort_key == "nearby" and lat is not None and lon is not None:
            items.sort(key=lambda x: x.get("distance_from_me_m") or 1e18)
            items = items[offset : offset + limit]
        elif sort_key == "popular":
            # already ordered by SQL; keep
            items = items[:limit]
        else:
            items = items[:limit]

        return {"count": len(items), "sort": sort_key, "items": items}


@app.get("/trails/{trail_id}")
def get_trail(
    trail_id: str,
    request: Request,
    user: Optional[dict] = Depends(optional_user),
):
    with get_db() as conn:
        row = _require_viewable_trail(conn, trail_id, user)
        author_obj = _fetch_author(conn, row["author_id"])
        liked = False
        if user:
            liked = (
                conn.execute(
                    "SELECT 1 FROM trail_likes WHERE trail_id = ? AND user_id = ?",
                    (trail_id, user["id"]),
                ).fetchone()
                is not None
            )
        photos = conn.execute(
            "SELECT id, path, created_at FROM trail_photos WHERE trail_id = ? ORDER BY created_at",
            (trail_id,),
        ).fetchall()
        detail = trail_detail(row, author_obj, liked=liked)
        detail["photos"] = [
            {
                "id": p["id"],
                "url": _abs_url(request, f"/files/photos/{Path(p['path']).name}"),
                "created_at": p["created_at"],
            }
            for p in photos
        ]
        return detail


@app.get("/trails/{trail_id}/gpx")
def download_gpx(trail_id: str, user: Optional[dict] = Depends(optional_user)):
    with get_db() as conn:
        row = _require_viewable_trail(conn, trail_id, user)
        gpx_path = row["gpx_path"]
        if not gpx_path:
            raise HTTPException(404, "No GPX on file")
        path = Path(gpx_path)
        if not path.is_file():
            # try relative under GPX_DIR
            path = config.GPX_DIR / Path(gpx_path).name
        if not path.is_file():
            raise HTTPException(404, "GPX file missing")
        return FileResponse(
            path,
            media_type="application/gpx+xml",
            filename=f"{row['title'][:40].replace(' ', '_')}.gpx",
        )


@app.post("/trails")
async def create_trail(
    request: Request,
    title: str = Form(...),
    description: str = Form(""),
    activity: str = Form("hiking"),
    difficulty: str = Form("moderate"),
    visibility: str = Form("public"),
    peak_name: Optional[str] = Form(None),
    gpx: UploadFile = File(...),
    user: dict = Depends(require_user),
):
    # Rate limit: per user
    allowed, _ = trail_create_limiter.check(
        f"user:{user['id']}", config.RATE_TRAIL_CREATE_USER_PER_MIN
    )
    if not allowed:
        raise HTTPException(429, "Too many trail creation attempts")

    activity = activity.lower().strip()
    difficulty = difficulty.lower().strip()
    visibility = visibility.lower().strip()
    if activity not in ACTIVITIES:
        raise HTTPException(400, f"activity must be one of {sorted(ACTIVITIES)}")
    if difficulty not in DIFFICULTIES:
        raise HTTPException(400, f"difficulty must be one of {sorted(DIFFICULTIES)}")
    if visibility not in AUTHOR_VISIBILITIES:
        raise HTTPException(400, f"visibility must be one of {sorted(AUTHOR_VISIBILITIES)}")

    raw = await _read_upload_capped(gpx, config.MAX_GPX_BYTES)
    if len(raw) < 50:
        raise HTTPException(400, "GPX empty or too small")

    try:
        parsed = parse_gpx(raw)
    except Exception as e:
        raise HTTPException(400, f"Invalid GPX: {e}") from e
    if len(parsed.points) < 2:
        raise HTTPException(400, "GPX needs at least 2 track points")

    trail_id = new_id()
    gpx_name = f"{trail_id}.gpx"
    gpx_full = config.GPX_DIR / gpx_name

    geom = points_to_json(parsed.points)
    ts = now_ms()
    final_title = (title.strip() or parsed.name or "Trail")[:200]

    with get_db() as conn:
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
                trail_id,
                user["id"],
                final_title,
                (description or "")[:8000],
                activity,
                difficulty,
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
                (peak_name or None),
                json.dumps(geom, ensure_ascii=False),
                str(gpx_full),
                visibility,
                ts,
                ts,
            ),
        )
        row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
        author_obj = _fetch_author(conn, user["id"])
        detail = trail_detail(row, author_obj)

    # Persist the GPX file only after the trail row is committed, so a failed
    # insert cannot leave an orphan file behind.
    gpx_full.write_bytes(raw)
    return detail


@app.patch("/trails/{trail_id}")
def update_trail(trail_id: str, body: TrailMetaUpdate, user: dict = Depends(require_user)):
    with get_db() as conn:
        row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
        if not row:
            raise HTTPException(404, "Trail not found")
        if row["author_id"] != user["id"]:
            raise HTTPException(403, "Not your trail")
        fields = []
        params: list[Any] = []
        if body.title is not None:
            fields.append("title = ?")
            params.append(body.title.strip()[:200])
        if body.description is not None:
            fields.append("description = ?")
            params.append(body.description[:8000])
        if body.activity is not None:
            if body.activity.lower() not in ACTIVITIES:
                raise HTTPException(400, "bad activity")
            fields.append("activity = ?")
            params.append(body.activity.lower())
        if body.difficulty is not None:
            if body.difficulty.lower() not in DIFFICULTIES:
                raise HTTPException(400, "bad difficulty")
            fields.append("difficulty = ?")
            params.append(body.difficulty.lower())
        if body.visibility is not None:
            if body.visibility.lower() not in AUTHOR_VISIBILITIES:
                raise HTTPException(400, "bad visibility")
            fields.append("visibility = ?")
            params.append(body.visibility.lower())
        if body.peak_name is not None:
            fields.append("peak_name = ?")
            params.append(body.peak_name[:200] if body.peak_name else None)
        if not fields:
            raise HTTPException(400, "No fields to update")
        fields.append("updated_at = ?")
        params.append(now_ms())
        params.append(trail_id)
        conn.execute(f"UPDATE trails SET {', '.join(fields)} WHERE id = ?", params)
        row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
        return trail_detail(row, _fetch_author(conn, user["id"]))


@app.delete("/trails/{trail_id}")
def delete_trail(trail_id: str, user: dict = Depends(require_user)):
    with get_db() as conn:
        row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
        if not row:
            raise HTTPException(404, "Trail not found")
        if row["author_id"] != user["id"]:
            raise HTTPException(403, "Not your trail")
        if row["gpx_path"]:
            p = Path(row["gpx_path"])
            if p.is_file():
                p.unlink(missing_ok=True)
        photos = conn.execute(
            "SELECT path FROM trail_photos WHERE trail_id = ?", (trail_id,)
        ).fetchall()
        for ph in photos:
            Path(ph["path"]).unlink(missing_ok=True)
        conn.execute("DELETE FROM trails WHERE id = ?", (trail_id,))
        return {"ok": True}


@app.post("/trails/{trail_id}/like")
def like_trail(trail_id: str, user: dict = Depends(require_user)):
    with get_db() as conn:
        _require_viewable_trail(conn, trail_id, user)
        existing = conn.execute(
            "SELECT 1 FROM trail_likes WHERE trail_id = ? AND user_id = ?",
            (trail_id, user["id"]),
        ).fetchone()
        if existing:
            conn.execute(
                "DELETE FROM trail_likes WHERE trail_id = ? AND user_id = ?",
                (trail_id, user["id"]),
            )
            conn.execute(
                "UPDATE trails SET likes_count = CASE WHEN likes_count > 0 THEN likes_count - 1 ELSE 0 END WHERE id = ?",
                (trail_id,),
            )
            liked = False
        else:
            conn.execute(
                "INSERT INTO trail_likes (trail_id, user_id, created_at) VALUES (?,?,?)",
                (trail_id, user["id"], now_ms()),
            )
            conn.execute(
                "UPDATE trails SET likes_count = likes_count + 1 WHERE id = ?",
                (trail_id,),
            )
            liked = True
        likes = conn.execute(
            "SELECT likes_count FROM trails WHERE id = ?", (trail_id,)
        ).fetchone()["likes_count"]
        return {"liked": liked, "likes_count": likes}


@app.get("/trails/{trail_id}/comments")
def list_comments(
    trail_id: str,
    limit: int = Query(50, ge=1, le=100),
    user: Optional[dict] = Depends(optional_user),
):
    with get_db() as conn:
        _require_viewable_trail(conn, trail_id, user)
        rows = conn.execute(
            """
            SELECT c.*, u.username, u.display_name
            FROM trail_comments c
            JOIN users u ON u.id = c.user_id
            WHERE c.trail_id = ?
            ORDER BY c.created_at ASC
            LIMIT ?
            """,
            (trail_id, limit),
        ).fetchall()
        return {
            "items": [
                {
                    "id": r["id"],
                    "body": r["body"],
                    "created_at": r["created_at"],
                    "author": {
                        "id": r["user_id"],
                        "username": r["username"],
                        "display_name": r["display_name"],
                    },
                }
                for r in rows
            ]
        }


@app.post("/trails/{trail_id}/comments")
def add_comment(trail_id: str, body: CommentBody, user: dict = Depends(require_user)):
    text = body.body.strip()
    if not text:
        raise HTTPException(400, "Empty comment")
    with get_db() as conn:
        _require_viewable_trail(conn, trail_id, user)
        cid = new_id()
        ts = now_ms()
        conn.execute(
            "INSERT INTO trail_comments (id, trail_id, user_id, body, created_at) VALUES (?,?,?,?,?)",
            (cid, trail_id, user["id"], text[:2000], ts),
        )
        conn.execute(
            "UPDATE trails SET comments_count = comments_count + 1 WHERE id = ?",
            (trail_id,),
        )
        u = _fetch_author(conn, user["id"])
        return {"id": cid, "body": text[:2000], "created_at": ts, "author": u}


@app.post("/trails/{trail_id}/photos")
async def upload_photo(
    trail_id: str,
    request: Request,
    photo: UploadFile = File(...),
    user: dict = Depends(require_user),
):
    with get_db() as conn:
        row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
        if not row:
            raise HTTPException(404, "Trail not found")
        if row["author_id"] != user["id"]:
            raise HTTPException(403, "Not your trail")
        if _moderation_state(row) == "hidden":
            raise HTTPException(404, "Trail not found")
        raw = await _read_upload_capped(photo, config.MAX_PHOTO_BYTES)
        if len(raw) < 32:
            raise HTTPException(400, "Invalid photo")
        # Photo count caps (per trail / per user) before persisting anything.
        n_trail = conn.execute(
            "SELECT COUNT(*) AS c FROM trail_photos WHERE trail_id = ?", (trail_id,)
        ).fetchone()["c"]
        if n_trail >= config.MAX_PHOTOS_PER_TRAIL:
            raise HTTPException(413, "Photo limit reached for this trail")
        n_user = conn.execute(
            "SELECT COUNT(*) AS c FROM trail_photos WHERE user_id = ?", (user["id"],)
        ).fetchone()["c"]
        if n_user >= config.MAX_PHOTOS_PER_USER:
            raise HTTPException(413, "Photo limit reached for this user")
        # Validate + normalize with Pillow: guarantees a genuinely decodable image
        # and re-encodes to strip any embedded payload / EXIF / polyglot tail.
        from io import BytesIO

        from PIL import Image

        try:
            Image.MAX_IMAGE_PIXELS = config.MAX_IMAGE_PIXELS
            img = Image.open(BytesIO(raw))
            if img.width * img.height > config.MAX_IMAGE_PIXELS:
                raise HTTPException(413, "Image dimensions too large")
            img.load()
            if img.format not in ("JPEG", "PNG", "WEBP"):
                raise HTTPException(400, "Only JPEG/PNG supported")
            out = BytesIO()
            if img.format == "JPEG":
                img.convert("RGB").save(out, "JPEG", quality=88)
                ext = ".jpg"
            else:
                img.save(out, "PNG", optimize=True)
                ext = ".png"
            normalized = out.getvalue()
        except HTTPException:
            raise
        except Exception:
            raise HTTPException(400, "Invalid or corrupted image")
        if len(normalized) <= 32:
            raise HTTPException(400, "Invalid image")
        if len(normalized) > config.MAX_PHOTO_BYTES:
            raise HTTPException(413, "Photo too large")
        pid = new_id()
        fname = f"{trail_id}_{pid}{ext}"
        full = config.PHOTO_DIR / fname
        full.write_bytes(normalized)
        ts = now_ms()
        conn.execute(
            "INSERT INTO trail_photos (id, trail_id, user_id, path, created_at) VALUES (?,?,?,?,?)",
            (pid, trail_id, user["id"], str(full), ts),
        )
        return {
            "id": pid,
            "url": _abs_url(request, f"/files/photos/{fname}"),
            "created_at": ts,
        }


@app.get("/files/photos/{filename}")
def download_photo(filename: str, user: Optional[dict] = Depends(optional_user)):
    """Serve a trail photo only if its trail passes the central gate."""
    safe_name = Path(filename).name
    if safe_name != filename:
        raise HTTPException(404, "Photo not found")
    with get_db() as conn:
        photo = conn.execute(
            """
            SELECT p.path, t.*
            FROM trail_photos p JOIN trails t ON t.id = p.trail_id
            WHERE p.path LIKE ?
            """,
            (f"%/{safe_name}",),
        ).fetchone()
        # Exact basename match (LIKE above is only a candidate filter).
        if not photo or Path(photo["path"]).name != safe_name:
            raise HTTPException(404, "Photo not found")
        if not _can_view_trail(photo, user):
            raise HTTPException(404, "Photo not found")
        path = Path(photo["path"])
        if not path.is_file():
            path = config.PHOTO_DIR / safe_name
        if not path.is_file():
            raise HTTPException(404, "Photo not found")
        media = "image/png" if safe_name.lower().endswith(".png") else "image/jpeg"
        return FileResponse(path, media_type=media)


@app.get("/users/{username}/trails")
def user_trails(username: str, limit: int = Query(40, ge=1, le=100)):
    with get_db() as conn:
        u = conn.execute(
            "SELECT * FROM users WHERE username = ? COLLATE NOCASE", (username,)
        ).fetchone()
        if not u:
            raise HTTPException(404, "User not found")
        rows = conn.execute(
            """
            SELECT * FROM trails
            WHERE author_id = ? AND visibility = 'public' AND moderation_state = 'visible'
            ORDER BY created_at DESC LIMIT ?
            """,
            (u["id"], limit),
        ).fetchall()
        author_obj = user_public(u)
        return {
            "user": author_obj,
            "items": [trail_summary(r, author_obj) for r in rows],
        }


# ─── Reports (moderation) ──────────────────────────────────────────────────

@app.post("/trails/{trail_id}/report")
def report_trail(
    trail_id: str,
    body: ReportBody,
    request: Request,
    user: dict = Depends(require_user),
):
    """Authenticated, deduplicated, rate-limited report.

    Anonymous/repeat reports can no longer hide a trail: auto-hide needs
    reports from distinct authenticated users, and each user has at most
    one open report per trail (enforced in code and by a unique index).
    """
    reason = body.reason.lower().strip()
    if reason not in REPORT_REASONS:
        raise HTTPException(400, f"reason must be one of {sorted(REPORT_REASONS)}")
    ip = get_client_ip(request)
    allowed, _ = report_user_limiter.check(
        f"user:{user['id']}", config.RATE_REPORT_USER_PER_MIN
    )
    if not allowed:
        raise HTTPException(429, "Too many reports")
    allowed, _ = report_ip_limiter.check(ip, config.RATE_REPORT_IP_PER_MIN)
    if not allowed:
        raise HTTPException(429, "Too many reports from this IP")
    with get_db() as conn:
        row = _require_viewable_trail(conn, trail_id, user)
        existing = conn.execute(
            "SELECT id FROM trail_reports WHERE trail_id = ? AND user_id = ? AND status = 'open'",
            (trail_id, user["id"]),
        ).fetchone()
        open_count = conn.execute(
            "SELECT COUNT(DISTINCT user_id) AS c FROM trail_reports "
            "WHERE trail_id = ? AND status = 'open' AND user_id IS NOT NULL",
            (trail_id,),
        ).fetchone()["c"]
        if existing:
            return {
                "ok": True,
                "report_id": existing["id"],
                "open_reports": open_count,
                "duplicate": True,
            }
        rid = new_id()
        ts = now_ms()
        try:
            conn.execute(
                """
                INSERT INTO trail_reports (id, trail_id, user_id, reason, details, status, created_at)
                VALUES (?,?,?,?,?,'open',?)
                """,
                (rid, trail_id, user["id"], reason, (body.details or "")[:2000], ts),
            )
        except sqlite3.IntegrityError:
            existing = conn.execute(
                "SELECT id FROM trail_reports WHERE trail_id = ? AND user_id = ? AND status = 'open'",
                (trail_id, user["id"]),
            ).fetchone()
            return {
                "ok": True,
                "report_id": existing["id"] if existing else rid,
                "open_reports": open_count,
                "duplicate": True,
            }
        open_count = conn.execute(
            "SELECT COUNT(DISTINCT user_id) AS c FROM trail_reports "
            "WHERE trail_id = ? AND status = 'open' AND user_id IS NOT NULL",
            (trail_id,),
        ).fetchone()["c"]
        if open_count >= config.REPORT_AUTO_HIDE_DISTINCT_USERS:
            conn.execute(
                "UPDATE trails SET moderation_state = 'hidden', updated_at = ? WHERE id = ?",
                (ts, trail_id),
            )
        return {"ok": True, "report_id": rid, "open_reports": open_count, "duplicate": False}


@app.get("/admin/reports")
def admin_list_reports(
    status: str = Query(default="open"),
    limit: int = Query(default=50, ge=1, le=200),
    _: None = Depends(_require_admin),
):
    with get_db() as conn:
        rows = conn.execute(
            """
            SELECT r.*, t.title AS trail_title, t.visibility AS trail_visibility, t.moderation_state AS trail_moderation_state
            FROM trail_reports r
            JOIN trails t ON t.id = r.trail_id
            WHERE r.status = ?
            ORDER BY r.created_at DESC
            LIMIT ?
            """,
            (status, limit),
        ).fetchall()
        return {
            "count": len(rows),
            "items": [
                {
                    "id": r["id"],
                    "trail_id": r["trail_id"],
                    "trail_title": r["trail_title"],
                    "trail_visibility": r["trail_visibility"],
                    "trail_moderation_state": r["trail_moderation_state"],
                    "user_id": r["user_id"],
                    "reason": r["reason"],
                    "details": r["details"],
                    "status": r["status"],
                    "created_at": r["created_at"],
                }
                for r in rows
            ],
        }


@app.post("/admin/trails/{trail_id}/visibility")
def admin_set_visibility(
    trail_id: str,
    body: AdminVisibilityBody,
    _: None = Depends(_require_admin),
):
    vis = body.visibility.lower().strip()
    if vis not in VISIBILITIES:
        raise HTTPException(400, f"visibility must be one of {sorted(VISIBILITIES)}")
    with get_db() as conn:
        row = conn.execute("SELECT id FROM trails WHERE id = ?", (trail_id,)).fetchone()
        if not row:
            raise HTTPException(404, "Trail not found")
        ts = now_ms()
        if vis == "hidden":
            # Moderation hide; author visibility is preserved untouched.
            conn.execute(
                "UPDATE trails SET moderation_state = 'hidden', updated_at = ? WHERE id = ?",
                (ts, trail_id),
            )
            conn.execute(
                "UPDATE trail_reports SET status = 'resolved' WHERE trail_id = ? AND status = 'open'",
                (trail_id,),
            )
            row = conn.execute("SELECT visibility FROM trails WHERE id = ?", (trail_id,)).fetchone()
            return {
                "ok": True,
                "id": trail_id,
                "visibility": row["visibility"],
                "moderation_state": "hidden",
            }
        conn.execute(
            "UPDATE trails SET visibility = ?, moderation_state = 'visible', updated_at = ? WHERE id = ?",
            (vis, ts, trail_id),
        )
        return {"ok": True, "id": trail_id, "visibility": vis, "moderation_state": "visible"}


@app.delete("/admin/trails/{trail_id}")
def admin_delete_trail(trail_id: str, _: None = Depends(_require_admin)):
    with get_db() as conn:
        row = conn.execute("SELECT * FROM trails WHERE id = ?", (trail_id,)).fetchone()
        if not row:
            raise HTTPException(404, "Trail not found")
        if row["gpx_path"]:
            Path(row["gpx_path"]).unlink(missing_ok=True)
        for ph in conn.execute(
            "SELECT path FROM trail_photos WHERE trail_id = ?", (trail_id,)
        ).fetchall():
            Path(ph["path"]).unlink(missing_ok=True)
        conn.execute("DELETE FROM trails WHERE id = ?", (trail_id,))
        return {"ok": True}


@app.post("/admin/reports/{report_id}/resolve")
def admin_resolve_report(report_id: str, _: None = Depends(_require_admin)):
    with get_db() as conn:
        row = conn.execute(
            "SELECT id FROM trail_reports WHERE id = ?", (report_id,)
        ).fetchone()
        if not row:
            raise HTTPException(404, "Report not found")
        conn.execute(
            "UPDATE trail_reports SET status = 'resolved' WHERE id = ?",
            (report_id,),
        )
        return {"ok": True}


# Avoid 500 noise on missing favicon
@app.get("/favicon.ico")
def favicon():
    return JSONResponse(status_code=204, content=None)
