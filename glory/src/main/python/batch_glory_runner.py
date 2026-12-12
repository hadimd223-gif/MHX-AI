import asyncio
import json
import os
import time
from typing import Any, Callable, Coroutine, Dict, List, Optional


class BatchGloryRunner:
    """
    একসাথে অনেকগুলো ম্যাচ প্যারালালভাবে স্টার্ট করে, প্রায় একই সময়ে শেষ করে
    এবং সবগুলোর গ্লোরি একসাথে glory.json-এ আপডেট করে।
    """

    def __init__(
        self,
        accounts: List[Dict[str, Any]],
        run_single_match_fn: Callable[[Dict[str, Any], str, int], Coroutine[Any, Any, Dict[str, Any]]],
        jwt_mgr: Any = None,
        glory_file: str = "glory.json",
        batch_size: int = 50,
        max_concurrency: int = 25,
        stagger_delay: float = 0.4,
        cycle_cooldown: float = 8.0,
    ):
        self.accounts = accounts
        self.run_single_match_fn = run_single_match_fn
        self.jwt_mgr = jwt_mgr
        self.glory_file = glory_file
        self.batch_size = batch_size
        self.max_concurrency = max_concurrency
        self.stagger_delay = stagger_delay
        self.cycle_cooldown = cycle_cooldown
        self._glory_lock = asyncio.Lock()
        self._stop = False

    def stop(self):
        self._stop = True

    def _read_glory(self) -> Dict[str, Any]:
        if not os.path.exists(self.glory_file):
            return {"total_glory": 0, "matches_played": 0, "last_updated": 0}
        try:
            with open(self.glory_file, "r", encoding="utf-8") as f:
                data = json.load(f)
            if isinstance(data, int):
                return {"total_glory": data, "matches_played": 0, "last_updated": 0}
            if isinstance(data, dict):
                data.setdefault("total_glory", data.get("glory", 0))
                data.setdefault("matches_played", 0)
                return data
        except Exception:
            pass
        return {"total_glory": 0, "matches_played": 0, "last_updated": 0}

    async def _flush_batch_glory(self, batch_glory: int, completed_matches: int) -> Dict[str, Any]:
        async with self._glory_lock:
            state = self._read_glory()
            state["total_glory"] = int(state.get("total_glory", 0)) + int(batch_glory)
            state["matches_played"] = int(state.get("matches_played", 0)) + int(completed_matches)
            state["last_batch_glory"] = int(batch_glory)
            state["last_batch_matches"] = int(completed_matches)
            state["last_updated"] = int(time.time())

            tmp = f"{self.glory_file}.tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(state, f, indent=2, ensure_ascii=False)
            os.replace(tmp, self.glory_file)
            return state

    async def _run_slot(
        self,
        sem: asyncio.Semaphore,
        slot_index: int,
        acc: Dict[str, Any],
    ) -> Dict[str, Any]:
        await asyncio.sleep(slot_index * self.stagger_delay)

        uid = str(acc.get("uid") or acc.get("account_id") or f"slot_{slot_index}")
        jwt_token = ""
        if self.jwt_mgr is not None and hasattr(self.jwt_mgr, "get_jwt"):
            jwt_token = self.jwt_mgr.get_jwt(uid) or ""

        async with sem:
            try:
                res = await self.run_single_match_fn(acc, jwt_token, slot_index)
                if isinstance(res, dict):
                    return {
                        "ok": bool(res.get("ok", False)),
                        "glory": int(res.get("glory", 0)),
                        "uid": uid,
                        "error": res.get("error", ""),
                    }
                return {"ok": bool(res), "glory": 1 if res else 0, "uid": uid, "error": ""}
            except Exception as exc:
                return {"ok": False, "glory": 0, "uid": uid, "error": str(exc)}

    async def run_one_batch(self, cycle_num: int) -> Dict[str, Any]:
        if not self.accounts:
            return {"completed": 0, "glory_added": 0}

        if self.jwt_mgr is not None and hasattr(self.jwt_mgr, "ensure_all_tokens"):
            await self.jwt_mgr.ensure_all_tokens()

        sem = asyncio.Semaphore(self.max_concurrency)
        tasks = []
        for idx in range(self.batch_size):
            acc = self.accounts[idx % len(self.accounts)]
            tasks.append(asyncio.create_task(self._run_slot(sem, idx, acc)))

        print(f"[BATCH #{cycle_num}] একসাথে {len(tasks)} টি ম্যাচ স্টার্ট হচ্ছে...")
        results = await asyncio.gather(*tasks, return_exceptions=False)

        completed = sum(1 for r in results if r.get("ok"))
        total_batch_glory = sum(int(r.get("glory", 0)) for r in results if r.get("ok"))
        failed = len(results) - completed

        print(
            f"[BATCH #{cycle_num}] সব ম্যাচ শেষ! সফল={completed}/{len(results)}, "
            f"ব্যর্থ={failed}, একসাথে প্রাপ্ত গ্লোরি=+{total_batch_glory}"
        )

        if self.jwt_mgr is not None and hasattr(self.jwt_mgr, "refresh_all_jwts") and failed > (len(results) // 3):
            await self.jwt_mgr.refresh_all_jwts(
                reason=f"Batch #{cycle_num} high failure ({failed}/{len(results)})"
            )

        updated_state = await self._flush_batch_glory(total_batch_glory, completed)
        print(
            f"[GLORY-SYNC] আপডেটেড মোট গ্লোরি: {updated_state['total_glory']} "
            f"(মোট ম্যাচ: {updated_state['matches_played']})"
        )
        return {"completed": completed, "glory_added": total_batch_glory}

    async def run_forever(self, max_cycles: Optional[int] = None):
        cycle = 0
        while not self._stop:
            if max_cycles is not None and cycle >= max_cycles:
                break
            cycle += 1
            await self.run_one_batch(cycle)
            if not self._stop:
                await asyncio.sleep(self.cycle_cooldown)
