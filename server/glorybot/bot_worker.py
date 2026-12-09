"""One MHX GLORY BOT engine process (one per user). Started by server.py, never by hand.
stdin  : one JSON command per line   {"op": "configure|command|start|clear|quit", ...}
stdout : one JSON event per line     {"ev": "log|state|clear", ...}
When the server closes stdin (server stopped / bot killed) this process exits by itself."""
import sys, os, json, threading, time

_real = sys.stdout
_wl = threading.Lock()


def emit(o):
    try:
        with _wl:
            _real.write(json.dumps(o, ensure_ascii=False) + "\n")
            _real.flush()
    except Exception:
        pass


here = os.path.dirname(os.path.abspath(__file__))
if here not in sys.path:
    sys.path.insert(0, here)
data_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "data")

# Optional outgoing proxy (env GLORY_PROXY=http://user:pass@host:port). Free Fire gives a guest account its REGION from the IP that
# creates it: a host in Europe makes EUROPE accounts that can not join a BD / IND guild. Use a Bangladesh / India proxy to fix that.
_px = os.environ.get("GLORY_PROXY", "").strip()
_px_bad = ""
if _px:
    try:
        from urllib.parse import urlparse
        _u = urlparse(_px)
        if _u.scheme not in ("http", "https") or not _u.hostname or not _u.port or _u.hostname.lower() in ("host", "ip", "proxy"):
            raise ValueError("bad")
    except Exception:
        _px_bad, _px = _px, ""
if _px:
    for _k in ("HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "http_proxy", "https_proxy", "all_proxy"):
        os.environ[_k] = _px
    os.environ["NO_PROXY"] = os.environ["no_proxy"] = "127.0.0.1,localhost"
    try:
        import aiohttp
        _orig_init = aiohttp.ClientSession.__init__

        def _init(self, *a, **k):
            k.setdefault("trust_env", True)
            _orig_init(self, *a, **k)
        aiohttp.ClientSession.__init__ = _init
    except Exception:
        pass

import runner  # noqa: E402

runner.set_sink(lambda rec: emit({"ev": "log", "t": rec["t"], "m": rec["m"]}))
runner.init(data_dir)
if _px_bad:
    runner.sys_msg("GLORY_PROXY is not a valid address, so it is IGNORED. Use a real one, e.g. http://1.2.3.4:8080 or http://user:pass@1.2.3.4:8080 (numbers, not the words host/port).")
elif _px:
    runner.sys_msg("Outgoing proxy is ON.")


def _ticker():
    while True:
        try:
            j = json.loads(runner.get_logs(1 << 60))
            emit({"ev": "state", "state": j["state"], "guild": j["guild"], "up": j["up"]})
        except Exception:
            pass
        time.sleep(1)


def _bg(fn, *a):
    threading.Thread(target=lambda: fn(*a), daemon=True).start()


threading.Thread(target=_ticker, daemon=True).start()

for raw in sys.stdin:
    try:
        c = json.loads(raw)
    except Exception:
        continue
    op = c.get("op")
    try:
        if op == "configure":
            runner.configure(c.get("acc") or "[]", c.get("count") or 4, c.get("cfg") or "{}")
        elif op == "command":
            _bg(runner.command, str(c.get("text") or ""))
        elif op == "start":
            _bg(runner.start)
        elif op == "clear":
            emit({"ev": "clear", "r": runner.clear_accounts()})
        elif op == "quit":
            break
    except Exception as e:
        emit({"ev": "log", "t": time.strftime("%H:%M:%S"), "m": "[ERROR] " + str(e)[:200]})
os._exit(0)
