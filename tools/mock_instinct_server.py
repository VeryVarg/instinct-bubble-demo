#!/usr/bin/env python3
"""
Stand-in for the Instinct API, for testing the app's LIVE mode before real keys exist.
It also documents the exact request/response shape the app uses today.

  Text :  POST /v1/messages   JSON  {"user_id": "...", "message": "..."}      -> {"reply": "..."}
  Voice:  POST /v1/voice      multipart: user_id, duration_ms, audio (m4a)     -> {"reply": "..."}
  Auth :  header "Authorization: Bearer <key>" (enforced only if INSTINCT_API_KEY is set)

Run (Python 3.8+, standard library only):
    python3 tools/mock_instinct_server.py            # listens on 0.0.0.0:8787
    INSTINCT_API_KEY=secret python3 tools/mock_instinct_server.py

Voice notes that arrive are saved to tools/received/ so you can play them and confirm the audio really got through.
"""
import json
import os
import re
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(os.environ.get("PORT", "8787"))
API_KEY = os.environ.get("INSTINCT_API_KEY", "")
OUT_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "received")


def parse_multipart(body: bytes, content_type: str) -> dict:
    """Minimal multipart/form-data parser: returns {field_name: (filename_or_None, bytes)}."""
    match = re.search(r'boundary="?([^";]+)"?', content_type)
    if not match:
        return {}
    delimiter = b"--" + match.group(1).encode()
    fields = {}
    for chunk in body.split(delimiter):
        head, sep, data = chunk.partition(b"\r\n\r\n")
        if not sep:
            continue  # preamble or the closing "--"
        if data.endswith(b"\r\n"):
            data = data[:-2]  # exactly one CRLF precedes the next delimiter
        name = re.search(rb'name="([^"]*)"', head)
        filename = re.search(rb'filename="([^"]*)"', head)
        if name:
            fields[name.group(1).decode()] = (
                filename.group(1).decode() if filename else None,
                data,
            )
    return fields


class Handler(BaseHTTPRequestHandler):
    def _send(self, code: int, payload: dict) -> None:
        raw = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_POST(self) -> None:
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length)

        if API_KEY and self.headers.get("Authorization") != f"Bearer {API_KEY}":
            self._send(401, {"error": "bad or missing API key"})
            return

        if self.path == "/v1/messages":
            try:
                data = json.loads(body or b"{}")
            except json.JSONDecodeError:
                self._send(400, {"error": "body must be JSON"})
                return
            message = str(data.get("message", ""))
            print(f"[text ] user={data.get('user_id')} message={message!r}")
            self._send(200, {"reply": f"[mock server] you said: {message}"})

        elif self.path == "/v1/voice":
            fields = parse_multipart(body, self.headers.get("Content-Type", ""))
            audio = fields.get("audio")
            if not audio:
                self._send(400, {"error": "missing 'audio' part"})
                return
            os.makedirs(OUT_DIR, exist_ok=True)
            path = os.path.join(OUT_DIR, f"voice_{int(time.time())}.m4a")
            with open(path, "wb") as f:
                f.write(audio[1])
            duration = fields.get("duration_ms", (None, b"?"))[1].decode(errors="replace")
            user = fields.get("user_id", (None, b"?"))[1].decode(errors="replace")
            print(f"[voice] user={user} duration_ms={duration} bytes={len(audio[1])} saved={path}")
            self._send(
                200,
                {"reply": f"[mock server] received {len(audio[1]) // 1024 or 1} KB of audio ({duration} ms). Saved on the server."},
            )

        else:
            self._send(404, {"error": f"unknown path {self.path}"})

    def log_message(self, fmt, *args):  # quieter default logging
        pass


if __name__ == "__main__":
    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    print(f"Mock Instinct listening on :{PORT}  (auth {'ON' if API_KEY else 'off'})")
    print("In the app: turn OFF mock mode, set Base URL to http://<this-machine-ip>:%d" % PORT)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
