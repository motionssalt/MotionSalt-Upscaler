#!/usr/bin/env python3
"""Black-box test of a DEPLOYED rendezvous Worker (auth, throttling, URL change, last words, privacy)."""
import hashlib
import json
import sys
import time
import urllib.error
import urllib.request
import uuid


def proof(token):
    return hashlib.sha256(("msu-rv-v1:" + token).encode()).hexdigest()


def call(base, method, sid, bearer=None, body=None):
    # an explicit User-Agent: Cloudflare edge rules can reject the default Python-urllib one
    h = {"Content-Type": "application/json", "User-Agent": "MotionSalt-Upscaler-rv-test/1"}
    if bearer:
        h["Authorization"] = "Bearer " + bearer
    data = json.dumps(body).encode() if body is not None else None
    last = ""
    for attempt in range(12):
        req = urllib.request.Request(f"{base}/v1/s/{sid}", method=method, headers=h, data=data)
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                status, raw = r.status, r.read()
        except urllib.error.HTTPError as e:
            status, raw = e.code, e.read()
        except urllib.error.URLError as e:
            last = f"network: {e.reason}"
            time.sleep(5)
            continue
        try:
            return status, json.loads(raw or b"{}")
        except ValueError:
            last = f"HTTP {status} non-JSON: {raw[:160]!r}"   # route not propagated yet, or an edge page
            if status == 429:
                time.sleep(11)
            else:
                time.sleep(5)
    raise SystemExit("Worker not usable: " + last)


def check(cond, msg):
    print(("PASS " if cond else "FAIL ") + msg)
    if not cond:
        check.failed = True
check.failed = False


def main(base):
    base = base.rstrip("/")
    sid = "t" + uuid.uuid4().hex[:14]
    good, other = proof("token-" + sid), proof("other-" + sid)
    s, _ = call(base, "GET", "unknownunknown", good)
    check(s == 403, "unknown id -> 403")
    s, r = call(base, "PUT", sid, good, {"url": "https://one.trycloudflare.com", "diag": {"busy": True, "n": 1}})
    check(s == 200 and r.get("first"), "first registration")
    s, r = call(base, "GET", sid, good)
    check(s == 200 and r["url"] == "https://one.trycloudflare.com" and r["diag"]["n"] == 1, "GET with proof returns url+diag")
    s, r = call(base, "GET", sid, other)
    check(s == 403 and r == {"error": "forbidden"}, "wrong proof -> 403, nothing revealed")
    s, r = call(base, "GET", sid)
    check(s == 403, "no proof -> 403")
    s, r = call(base, "PUT", sid, other, {"url": "https://evil.trycloudflare.com"})
    check(s == 403, "PUT with another proof -> 403")
    s, r = call(base, "PUT", sid, good, {"diag": {"busy": True, "n": 2}})
    check(s == 200 and r.get("stored") is False, "diag inside 10 min with same job state is throttled (not written to KV)")
    s, r = call(base, "PUT", sid, good, {"diag": {"busy": False, "job": None, "n": 3}})
    check(s == 200 and r.get("stored") is True and r.get("job_changed") is True, "job finish written immediately")
    s, r = call(base, "PUT", sid, good, {"diag": {"busy": True, "job": {"id": "j1"}, "n": 4}})
    check(s == 200 and r.get("stored") is True and r.get("job_changed") is True, "job start written immediately")
    s, r = call(base, "PUT", sid, good, {"url": "https://two.trycloudflare.com"})
    check(s == 200 and r.get("url_changed") is True, "URL change stored immediately")
    s, r = call(base, "PUT", sid, good, {"diag": {"final": True, "reason": "sigterm", "busy": True}})
    check(s == 200 and r.get("stored") is True, "last words always stored")
    s, r = call(base, "GET", sid, good)
    check(s == 200 and r["url"] == "https://two.trycloudflare.com" and r["diag"]["reason"] == "sigterm"
          and r["updated_at"] <= r["last_heartbeat_at"], "GET shows new url, last words and timestamps")
    check(abs(r["server_time"] - time.time() * 1000) < 120_000, "server_time is sane")
    s, r = call(base, "PUT", sid, good, {"url": "http://insecure.example.com"})
    check(s == 400, "non-https url rejected")
    s, r = call(base, "PUT", sid, good, {"diag": {"vitals": [{"t": 1}]}})
    check(s == 400, "per-second vitals rejected by Worker")
    s, r = call(base, "PUT", sid, good, {"pad": "x" * 9000})
    check(s == 413, "oversize body rejected")
    sys.exit(1 if check.failed else 0)


if __name__ == "__main__":
    main(sys.argv[1])
