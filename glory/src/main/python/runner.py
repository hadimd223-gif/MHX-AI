"""MHX GLORY BOT runner.
Started from Kotlin (Chaquopy). It replaces the interactive terminal wizard of main.py:
  1. console asks  "Enter your Guild UID"
  2. the command box sends the Guild UID  -> the bots of the selected plan (4 / 8 / 12) start at once
  3. everything main.py prints is captured, cleaned and handed to the app console (polled with get_logs)
No account is ever generated here: only the Guest UID / Password pairs added by the user in the app are used."""
import os, sys, re, json, time, threading, asyncio, collections, importlib, traceback

_ANSI = re.compile(r"\x1b\[[0-9;?]*[A-Za-z]|\x1b[()][0-9A-B]")
_BOX_ONLY = re.compile(r"^[\s╔╗╚╝║═─│┌┐└┘├┤┬┴┼▓░█▒■▪•·\-_=+|]*$")

_lock = threading.Lock()
_logs = collections.deque(maxlen=4000)
_seq = 0
_state = "IDLE"          # IDLE | WAIT_GUILD | RUNNING | STOPPING
_accounts = []           # [{"uid","password","region"}]
_count = 4
_guild = ""
_started_at = 0.0
_loop = None
_thread = None
_data_dir = ""
_ready = False


def _push(line):
    global _seq
    line = _ANSI.sub("", line).replace("\r", "").rstrip()
    if not line.strip() or _BOX_ONLY.match(line):
        return
    with _lock:
        _seq += 1
        _logs.append({"i": _seq, "t": time.strftime("%H:%M:%S"), "m": line.strip()})


class _Out:
    def __init__(self):
        self.buf = ""

    def write(self, s):
        if not isinstance(s, str):
            s = str(s)
        self.buf += s
        while "\n" in self.buf:
            ln, self.buf = self.buf.split("\n", 1)
            for part in ln.split("\r"):
                if part.strip():
                    _push(part)
        if len(self.buf) > 4000:
            _push(self.buf)
            self.buf = ""
        return len(s)

    def flush(self):
        pass

    def isatty(self):
        return False

    def fileno(self):
        raise OSError("no fileno")


def sys_msg(text):
    _push("[SYSTEM] " + text)


def init(data_dir):
    """Called once when the app/service starts."""
    global _ready, _data_dir
    if _ready:
        return
    _data_dir = data_dir
    os.makedirs(data_dir, exist_ok=True)
    os.environ["GLORY_DATA_DIR"] = data_dir
    os.environ["PYTHONUNBUFFERED"] = "1"
    sys.stdout = _Out()
    sys.stderr = _Out()
    if data_dir not in sys.path:
        sys.path.insert(0, data_dir)
    _ready = True
    prompt()


def prompt():
    global _state
    _state = "WAIT_GUILD"
    sys_msg("MHX GLORY BOT ready.")
    sys_msg("ENTER YOUR GUILD UID  (type it in the command box below and press send)")


def configure(accounts_json, count):
    """accounts_json: JSON list of {uid, password, region}; count: 4 / 8 / 12 (already checked by the server)."""
    global _accounts, _count
    try:
        lst = json.loads(accounts_json) if accounts_json else []
    except Exception:
        lst = []
    clean = []
    for a in lst:
        u, p = str(a.get("uid", "")).strip(), str(a.get("password", "")).strip()
        if u and p:
            r = str(a.get("region", "BD")).strip().upper() or "BD"
            clean.append({"uid": u, "password": p, "region": r if r in ("BD", "IND") else "BD"})
    _accounts = clean
    try:
        _count = max(4, min(12, int(count)))
    except Exception:
        _count = 4
    _count -= _count % 4
    return len(clean)


def get_logs(since):
    since = int(since or 0)
    with _lock:
        out = [x for x in _logs if x["i"] > since]
        last = _seq
    return json.dumps({"last": last, "state": _state, "guild": _guild,
                       "up": int(time.time() - _started_at) if _state == "RUNNING" else 0,
                       "lines": out}, ensure_ascii=False)


def status():
    return json.dumps({"state": _state, "guild": _guild, "bots": _count,
                       "accounts": len(_accounts)})


def clear_logs():
    with _lock:
        _logs.clear()


