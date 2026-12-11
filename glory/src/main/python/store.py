"""One shared token cache for main.py and br_engine.py.
Reads come from memory; writes are merged and flushed on a background timer, so the asyncio loop never waits on disk."""
import json, os, threading

_DELAY = 1.0
_lock = threading.Lock()       # protects the fields below
_io = threading.Lock()         # one writer at a time
_data = {}                     # path -> live dict
_pending = {}                  # path -> snapshot waiting to be written
_timers = {}


def _hook(d):
    if len(d) == 1 and "__bytes_hex__" in d:
        try:
            return bytes.fromhex(d["__bytes_hex__"])
        except (TypeError, ValueError):
            return b""
    return d


def _default(o):
    if isinstance(o, (bytes, bytearray)):
        return {"__bytes_hex__": bytes(o).hex()}
    raise TypeError("not serializable: %s" % type(o))


def load(path):
    with _lock:
        d = _data.get(path)
        if d is None:
            try:
                with open(path, "r", encoding="utf-8") as f:
                    d = json.load(f, object_hook=_hook)
                if not isinstance(d, dict):
                    d = {}
            except (OSError, ValueError):
                d = {}
            _data[path] = d
        return d


def save(path, cache):
    """Call from the thread that owns `cache`; the snapshot is taken here, the disk write happens later."""
    snap = {k: (dict(v) if isinstance(v, dict) else v) for k, v in cache.items()}
    with _lock:
        _data[path] = cache
        _pending[path] = snap
        if path not in _timers:
            t = _timers[path] = threading.Timer(_DELAY, flush, args=(path,))
            t.daemon = True
            t.start()


def flush(path=None):
    with _io:
        with _lock:
            paths = [path] if path else list(_pending)
            work = []
            for p in paths:
                t = _timers.pop(p, None)
                if t:
                    t.cancel()
                if p in _pending:
                    work.append((p, _pending.pop(p)))
        for p, snap in work:
            try:
                with open(p + ".tmp", "w", encoding="utf-8") as f:
                    json.dump(snap, f, separators=(",", ":"), default=_default)
                os.replace(p + ".tmp", p)
            except (OSError, TypeError, ValueError) as e:
                print("[CACHE] save failed: %s" % e)


def reset():
    """Forget everything (used before the account files are deleted)."""
    with _io, _lock:
        for t in _timers.values():
            t.cancel()
        _timers.clear()
        _pending.clear()
        _data.clear()
