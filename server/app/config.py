"""Runtime configuration for PeaksTracker community API."""
from __future__ import annotations

import os
import secrets
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
DATA_DIR = Path(os.environ.get("PEAKS_DATA_DIR", BASE_DIR / "data"))
DB_PATH = DATA_DIR / "peaks.db"
UPLOAD_DIR = DATA_DIR / "uploads"
GPX_DIR = UPLOAD_DIR / "gpx"
PHOTO_DIR = UPLOAD_DIR / "photos"

# JWT
JWT_SECRET = os.environ.get("PEAKS_JWT_SECRET") or secrets.token_hex(32)
JWT_ALG = "HS256"
JWT_EXPIRE_DAYS = int(os.environ.get("PEAKS_JWT_EXPIRE_DAYS", "30"))

# Bind
HOST = os.environ.get("PEAKS_HOST", "0.0.0.0")
PORT = int(os.environ.get("PEAKS_PORT", "8787"))

# Limits
MAX_GPX_BYTES = 8 * 1024 * 1024  # 8 MiB
MAX_PHOTO_BYTES = 6 * 1024 * 1024
MAX_IMAGE_PIXELS = int(os.environ.get("PEAKS_MAX_IMAGE_PIXELS", str(40_000_000)))
# Tile/DEM proxy: per-object upstream cap + total on-disk cache cap.
MAX_TILE_BYTES = int(os.environ.get("PEAKS_MAX_TILE_BYTES", str(2 * 1024 * 1024)))
MAX_DEM_BYTES = int(os.environ.get("PEAKS_MAX_DEM_BYTES", str(4 * 1024 * 1024)))
TILE_CACHE_MAX_BYTES = int(os.environ.get("PEAKS_TILE_CACHE_MAX_BYTES", str(512 * 1024 * 1024)))
DEM_CACHE_MAX_BYTES = int(os.environ.get("PEAKS_DEM_CACHE_MAX_BYTES", str(512 * 1024 * 1024)))
RATE_PROXY_IP_PER_MIN = int(os.environ.get("PEAKS_RATE_PROXY_IP_PER_MIN", "1200"))
DEFAULT_NEAR_RADIUS_M = 50_000
MAX_NEAR_RADIUS_M = 500_000
MAX_LIST = 100
MAP_GEOMETRY_MAX_POINTS = 80

# Rate limiting
# Auth (login/register): per user+IP and per IP
RATE_AUTH_USER_IP_PER_MIN = int(os.environ.get("PEAKS_RATE_AUTH_USER_IP_PER_MIN", "10"))
RATE_AUTH_IP_PER_MIN = int(os.environ.get("PEAKS_RATE_AUTH_IP_PER_MIN", "50"))
# Trail creation: per user
RATE_TRAIL_CREATE_USER_PER_MIN = int(os.environ.get("PEAKS_RATE_TRAIL_CREATE_USER_PER_MIN", "20"))
# Reports: authenticated, deduplicated, and rate-limited per user and IP.
RATE_REPORT_USER_PER_MIN = int(os.environ.get("PEAKS_RATE_REPORT_USER_PER_MIN", "10"))
RATE_REPORT_IP_PER_MIN = int(os.environ.get("PEAKS_RATE_REPORT_IP_PER_MIN", "30"))
REPORT_AUTO_HIDE_DISTINCT_USERS = int(os.environ.get("PEAKS_REPORT_AUTO_HIDE_DISTINCT_USERS", "5"))
# Photo upload: per user per trail and per user total
MAX_PHOTOS_PER_TRAIL = int(os.environ.get("PEAKS_MAX_PHOTOS_PER_TRAIL", "20"))
MAX_PHOTOS_PER_USER = int(os.environ.get("PEAKS_MAX_PHOTOS_PER_USER", "100"))
# Public host allowlist for absolute URLs (prevents host-header poisoning).
PEAKS_PUBLIC_HOST = os.environ.get("PEAKS_PUBLIC_HOST", "").strip()
ALLOWED_HOST_SUFFIXES = tuple(
    s.strip()
    for s in os.environ.get(
        "PEAKS_ALLOWED_HOST_SUFFIXES", "peaks.doona.online,.doona.online"
    ).split(",")
    if s.strip()
)


