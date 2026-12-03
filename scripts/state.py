#!/usr/bin/env python3
"""Tiny helper to keep BUILD_STATE.json honest.  Usage:
  python scripts/state.py phase P1 done "notes"
  python scripts/state.py note "last session note"
  python scripts/state.py add completed|next_steps|decisions|known_issues "text"
  python scripts/state.py set status in_progress
"""
import json, sys, datetime, pathlib
p = pathlib.Path(__file__).resolve().parent.parent / "BUILD_STATE.json"
d = json.loads(p.read_text())
a = sys.argv[1:]
if a[0] == "phase":
    for lst in (d["phases"], d["queue"]):
        for it in lst:
            if it["id"] == a[1]:
                it["status"] = a[2]
                if len(a) > 3: it["notes"] = a[3]
    if a[2] == "in_progress": d["current_phase"] = a[1]
elif a[0] == "note": d["last_session_note"] = a[1]
elif a[0] == "add": d[a[1]].append(a[2])
elif a[0] == "set": d[a[1]] = a[2]
elif a[0] == "clear": d[a[1]] = []
d["last_updated"] = datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds")
p.write_text(json.dumps(d, indent=2, ensure_ascii=False) + "\n")
