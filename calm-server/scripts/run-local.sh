#!/usr/bin/env bash
# Run calm-server on this Mac, listening on localhost AND the Tailscale IP only
# (not on the LAN / 0.0.0.0). One process, two sockets. Ctrl-C to stop.
set -euo pipefail
cd "$(dirname "$0")/.."

TS_IP="${CALM_TAILSCALE_IP:-}"
if [[ -z "$TS_IP" ]]; then
  if command -v tailscale >/dev/null 2>&1; then
    TS_IP="$(tailscale ip -4 2>/dev/null | head -n1 || true)"
  elif [[ -x /Applications/Tailscale.app/Contents/MacOS/Tailscale ]]; then
    TS_IP="$(/Applications/Tailscale.app/Contents/MacOS/Tailscale ip -4 2>/dev/null | head -n1 || true)"
  fi
fi
TS_IP="${TS_IP:-100.124.253.88}"

export CALM_HOST="127.0.0.1,${TS_IP}"
export CALM_PORT="${CALM_PORT:-8787}"

exec uv run --frozen python -m calm_server.serve
