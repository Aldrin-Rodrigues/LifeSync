#!/bin/bash
set -e
cd "$(dirname "$0")/.."
set -a
source .env
set +a
exec .venv/bin/uvicorn server.main:app --host 127.0.0.1 --port 8000
