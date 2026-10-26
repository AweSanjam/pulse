#!/usr/bin/env python3
"""Pulse laptop companion, reachable from the phone over Tailscale.

GET  /api/ping   health check
GET  /api/raw    Mobvoi dashboard export (stress, skin temp, respiration, sleep reports...) in the app's format
POST /api/ask    {"question", "context"} -> {"answer"} via Claude Code in headless mode, with every tool disabled

Binds only to localhost (for `adb reverse` over USB) and this machine's Tailscale address,
so nothing is exposed on the LAN. Standard library only.
"""
import json
import os
import subprocess
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RAW = os.path.join(BASE, "data", "raw")
PORT = 8787
SERIES = {"heart_rate": "heart_rate", "pressure": "stress", "blood_oxygen": "spo2", "respiration_rate": "resp",
          "skin_temperature": "skin_temp", "delta_step": "steps", "delta_calorie": "kcal"}
SYSTEM = ("You are the coach inside Pulse, a WHOOP-style app for a TicWatch Pro 5. Recovery is 0-100 "
          "(67+ green, 34-66 yellow, under 34 red), strain is 0-21. Answer from the data given, cite numbers, "
          "be specific and practical, at most ~150 words. Plain text only: no markdown, no asterisks; use short paragraphs or \"- \" bullets. You are not a doctor.")

_cache = {"mtime": None, "body": b""}


def raw_payload():
    pts_path = os.path.join(RAW, "mobvoi_points_60d.json")
    sleep_path = os.path.join(RAW, "mobvoi_sleep_60d.psv")
    mtime = max(os.path.getmtime(p) for p in (pts_path, sleep_path))
    if _cache["mtime"] == mtime:
        return _cache["body"]
    out = {v: [] for v in SERIES.values()}
    for typ, start, _end, _fp, _iv, sv in json.load(open(pts_path)):
        if typ in SERIES and sv:
            try:
                out[SERIES[typ]].append([start // 1000, float(sv.split(",")[0])])
            except ValueError:
                pass
    for v in out.values():
        v.sort()
    sleeps = []
    with open(sleep_path) as f:
        head = f.readline().strip().split("|")
        for line in f:
            r = dict(zip(head, line.strip().split("|")))
            sleeps.append({"start": int(r["start"]), "end": int(r["end"]), "stages": [],
                           "totals": [int(r["deep_s"]), int(r["rem_s"]), int(r["light_s"]), int(r["awake_s"])]})
    out["sleeps"] = sorted(sleeps, key=lambda s: s["start"])
    _cache.update(mtime=mtime, body=json.dumps(out).encode())
    return _cache["body"]


def ask_claude(question, context):
    prompt = f"{context}\n\nQuestion: {question}"
    r = subprocess.run(["claude", "-p", "--tools", "", "--append-system-prompt", SYSTEM, prompt],
                       capture_output=True, text=True, timeout=170, cwd=BASE)
    return r.stdout.strip() or r.stderr.strip() or "No answer."


class Handler(BaseHTTPRequestHandler):
    def send(self, code, body, ctype="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path == "/api/ping":
            self.send(200, b'{"ok":true}')
        elif self.path == "/api/raw":
            self.send(200, raw_payload())
        else:
            self.send(404, b'{"error":"not found"}')

    def do_POST(self):
        if self.path != "/api/ask":
            return self.send(404, b'{"error":"not found"}')
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        try:
            answer = ask_claude(body.get("question", ""), body.get("context", ""))
            self.send(200, json.dumps({"answer": answer}).encode())
        except subprocess.TimeoutExpired:
            self.send(504, b'{"error":"timeout"}')


def tailscale_ip():
    try:
        return subprocess.run(["tailscale", "ip", "-4"], capture_output=True, text=True, timeout=5).stdout.split()[0]
    except Exception:
        return None


if __name__ == "__main__":
    hosts = ["127.0.0.1"] + ([ip] if (ip := tailscale_ip()) else [])
    servers = [ThreadingHTTPServer((h, PORT), Handler) for h in hosts]
    for s in servers[1:]:
        threading.Thread(target=s.serve_forever, daemon=True).start()
    print("Pulse companion on " + ", ".join(f"http://{h}:{PORT}" for h in hosts), flush=True)
    servers[0].serve_forever()
