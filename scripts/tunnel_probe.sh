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

try() {  # name, url-regex, wait-seconds, command...
  local name="$1" rx="$2" wait="$3"; shift 3
  local f; f=$(mktemp)
  log; log "=== $name"
  ( tail -f /dev/null | timeout 140 "$@" >"$f" 2>&1 ) &
  local pid=$!
  local url="" i
  for i in $(seq 1 40); do
    sleep 1
    url=$(sed 's/\x1b\[[0-9;?]*[ -\/]*[@-~]//g' "$f" | grep -oE "$rx" | head -1)
    [ -n "$url" ] && break
  done
  log "url_found=[$url] after ${i}s"
  if [ -n "$url" ]; then
    host=${url#https://}
    t0=$(date +%s)
    for k in $(seq 1 $((wait/3))); do
      sys=$(getent hosts "$host" | head -1 | cut -d' ' -f1)
      cf=$(python3 - "$host" <<'PY'
import socket,sys,struct,random
h=sys.argv[1]
q=struct.pack(">HHHHHH",0x1234,0x0100,1,0,0,0)+b"".join(bytes([len(p)])+p.encode() for p in h.split("."))+b"\x00\x00\x01\x00\x01"
s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);s.settimeout(3)
try:
    s.sendto(q,("1.1.1.1",53));d,_=s.recvfrom(512);rc=d[3]&15;an=struct.unpack(">H",d[6:8])[0]
    print("rcode=%d answers=%d"%(rc,an))
except Exception as e: print("err",e)
PY
)
      code=$(curl -sS -m 10 -o /tmp/body -w '%{http_code}' "$url/" 2>/dev/null) || code=curlfail
      log "t+$(( $(date +%s)-t0 ))s system_dns=[${sys:-none}] cf1.1.1.1=[$cf] GET / -> $code"
      [ "$code" = 200 ] && break
      sleep 3
    done
    log "body head: $(head -c 120 /tmp/body | tr '\n' ' ')"
    ip=$(python3 -c "
import socket,sys
print('')" )
  fi
  log "--- tail of output (ANSI stripped, last 12 lines)"
  sed 's/\x1b\[[0-9;?]*[ -\/]*[@-~]//g' "$f" | tail -12 | cut -c1-200 | tee -a "$OUT"
  pkill -P $pid 2>/dev/null; pkill -f "timeout 140" 2>/dev/null; pkill -f "cloudflared tunnel" 2>/dev/null; pkill -f "ssh .*(pinggy|localhost.run|serveo)" 2>/dev/null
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

CFRX='https://[a-z0-9-]+\.trycloudflare\.com'
try cloudflared-http2-latest "$CFRX" 90 /tmp/cloudflared tunnel --url http://127.0.0.1:8765 --no-autoupdate --protocol http2 --edge-ip-version 4
curl -fsSL -o /tmp/cloudflared-pin "https://github.com/cloudflare/cloudflared/releases/download/2026.3.0/cloudflared-linux-$A" && chmod +x /tmp/cloudflared-pin
log "pinned: $(/tmp/cloudflared-pin --version 2>&1 | head -1)"
try cloudflared-http2-pinned "$CFRX" 90 /tmp/cloudflared-pin tunnel --url http://127.0.0.1:8765 --no-autoupdate --protocol http2 --edge-ip-version 4
try cloudflared-quic "$CFRX" 90 /tmp/cloudflared tunnel --url http://127.0.0.1:8765 --no-autoupdate --protocol quic
try pinggy 'https://[a-z0-9-]+\.(run\.pinggy-free\.link|free\.pinggy\.net)' 45 ssh $SSHO -p 443 -R0:127.0.0.1:8765 free@a.pinggy.io
try localhost.run 'https://[a-z0-9]+\.[a-z]*\.?lhr\.life' 45 ssh $SSHO -R 80:127.0.0.1:8765 nokey@localhost.run
try serveo 'https://[a-z0-9-]+\.serveousercontent\.com' 45 ssh $SSHO -R 80:127.0.0.1:8765 serveo.net
kill $SRV 2>/dev/null
log; log "probe finished"
