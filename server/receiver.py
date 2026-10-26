"""One-shot local receiver: the Mobvoi web page POSTs its JSON here (127.0.0.1 only)."""
import http.server, os, sys, time
OUT = os.path.expanduser("~/VITALS/data/raw")

class H(http.server.BaseHTTPRequestHandler):
    def cors(self):
        self.send_header("Access-Control-Allow-Origin", "https://h.mobvoi.com")
        self.send_header("Access-Control-Allow-Methods", "POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type")
        self.send_header("Access-Control-Allow-Private-Network", "true")
    def do_OPTIONS(self):
        self.send_response(204); self.cors(); self.end_headers()
    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0)); body = self.rfile.read(n)
        name = os.path.basename(self.path.strip("/")) or f"dump_{int(time.time())}"
        with open(os.path.join(OUT, name + ".json"), "wb") as f: f.write(body)
        self.send_response(200); self.cors(); self.end_headers(); self.wfile.write(b"ok")

http.server.ThreadingHTTPServer(("127.0.0.1", 8799), H).serve_forever()
