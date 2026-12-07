"""MHX GLORY BOT - automatic account generation has been REMOVED.
This stub only exists so that `import zx_reg` in main.py keeps working.
Accounts (Guest UID + Password) are added by the user inside the app."""
import json, os

THREADS_COUNT = 0
VERBOSE = False
OUT_JSON = os.path.join(os.environ.get("GLORY_DATA_DIR", "."), "accounts.json")


def create_one(*a, **k):
    raise RuntimeError("Automatic account creation is disabled in MHX GLORY BOT. Add your own accounts in the app.")


def save_accounts(accs):
    try:
        with open(OUT_JSON, "w", encoding="utf-8") as f:
            json.dump(accs, f, ensure_ascii=False, indent=2)
    except Exception:
        pass
