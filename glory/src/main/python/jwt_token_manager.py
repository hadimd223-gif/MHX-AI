import asyncio
import json
import os
import time
from typing import Any, Callable, Coroutine, Dict, List, Optional


class JWTTokenManager:
    """
    সব গেস্ট অ্যাকাউন্টের JWT টোকেন ম্যানেজ করে।
    কোনো আইডির লগইন/সমস্যা বা ম্যাচ স্টার্ট ফেইল হলে সব অ্যাকাউন্টের JWT একসাথে রিফ্রেশ করে।
    """

    def __init__(
        self,
        accounts: List[Dict[str, Any]],
        login_for_jwt_fn: Callable[[Dict[str, Any]], Coroutine[Any, Any, Optional[str]]],
        cache_file: str = "jwt_cache.json",
        min_refresh_interval: float = 10.0,
        per_account_delay: float = 0.8,
        token_ttl_sec: float = 1800.0,
    ):
        self.accounts = accounts
        self.login_for_jwt_fn = login_for_jwt_fn
        self.cache_file = cache_file
        self.min_refresh_interval = min_refresh_interval
        self.per_account_delay = per_account_delay
        self.token_ttl_sec = token_ttl_sec

        self._tokens: Dict[str, Dict[str, Any]] = {}
        self._refresh_lock = asyncio.Lock()
        self._last_global_refresh: float = 0.0

        self._load_cache()

    @staticmethod
    def _get_uid(acc: Dict[str, Any]) -> str:
        return str(acc.get("uid") or acc.get("account_id") or acc.get("id") or "")

    def _load_cache(self):
        if not self.cache_file or not os.path.exists(self.cache_file):
            return
        try:
            with open(self.cache_file, "r", encoding="utf-8") as f:
                data = json.load(f)
            if isinstance(data, dict):
                for uid, info in data.items():
                    if isinstance(info, dict) and info.get("jwt"):
                        self._tokens[str(uid)] = {
                            "jwt": str(info["jwt"]),
                            "updated_at": float(info.get("updated_at", 0.0)),
                            "status": str(info.get("status", "cached")),
                        }
        except Exception:
            pass

    def _save_cache(self):
        if not self.cache_file:
            return
        try:
            tmp_path = f"{self.cache_file}.tmp"
            with open(tmp_path, "w", encoding="utf-8") as f:
                json.dump(self._tokens, f, indent=2, ensure_ascii=False)
            os.replace(tmp_path, self.cache_file)
        except Exception:
            pass

    def get_jwt(self, uid: str) -> Optional[str]:
        entry = self._tokens.get(str(uid))
        if not entry:
            return None
        token = entry.get("jwt")
        if not token:
            return None
        if (time.time() - float(entry.get("updated_at", 0.0))) > self.token_ttl_sec:
            return None
        return str(token)

    def get_all_jwts(self) -> Dict[str, str]:
        result: Dict[str, str] = {}
        for acc in self.accounts:
            uid = self._get_uid(acc)
            tok = self.get_jwt(uid)
            if uid and tok:
                result[uid] = tok
        return result

    async def ensure_all_tokens(self) -> Dict[str, str]:
        missing = []
        for acc in self.accounts:
            uid = self._get_uid(acc)
            if uid and not self.get_jwt(uid):
                missing.append(uid)
        if missing:
            return await self.refresh_all_jwts(reason=f"missing/expired tokens ({len(missing)} accounts)")
        return self.get_all_jwts()

    async def refresh_all_jwts(self, reason: str = "manual/error trigger", force: bool = False) -> Dict[str, str]:
        async with self._refresh_lock:
            now = time.time()
            if not force and (now - self._last_global_refresh) < self.min_refresh_interval:
                print(f"[JWT-GLOBAL] সাম্প্রতিক রিফ্রেশের {self.min_refresh_interval}s এর মধ্যে রিকোয়েস্ট এসেছে ({reason})। বর্তমান ক্যাশ ব্যবহার হচ্ছে।")
                return self.get_all_jwts()

            print(f"[JWT-GLOBAL] সব আইডির JWT টোকেন রিফ্রেশ শুরু হচ্ছে... কারণ: {reason}")
            updated_count = 0

            for idx, acc in enumerate(self.accounts):
                uid = self._get_uid(acc)
                if not uid:
                    continue
                try:
                    new_jwt = await self.login_for_jwt_fn(acc)
                    if new_jwt and isinstance(new_jwt, str) and len(new_jwt.strip()) > 10:
                        self._tokens[uid] = {
                            "jwt": new_jwt.strip(),
                            "updated_at": time.time(),
                            "status": "ok",
                        }
                        updated_count += 1
                        print(f"[JWT-GLOBAL] UID {uid} -> নতুন JWT আপডেট হয়েছে ({idx + 1}/{len(self.accounts)})")
                    else:
                        self._tokens[uid] = {
                            "jwt": self._tokens.get(uid, {}).get("jwt", ""),
                            "updated_at": self._tokens.get(uid, {}).get("updated_at", 0.0),
                            "status": "failed",
                        }
                        print(f"[JWT-GLOBAL] UID {uid} -> JWT রিফ্রেশ ব্যর্থ!")
                except Exception as e:
                    print(f"[JWT-GLOBAL] UID {uid} রিফ্রেশ এরর: {e}")

                if self.per_account_delay > 0 and idx < len(self.accounts) - 1:
                    await asyncio.sleep(self.per_account_delay)

            self._last_global_refresh = time.time()
            self._save_cache()
            print(f"[JWT-GLOBAL] রিফ্রেশ সম্পন্ন: {updated_count}/{len(self.accounts)} টি আইডির JWT রেডি।")
            return self.get_all_jwts()
