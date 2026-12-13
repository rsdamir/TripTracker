#!/usr/bin/env bash
# Start PeaksTracker community API on this host.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

if [[ ! -d .venv ]]; then
  python3 -m venv .venv
  .venv/bin/pip install -q -r requirements.txt
fi

export PEAKS_HOST="${PEAKS_HOST:-127.0.0.1}"
export PEAKS_PORT="${PEAKS_PORT:-8787}"
export PEAKS_DATA_DIR="${PEAKS_DATA_DIR:-$ROOT/data}"

# NOTE: demo seeding is intentionally NOT run on start. It is a manual,
# development-only step (see seed.py) and must never run in production.

exec .venv/bin/uvicorn app.main:app \
  --host "$PEAKS_HOST" \
  --port "$PEAKS_PORT" \
  --proxy-headers \
  --forwarded-allow-ips='127.0.0.1'
