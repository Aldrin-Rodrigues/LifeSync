#!/bin/bash
set -e
cd "$(dirname "$0")/.."
set -a
source .env
set +a
# HOST/PORT come from .env (sourced above) so the bind address matches what
# server/config.py reads. Set HOST to the laptop's Tailscale address to let
# the phone sync — per architecture.md the server binds to the Tailscale
# interface only, never 0.0.0.0, so nothing is exposed to the local network.
# Defaults to loopback, which is emulator-only (reachable via 10.0.2.2).
exec .venv/bin/uvicorn server.main:app --host "${HOST:-127.0.0.1}" --port "${PORT:-8000}"
