"""Runs inside the user's Railway container (started by the app).
Env: GUILD_UID, BOT_COUNT, MHX_CFG (json: name/bio/region/session_min), MHX_ACCOUNTS (json, optional),
     MHX_TTL (seconds), MHX_RW_TOKEN + MHX_PID (this project is deleted when the time is over)."""
import os, sys, json, time, threading, urllib.request

D = os.path.dirname(os.path.abspath(__file__))
os.chdir(D); sys.path.insert(0, D)
_out = sys.__stdout__                        # runner.py captures sys.stdout, we print the Railway log lines ourselves

def emit(s):
    try:
        _out.write(s + "\n"); _out.flush()
    except Exception:
        pass

def delete_project():
    try:
        req = urllib.request.Request("https://backboard.railway.com/graphql/v2",
            data=json.dumps({"query": "mutation($id:String!){projectDelete(id:$id)}", "variables": {"id": os.environ["MHX_PID"]}}).encode(),
            headers={"Authorization": "Bearer " + os.environ["MHX_RW_TOKEN"], "Content-Type": "application/json", "User-Agent": "mhx-glory/1.0"})
        urllib.request.urlopen(req, timeout=30)
    except Exception as e:
        emit("MHX: delete failed %s" % e)
    os._exit(0)

def ttl_guard():                             # hard stop even if everything else hangs
    ttl = int(os.environ.get("MHX_TTL", "0") or 0)
    if ttl > 0:
        time.sleep(ttl); delete_project()
threading.Thread(target=ttl_guard, daemon=True).start()

import runner
runner.init(D)
accs = os.environ.get("MHX_ACCOUNTS", "[]") or "[]"
cfg = os.environ.get("MHX_CFG", "{}") or "{}"
runner.configure(accs, int(os.environ.get("BOT_COUNT", "4") or 4), cfg)
runner.command(os.environ.get("GUILD_UID", "").strip())

seq, started, idle_since = 0, True, None    # the command above already set state RUNNING
while True:
    time.sleep(3)
    try:
        j = json.loads(runner.get_logs(seq))
    except Exception:
        continue
    for ln in j.get("lines", []):
        emit(ln.get("m", ""))
    seq = j.get("last", seq)
    j.pop("lines", None)
    emit("MHXSTATE " + json.dumps(j, ensure_ascii=False))
    if j.get("state") == "RUNNING":
        started, idle_since = True, None
    elif started:                            # stopped (35 min over, stop command or crash) -> clean up the user's Railway
        idle_since = idle_since or time.time()
        if time.time() - idle_since > 25:
            delete_project()