def allowed_host(requested: str, fallback: str) -> str:
    """Return a host that is safe to embed in absolute URLs.

    Only loopback/private hosts and hosts matching the allowlist survive;
    anything else (spoofed X-Forwarded-Host / Host) falls back to the env
    public host or the client address instead of being echoed.
    """
    h = (requested or "").strip()
    # tolerate scheme/prefixed values
    h = h.split("/")[-1].strip()
    if not h:
        return fallback or "localhost"
    if h.startswith("[") and "]" in h:  # ipv6 literal [::1]
        h = h[h.index("[") + 1 : h.index("]")]
    elif ":" in h:
        h = h.rsplit(":", 1)[0]
    low = h.lower()
    if low in ("localhost", "localtest.me") or low.startswith(("127.", "10.", "192.168.")):
        return h
    if low.startswith("172."):
        try:
            second = int(low.split(".")[1])
            if 16 <= second <= 31:
                return h
        except (IndexError, ValueError):
            pass
    if PEAKS_PUBLIC_HOST and low == PEAKS_PUBLIC_HOST.lower():
        return PEAKS_PUBLIC_HOST
    if any(low == s.lower() or low.endswith("." + s.lower()) for s in ALLOWED_HOST_SUFFIXES):
        return h
    return PEAKS_PUBLIC_HOST or fallback or "localhost"

# Admin moderation token (header X-Admin-Token). Empty = admin routes disabled.
ADMIN_TOKEN = os.environ.get("PEAKS_ADMIN_TOKEN", "").strip()

# Persist secret across restarts when possible
_SECRET_FILE = DATA_DIR / ".jwt_secret"
_ADMIN_FILE = DATA_DIR / ".admin_token"


def load_or_create_admin_token() -> str:
    """Env wins; else reuse file; else generate for first-run convenience."""
    env = os.environ.get("PEAKS_ADMIN_TOKEN", "").strip()
    if env:
        return env
    ensure_dirs()
    if _ADMIN_FILE.exists():
        val = _ADMIN_FILE.read_text(encoding="utf-8").strip()
        if val:
            return val
    val = secrets.token_urlsafe(24)
    _ADMIN_FILE.write_text(val, encoding="utf-8")
    try:
        _ADMIN_FILE.chmod(0o600)
    except OSError:
        pass
    return val


def ensure_dirs() -> None:
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    GPX_DIR.mkdir(parents=True, exist_ok=True)
    PHOTO_DIR.mkdir(parents=True, exist_ok=True)


def load_or_create_jwt_secret() -> str:
    """Use env secret, else reuse file secret, else generate + save.

    In production (PEAKS_ENV=production or ENV=production), a missing
    PEAKS_JWT_SECRET is a hard error — auto-generated secrets rotate on
    every restart, invalidating all issued tokens.
    """
    env = os.environ.get("PEAKS_JWT_SECRET")
    is_prod = (
        os.environ.get("PEAKS_ENV", "").lower() == "production"
        or os.environ.get("ENV", "").lower() == "production"
    )
    if not env and is_prod:
        raise RuntimeError(
            "PEAKS_JWT_SECRET must be set in production. "
            "Generate one with: python -c \"import secrets; print(secrets.token_hex(32))\""
        )
    if env:
        return env
    ensure_dirs()
    if _SECRET_FILE.exists():
        val = _SECRET_FILE.read_text(encoding="utf-8").strip()
        if val:
            return val
    val = secrets.token_hex(32)
    _SECRET_FILE.write_text(val, encoding="utf-8")
    try:
        _SECRET_FILE.chmod(0o600)
    except OSError:
        pass
    return val
