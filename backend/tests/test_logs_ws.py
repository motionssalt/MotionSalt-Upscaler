def _collect_ws(client, after, until_seq):
    out = []
    with client.websocket_connect(f"/api/v1/stream?after={after}&token=" + client.headers["Authorization"][7:]) as ws:
        hello = ws.receive_json()
        assert hello["kind"] == "hello"
        while True:
            m = ws.receive_json()
            if m.get("kind") == "ping":
                continue
            out.append(m)
            if m["seq"] >= until_seq:
                break
    return hello, out


def test_ws_and_rest_agree(client, ctx):
    for i in range(40):
        ctx.bus.info("setup", "weights", f"line {i}")
    last = ctx.bus.last_seq
    _, ws_events = _collect_ws(client, 0, last)
    rest, after = [], 0
    while True:
        r = client.get(f"/api/v1/logs?after={after}&limit=7").json()
        rest += r["events"]
        if not r["has_more"]:
            break
        after = r["events"][-1]["seq"]
    assert [e["seq"] for e in ws_events] == [e["seq"] for e in rest] == list(range(1, last + 1))
    assert ws_events == rest


def test_reconnect_resumes_after_seq_without_gap_or_dupe(client, ctx):
    for i in range(10):
        ctx.bus.info("app", "t", f"a{i}")
    _, first = _collect_ws(client, 0, 6)
    seen = first[-1]["seq"]
    assert seen == 6
    for i in range(5):
        ctx.bus.info("app", "t", f"b{i}")
    last = ctx.bus.last_seq
    _, second = _collect_ws(client, seen, last)
    assert second[0]["seq"] == seen + 1
    assert [e["seq"] for e in second] == list(range(seen + 1, last + 1))


def test_ws_live_events_after_replay(client, ctx):
    ctx.bus.info("app", "t", "old")
    tok = ctx.token
    with client.websocket_connect("/api/v1/stream?after=0&token=" + tok) as ws:
        ws.receive_json()
        assert ws.receive_json()["message"] == "old"
        ctx.bus.info("app", "t", "live one")
        assert ws.receive_json()["message"] == "live one"


def test_rest_long_poll_returns_when_event_arrives(client, ctx):
    import threading, time
    last = ctx.bus.last_seq
    threading.Timer(0.4, lambda: ctx.bus.info("app", "t", "wake")).start()
    t0 = time.time()
    r = client.get(f"/api/v1/logs?after={last}&wait=5").json()
    assert 0.3 < time.time() - t0 < 3
    assert r["events"][0]["message"] == "wake"


def test_rest_long_poll_times_out_empty(client, ctx):
    import time
    t0 = time.time()
    r = client.get(f"/api/v1/logs?after={ctx.bus.last_seq}&wait=0.5").json()
    assert r["events"] == [] and time.time() - t0 >= 0.45
