"""Runs inside the user's Railway container (started by the app).
Env: GUILD_UID, BOT_COUNT, GLORY_REGION (BD/IND), GLORY_BIO, MHX_ACCOUNTS (json, optional),
     MHX_TTL (seconds, 0 = no limit), MHX_RW_TOKEN + MHX_PID (used to delete this project when the time is over)."""
import os, sys, json, time, builtins, runpy, threading, urllib.request

D = os.path.dirname(os.path.abspath(__file__))
os.environ["GLORY_DATA_DIR"] = D          # main.py / br_engine.py / zx_reg.py all read + write in this one folder
os.chdir(D); sys.path.insert(0, D)

accs = os.environ.get("MHX_ACCOUNTS", "").strip()
if accs:
    try:
        json.loads(accs); open(os.path.join(D, "accounts.json"), "w", encoding="utf-8").write(accs)
    except Exception:
        accs = ""

# the engine's console wizard asks: Guild ID -> (saved accounts? y) or (how many new accounts?)
_answers = [os.environ.get("GUILD_UID", "").strip() or "0", "y" if accs else os.environ.get("BOT_COUNT", "4")]
_lock = threading.Lock()
def _input(prompt=""):
    with _lock:
        if _answers:
            a = _answers.pop(0); print(str(prompt) + a, flush=True); return a
    raise EOFError          # the engine treats EOF as "use the default"
builtins.input = _input

def _stats():               # one line every 15 s, the app reads it from the Railway logs
    while True:
        time.sleep(15)
        try:
            m = sys.modules.get("br_engine")
            live = len(getattr(m, "_BG_MATCHES", ()) or ()); done = int(getattr(m, "GLORY_COUNT", 0) or 0)
            print("MHXSTAT " + json.dumps({"matches": done + live, "live": live, "done": done}), flush=True)
        except Exception:
            pass
threading.Thread(target=_stats, daemon=True).start()

def _ttl():                 # time is over -> delete the whole project, even if the phone app is closed
    ttl = int(os.environ.get("MHX_TTL", "0") or 0)
    if ttl <= 0: return
    time.sleep(ttl)
    try:
        req = urllib.request.Request("https://backboard.railway.com/graphql/v2",
            data=json.dumps({"query": "mutation($id:String!){projectDelete(id:$id)}", "variables": {"id": os.environ["MHX_PID"]}}).encode(),
            headers={"Authorization": "Bearer " + os.environ["MHX_RW_TOKEN"], "Content-Type": "application/json", "User-Agent": "mhx-glory/1.0"})
        urllib.request.urlopen(req, timeout=30)
    except Exception:
        pass
    os._exit(0)
threading.Thread(target=_ttl, daemon=True).start()

runpy.run_module("main", run_name="__main__")
