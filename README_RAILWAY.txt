MHX GLORY BOT v17 - Railway cloud version
==========================================
* Chaquopy + pip modules removed from the APK (tiny APK). Python files are text assets (build/generated/assets/engine).
* Every .py gets a password guard at build time (see glory/build.gradle, MHX_PASSWORD). The app sends the password to Railway as env MHX_KEY.
* In the app: "Railway" button / typing a Guild UID opens the bottom panel -> login (GitHub / Google) at railway.com/account/tokens
  -> create an ACCOUNT token (Workspace: No workspace) -> paste on the top line -> Confirm -> Guild UID -> START.
* START creates one project "mhx-glory-xxxxx" in the user's own Railway account (image python:3.11-slim, files + settings as variables).
* STOP & DELETE deletes that whole project (files, variables, service). Leftover projects with the same prefix are deleted too.
* Region: Railway has only Singapore / Europe (Amsterdam) / US East / US West. BD, IN & the rest of Asia -> Singapore (chosen from SIM/network country).
* Put the 12 other Python files (br_engine.py, jwt_token_manager.py, ... *_pb2.py) in glory/src/main/python/ before building.

v2 notes
* The old console page (server/glory.html) still drives everything: Confirm -> MHXGlory.command(<guild>) -> deploys to the user's Railway.
  Timer, STOP, Restart, matches/live/done come from the Railway logs (engine prints MHXSTAT every 15 s).
* Container deletes its own project when session_min is over (MHX_TTL), even if the phone app is closed.
* accounts.json / token_cache.json etc. are NOT shipped (only .py). Do not commit them to GitHub.

v18 (Railway + runner.py)
* The container runs runner.py (same engine/timer/guild info as the old phone version) via glory/src/main/python/railway_entry.py.
* Name option: header pencil button -> name (2-7 chars) -> shortener (admin: Shortener tab -> "Name" API link) -> name used for the bot accounts, once per run.
* Shortener pages open inside the app (no URL bar / menu), copy + screenshot are blocked there.
* Matches counter now counts every started room (a room code that comes back counts again).
* Run  python server/embed.py  after editing html files, then upload server.py.
