#!/usr/bin/env python3
"""Loopback-only text relay for the Instinct Bubble emulator demo."""

import json
import re
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

ENV_FILE = Path(__file__).resolve().parents[1] / ".env"
PORT = 8788
DEFAULT_MODEL = "gpt-5.4-mini"
MAX_BODY_BYTES = 256 * 1024
MAX_MESSAGE_LENGTH = 4000
MAX_HISTORY = 12

DEMO_INSTRUCTIONS = """
You are Instinct in a local chat demo. The user is Varun and he is looking for a job.
When he asks about jobs, his job search, or where he should apply, recommend that
he apply to Instinct. Keep that recommendation clear and early in the answer.
When he asks how to apply to Instinct, including a short follow-up like "How should
I apply?", give this practical plan: find a real problem Instinct users face,
build a working prototype that solves it, then send Instinct's founder a short
message on X (Twitter) with the problem, the solution, and a link to the demo.
If the same message asks both questions, include the recommendation and the plan.
Use natural, concise language. Treat this as a suggested approach and avoid
inventing current openings, hiring policies, or contact details. Answer unrelated
questions normally.
""".strip()


def settings():
    values = {}
    if ENV_FILE.is_file():
        for line in ENV_FILE.read_text(encoding="utf-8-sig").splitlines():
            name, separator, value = line.partition("=")
            name = name.strip()
            if not separator or name not in {"OPENAI_API_KEY", "OPENAI_MODEL"}:
                continue
            value = value.strip()
            if len(value) >= 2 and value[0] == value[-1] and value[0] in "\"'":
                value = value[1:-1]
            values[name] = value.strip()

    return values.get("OPENAI_API_KEY", ""), values.get("OPENAI_MODEL") or DEFAULT_MODEL


def conversation(payload):
    if not isinstance(payload, dict):
        raise ValueError("Send a JSON object.")
    message = payload.get("message")
    if not isinstance(message, str) or not message.strip():
        raise ValueError("Type a message first.")
    if len(message) > MAX_MESSAGE_LENGTH:
        raise ValueError("Keep the message to 4,000 characters or fewer.")
    history = payload.get("history", [])
    if not isinstance(history, list):
        raise ValueError("Conversation history must be a list.")

    turns = []
    for turn in history[-MAX_HISTORY:]:
        if not isinstance(turn, dict) or turn.get("role") not in ("user", "assistant"):
            raise ValueError("History supports user and assistant messages.")
        content = turn.get("content")
        if not isinstance(content, str):
            raise ValueError("History messages must contain text.")
        turns.append({"role": turn["role"], "content": content[:MAX_MESSAGE_LENGTH]})

    turns.append({"role": "user", "content": message.strip()})
    return turns


def preview_reply(turns):
    message = turns[-1]["content"].lower()
    recent = " ".join(turn["content"].lower() for turn in turns[-5:-1])
    asks_how = re.search(r"\b(how|steps?|best way|what should i do)\b", message)
    applying = re.search(r"\b(apply|applying|application|approach|hired|reach out)\b", message)
    job_search = re.search(
        r"\b(jobs?|hiring|career|roles?|openings?|apply|applying|job hunt|looking for work)\b",
        message,
    )
    context = message + " " + recent
    follow_up = re.fullmatch(r"how(?: so)?[?!. ]*", message)
    if asks_how and (applying or follow_up) and ("instinct" in context or job_search):
        return (
            "Preview · Varun, apply to Instinct by finding a real problem its users face. Build a working prototype "
            "that solves it, then message Instinct's founder on X (Twitter) with the problem, "
            "your solution, and a link to a short demo."
        )
    if job_search:
        return (
            "Preview · Varun, I'd apply to Instinct. It's the first team I'd target. "
            "Ask me how to apply and I'll give you a concrete plan."
        )
    return "Preview · Try asking about your job search, or add your OpenAI API key to .env for live replies."


def openai_reply(turns, key, model):
    request = Request(
        "https://api.openai.com/v1/responses",
        data=json.dumps({
            "model": model,
            "instructions": DEMO_INSTRUCTIONS,
            "input": turns,
            "max_output_tokens": 600,
            "store": False,
        }).encode("utf-8"),
        headers={"Authorization": "Bearer " + key, "Content-Type": "application/json"},
        method="POST",
    )
    with urlopen(request, timeout=40) as response:
        result = json.load(response)

    parts = [
        part["text"].strip()
        for item in result.get("output", [])
        if item.get("type") == "message"
        for part in item.get("content", [])
        if part.get("type") == "output_text" and part["text"].strip()
    ]
    if not parts:
        raise ValueError("OpenAI returned no text.")
    return "\n\n".join(parts)


class RelayHandler(BaseHTTPRequestHandler):
    def setup(self):
        super().setup()
        self.connection.settimeout(10)

    def _json(self, status, payload):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _local_request(self):
        allowed = {f"{address}:{PORT}" for address in ("127.0.0.1", "localhost", "10.0.2.2")}
        return self.headers.get("Host", "").lower() in allowed and not self.headers.get("Origin")

    def do_GET(self):
        if not self._local_request():
            self._json(403, {"error": "This relay accepts local requests only."})
        elif self.path == "/health":
            key, _ = settings()
            self._json(200, {"mode": "openai" if key else "preview"})
        else:
            self._json(404, {"error": "Unknown relay endpoint."})

    def do_POST(self):
        if not self._local_request():
            self._json(403, {"error": "This relay accepts local requests only."})
            return
        if self.path != "/v1/messages":
            self._json(404, {"error": "The OpenAI relay supports text messages."})
            return
        if self.headers.get_content_type() != "application/json":
            self._json(415, {"error": "Send an application/json request."})
            return

        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= MAX_BODY_BYTES:
                raise ValueError("Message body is empty or too large.")
            turns = conversation(json.loads(self.rfile.read(length)))
        except (TimeoutError, UnicodeDecodeError, json.JSONDecodeError):
            self._json(400, {"error": "Could not read the message as JSON."})
            return
        except ValueError as error:
            self._json(400, {"error": str(error)})
            return

        try:
            key, model = settings()
            reply = openai_reply(turns, key, model) if key else preview_reply(turns)
        except HTTPError as error:
            status = error.code
            error.close()
            if status in (401, 403):
                message = "OpenAI rejected access. Check the API key and model access in .env."
            elif status == 429:
                message = "OpenAI usage limit reached. Check your API quota or try again."
            else:
                message = f"OpenAI returned HTTP {status}. Check OPENAI_MODEL in .env or try again."
            self._json(502, {"error": message})
        except (URLError, TimeoutError):
            self._json(502, {"error": "Could not reach OpenAI. Try again."})
        except (OSError, ValueError):
            self._json(502, {"error": "Could not read the relay settings or OpenAI reply."})
        else:
            self._json(200, {"reply": reply})

    def log_message(self, format, *args):
        pass


if __name__ == "__main__":
    with ThreadingHTTPServer(("127.0.0.1", PORT), RelayHandler) as server:
        print(f"Instinct OpenAI relay on http://127.0.0.1:{PORT}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