def command(text):
    """One line typed in the command box."""
    text = (text or "").strip()
    if not text:
        return
    _push("> " + text)
    low = text.lower()
    if low in ("stop", "/stop"):
        stop()
        return
    if low in ("restart", "/restart"):
        restart()
        return
    if low in ("clear", "/clear"):
        clear_logs()
        return
    if low in ("help", "/help", "?"):
        sys_msg("Commands: <guild uid> = start bots | stop | restart | clear | status")
        return
    if low in ("status", "/status"):
        sys_msg("state=%s guild=%s bots=%d accounts=%d" % (_state, _guild or "-", _count, len(_accounts)))
        return
    if _state == "WAIT_GUILD":
        if not text.isdigit():
            sys_msg("Guild UID must be digits only. ENTER YOUR GUILD UID again.")
            return
        start(text)
        return
    if _state == "RUNNING":
        sys_msg("Bots are already running for guild %s. Use  stop  or  restart." % _guild)
    else:
        sys_msg("Please wait...")


def start(guild=None):
    global _state, _guild, _thread
    if _state == "RUNNING" or _state == "STOPPING":
        return
    if guild:
        _guild = str(guild)
    if not _guild:
        prompt()
        return
    if len(_accounts) < _count:
        sys_msg("Not enough accounts: %d/%d. Add %d more Guest UID + Password in the account (red) button, then try again." % (
            len(_accounts), _count, _count - len(_accounts)))
        _state = "WAIT_GUILD"
        return
    _state = "RUNNING"
    _thread = threading.Thread(target=_worker, name="glory-main", daemon=True)
    _thread.start()


def _purge():
    for m in ("main", "br_engine", "tricks", "homor_rudp", "message_ids", "zx_reg",
              "ZXFF_pb2", "ZXTeam_pb2", "thunderFF_pb2", "reqClan_pb2", "infoClan_pb2"):
        sys.modules.pop(m, None)


def _worker():
    global _loop, _state, _started_at
    _started_at = time.time()
    try:
        accs = [{"uid": a["uid"], "password": a["password"], "region": a["region"],
                 "clan_id": _guild, "account_id": a["uid"], "name": "GL_" + a["uid"][-4:]}
                for a in _accounts[:_count]]
        _purge()
        sys_msg("Loading engine ...")
        m = importlib.import_module("main")
        try:
            m.br_engine.MAX_CONCURRENT_MATCHES = 0
        except Exception:
            pass
        guild = _guild

        def _wizard():          # replaces the terminal wizard: no account creation, no questions
            return "SKIP", accs, guild
        m._mini_terminal_wizard = _wizard
        sys.argv = ["main.py"]
        sys_msg("Guild %s  |  %d bots  |  %d squad(s) -> starting ..." % (guild, len(accs), max(1, len(accs) // 4)))
        _loop = asyncio.new_event_loop()
        asyncio.set_event_loop(_loop)
        _loop.run_until_complete(m.main())
    except asyncio.CancelledError:
        pass
    except BaseException:
        _push("[ERROR] " + traceback.format_exc().strip().splitlines()[-1])
        for ln in traceback.format_exc().strip().splitlines()[-6:-1]:
            _push("        " + ln)
    finally:
        try:
            if _loop:
                for t in asyncio.all_tasks(_loop):
                    t.cancel()
                _loop.run_until_complete(asyncio.sleep(0.2))
                _loop.close()
        except Exception:
            pass
        _loop = None
        _purge()
        was = _state
        sys_msg("Bots stopped.")
        _state = "WAIT_GUILD"
        if was != "STOPPING":
            pass
        sys_msg("ENTER YOUR GUILD UID to start again (or type  restart  to reuse %s)." % (_guild or "-"))


def stop():
    global _state
    if _state != "RUNNING":
        sys_msg("Nothing is running.")
        return
    _state = "STOPPING"
    sys_msg("Stopping ...")
    lp = _loop
    if lp is not None:
        def _cancel():
            for t in asyncio.all_tasks(lp):
                t.cancel()
        try:
            lp.call_soon_threadsafe(_cancel)
        except Exception:
            pass


def restart():
    g = _guild
    if _state == "RUNNING":
        stop()
        for _ in range(60):
            if _state != "STOPPING" and _state != "RUNNING":
                break
            time.sleep(0.25)
    if g:
        sys_msg("Restarting guild %s ..." % g)
        start(g)
    else:
        prompt()
