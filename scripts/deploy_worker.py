#!/usr/bin/env python3
"""Idempotent deploy of the rendezvous Worker (name msu-rendezvous, KV namespace MSU_RV).

Needs CLOUDFLARE_API_TOKEN and CLOUDFLARE_ACCOUNT_ID in the environment (Actions secrets). Prints only
the public Worker URL; never prints a secret. Writes the URL to worker/DEPLOYED_URL when --write is given.
"""
import json
import os
import sys
import urllib.error
import urllib.request
import uuid

API = "https://api.cloudflare.com/client/v4"
NAME = "msu-rendezvous"
KV_TITLE = "MSU_RV"
SUBDOMAIN_CANDIDATES = ["motionsalt", "motionsalt-msu", "msu-motionsalt"]


def call(method, path, token, data=None, headers=None, raw=None):
    h = {"Authorization": "Bearer " + token}
    body = raw
    if data is not None:
        h["Content-Type"] = "application/json"
        body = json.dumps(data).encode()
    h.update(headers or {})
    req = urllib.request.Request(API + path, data=body, method=method, headers=h)
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return r.status, json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read() or b"{}")
        except ValueError:
            return e.code, {}


def errors(res):
    return "; ".join(f"{e.get('code')}: {e.get('message')}" for e in res.get("errors", []))[:300]


def must(status_res, what):
    status, res = status_res
    if status >= 300 or res.get("success") is False:
        raise SystemExit(f"{what} failed (HTTP {status}) {errors(res)}")
    return res


def ensure_kv(acct, token):
    page = 1
    while True:
        res = must(call("GET", f"/accounts/{acct}/storage/kv/namespaces?per_page=100&page={page}", token), "list KV namespaces")
        for ns in res["result"]:
            if ns["title"] == KV_TITLE:
                return ns["id"]
        if page >= res.get("result_info", {}).get("total_pages", 1):
            break
        page += 1
    res = must(call("POST", f"/accounts/{acct}/storage/kv/namespaces", token, {"title": KV_TITLE}), "create KV namespace")
    return res["result"]["id"]


def ensure_subdomain(acct, token):
    status, res = call("GET", f"/accounts/{acct}/workers/subdomain", token)
    sub = (res.get("result") or {}).get("subdomain") if status < 300 else None
    if sub:
        return sub
    for cand in SUBDOMAIN_CANDIDATES:
        status, res = call("PUT", f"/accounts/{acct}/workers/subdomain", token, {"subdomain": cand})
        if status < 300 and res.get("success"):
            return cand
    raise SystemExit("could not read or register a workers.dev subdomain: " + errors(res))


def upload(acct, token, kv_id, source):
    boundary = "----msu" + uuid.uuid4().hex
    meta = {"main_module": "index.js", "compatibility_date": "2024-11-01",
            "bindings": [{"type": "kv_namespace", "name": "MSU_RV", "namespace_id": kv_id}]}
    parts = []
    def part(name, filename, ctype, content):
        parts.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{name}"; filename="{filename}"\r\n'
                     f'Content-Type: {ctype}\r\n\r\n'.encode() + content + b"\r\n")
    part("metadata", "metadata.json", "application/json", json.dumps(meta).encode())
    part("index.js", "index.js", "application/javascript+module", source)
    body = b"".join(parts) + f"--{boundary}--\r\n".encode()
    must(call("PUT", f"/accounts/{acct}/workers/scripts/{NAME}", token, raw=body,
              headers={"Content-Type": "multipart/form-data; boundary=" + boundary}), "upload Worker script")


def main():
    token, acct = os.environ.get("CLOUDFLARE_API_TOKEN", ""), os.environ.get("CLOUDFLARE_ACCOUNT_ID", "").strip()
    if not token or not acct:
        raise SystemExit("CLOUDFLARE_API_TOKEN / CLOUDFLARE_ACCOUNT_ID are not set")
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    source = open(os.path.join(root, "worker", "src", "index.js"), "rb").read()
    kv_id = ensure_kv(acct, token)
    print("KV namespace", KV_TITLE, "ready")
    upload(acct, token, kv_id, source)
    print("Worker script uploaded")
    sub = ensure_subdomain(acct, token)
    must(call("POST", f"/accounts/{acct}/workers/scripts/{NAME}/subdomain", token,
              {"enabled": True, "previews_enabled": False}), "enable workers.dev route")
    url = f"https://{NAME}.{sub}.workers.dev"
    print("WORKER_URL=" + url)
    if "--write" in sys.argv:
        open(os.path.join(root, "worker", "DEPLOYED_URL"), "w").write(url + "\n")


if __name__ == "__main__":
    main()
