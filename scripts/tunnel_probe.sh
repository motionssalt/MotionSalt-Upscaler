#!/usr/bin/env bash
# Short-lived probe of THIS project's tunnel providers against a trivial local HTTP server.
# Prints raw (non-secret) provider output so the URL formats can be pinned. No secrets involved.
set -u
OUT="${1:-probe.txt}"; : > "$OUT"
log() { echo "$*" | tee -a "$OUT"; }
python3 -m http.server 8765 --bind 127.0.0.1 >/dev/null 2>&1 &
SRV=$!
sleep 1
ARCH=$(uname -m); case "$ARCH" in x86_64) A=amd64;; aarch64) A=arm64;; *) A=amd64;; esac
curl -fsSL -o /tmp/cloudflared "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-$A" && chmod +x /tmp/cloudflared
log "cloudflared: $(/tmp/cloudflared --version 2>&1 | head -1)"
SSHO="-T -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ServerAliveInterval=30 -o ServerAliveCountMax=3 -o ExitOnForwardFailure=yes -o ConnectTimeout=15"

try() {  # name, command...
  local name="$1"; shift
  local f; f=$(mktemp)
  log; log "=== $name"
  ( tail -f /dev/null | timeout 75 "$@" >"$f" 2>&1 ) &
  local pid=$!
  local url=""
  for i in $(seq 1 40); do
    sleep 1
    url=$(sed 's/\x1b\[[0-9;?]*[ -\/]*[@-~]//g' "$f" | grep -oE 'https://[A-Za-z0-9.-]+\.[a-z]{2,}[A-Za-z0-9./_-]*' | grep -vE 'github.com|cloudflare.com/|pinggy.io/(docs|pricing)|localhost.run/docs|developers\.' | head -1)
    [ -n "$url" ] && break
  done
  log "url_found=[$url] after ${i}s"
  if [ -n "$url" ]; then
    for k in 1 2 3 4 5 6 7 8; do
      code=$(curl -sS -m 15 -o /tmp/body -w '%{http_code}' "$url/" 2>>"$OUT") || code=curlfail
      log "GET $url/ -> $code (try $k)"
      [ "$code" = 200 ] && break
      sleep 4
    done
    log "body head: $(head -c 200 /tmp/body | tr '\n' ' ')"
  fi
  log "--- raw output (first 30 lines, ANSI stripped)"
  sed 's/\x1b\[[0-9;?]*[ -\/]*[@-~]//g' "$f" | head -30 | tee -a "$OUT"
  pkill -P $pid 2>/dev/null; pkill -f "timeout 75" 2>/dev/null; pkill -f "cloudflared tunnel" 2>/dev/null; pkill -f "ssh .*(pinggy|localhost.run|serveo)" 2>/dev/null
  wait $pid 2>/dev/null
  sleep 2
}

log "== network probe (msu.tunnel_diag)"
python3 - <<'PY' 2>&1 | tee -a "$OUT"
import sys, json
sys.path.insert(0, "backend")
from msu.tunnel_diag import probe_network, format_probe
print("\n".join(format_probe(probe_network())))
PY

try cloudflared-http2 /tmp/cloudflared tunnel --url http://127.0.0.1:8765 --no-autoupdate --protocol http2 --edge-ip-version 4
try cloudflared-quic  /tmp/cloudflared tunnel --url http://127.0.0.1:8765 --no-autoupdate --protocol quic
try pinggy   ssh $SSHO -p 443 -R0:127.0.0.1:8765 free@a.pinggy.io
try localhost.run-22  ssh $SSHO -R 80:127.0.0.1:8765 nokey@localhost.run
try localhost.run-443 ssh $SSHO -p 443 -R 80:127.0.0.1:8765 nokey@localhost.run
try serveo   ssh $SSHO -R 80:127.0.0.1:8765 serveo.net
kill $SRV 2>/dev/null
log; log "probe finished"
