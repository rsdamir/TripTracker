# PeaksTracker Community API

Wikiloc-style trail catalog backend for PeaksTracker.

- **Stack:** FastAPI · SQLite · JWT · local GPX/photo files
- **Default bind:** `127.0.0.1:8787` (localhost only, behind a reverse proxy)
- **Public HTTPS:** **`https://peaks.doona.online/`** (Caddy + Let's Encrypt)
- **Data dir:** `server/data/` (DB + uploads) — easy to copy when migrating hosts

## Quick start

```bash
cd server
./run.sh
# or:
# .venv/bin/uvicorn app.main:app --host 127.0.0.1 --port 8787
```

Docs: http://HOST:8787/docs  
Health: http://HOST:8787/health

## Demo data (development only)

Seeding is manual and never runs on server start or in production:

```bash
PEAKS_SEED_DEMO=1 PEAKS_DEMO_PASSWORD='<choose-a-long-password>' .venv/bin/python seed.py
```

## Main endpoints

| Method | Path | Auth |
|--------|------|------|
| POST | `/auth/register` | — |
| POST | `/auth/login` | — |
| GET | `/auth/me` | JWT |
| GET | `/trails?lat=&lon=&radius_m=&include_geometry=1&…` | optional |
| GET | `/trails/{id}` | optional |
| POST | `/trails` (multipart: gpx + meta) | JWT |
| GET | `/trails/{id}/gpx` | optional |
| POST | `/trails/{id}/like` | JWT |
| POST | `/trails/{id}/comments` | JWT |
| POST | `/trails/{id}/report` | optional |
| GET | `/admin/reports` | `X-Admin-Token` |
| POST | `/admin/trails/{id}/visibility` | `X-Admin-Token` |
| DELETE | `/admin/trails/{id}` | `X-Admin-Token` |

### Admin

Set the admin token out of band via `PEAKS_ADMIN_TOKEN`; never commit or publish it.

```bash
./scripts/admin.sh reports
./scripts/admin.sh hide <trail_id>
./scripts/admin.sh unhide <trail_id>
./scripts/admin.sh delete <trail_id>
```

Trails auto-hide after **5 open reports**.

### Nginx reverse proxy

```bash
# after apt install nginx
sudo cp nginx/peaks-community.conf /etc/nginx/sites-available/peaks-community
sudo ln -sf /etc/nginx/sites-available/peaks-community /etc/nginx/sites-enabled/
# disable default site if it conflicts:
# sudo rm -f /etc/nginx/sites-enabled/default
sudo nginx -t && sudo systemctl reload nginx
```

TLS: point a domain at this host, then `certbot --nginx -d your.domain` and uncomment the SSL block in the nginx config.
| POST | `/trails/{id}/photos` | JWT |

## Env

| Var | Default |
|-----|---------|
| `PEAKS_PORT` | `8787` |
| `PEAKS_HOST` | `127.0.0.1` |
| `PEAKS_DATA_DIR` | `./data` |
| `PEAKS_JWT_SECRET` | auto file in data dir |
| `PEAKS_JWT_EXPIRE_DAYS` | `30` |

## Migrate later

1. Copy `server/data/` (DB + GPX/photos) to new host.
2. Set `PEAKS_JWT_SECRET` to the same value (or copy `data/.jwt_secret`).
3. Point Android `PEAKS_API_BASE_URL` at the new host.
