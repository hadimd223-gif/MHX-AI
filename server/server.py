import os, io, re, json, time, wave, base64, secrets, threading, requests
from flask import Flask, request, jsonify, send_file

BASE = os.path.dirname(os.path.abspath(__file__))
API_KEY = os.environ.get("GEMINI_API_KEY", "")          # NEVER hardcode the key
ADMIN_PASSWORD = os.environ.get("ADMIN_PASSWORD", "")   # admin panel password
CHAT_MODEL = os.environ.get("CHAT_MODEL", "gemini-flash-latest")
IMAGE_MODEL = os.environ.get("IMAGE_MODEL", "gemini-2.5-flash-image")
TTS_MODEL = os.environ.get("TTS_MODEL", "gemini-2.5-flash-preview-tts")
DB_FILE = os.path.join(BASE, "data.json")
API = "https://generativelanguage.googleapis.com/v1beta/models/"
VOICES = ["Zephyr","Puck","Charon","Kore","Fenrir","Leda","Orus","Aoede","Callirrhoe","Autonoe","Enceladus","Iapetus","Umbriel","Algieba","Despina","Erinome","Algenib","Rasalgethi","Laomedeia","Achernar","Alnilam","Schedar","Gacrux","Pulcherrima","Achird","Zubenelgenubi","Vindemiatrix","Sadachbia","Sadaltager","Sulafat"]

app = Flask(__name__)
lock = threading.Lock()


def load():
    if os.path.exists(DB_FILE):
        with open(DB_FILE, encoding="utf-8") as f:
            return json.load(f)
    return {"users": {}, "vip": {}}


def save(db):
    with open(DB_FILE, "w", encoding="utf-8") as f:
        json.dump(db, f, ensure_ascii=False, indent=1)


def err(msg, code=400):
    return jsonify(error=msg), code


def find_user(db):
    t = request.headers.get("X-Token", "")
    for uid, u in db["users"].items():
        if t and u.get("token") == t:
            return uid, u
    return None, None


def active(u):
    return u.get("expires") is None or u["expires"] > time.time()


def is_vip(u):
    return u.get("vip_until", 0) > time.time()


def admin_ok():
    return ADMIN_PASSWORD and request.headers.get("X-Admin", "") == ADMIN_PASSWORD


def public(uid, u):
    return {"id": uid, "name": u.get("name", ""), "voice": u.get("voice", "Kore"),
            "vip": is_vip(u), "vip_until": u.get("vip_until", 0), "expires": u.get("expires"),
            "instructions": u.get("instructions", ""), "memory": u.get("memory", [])}


# ---------- pages ----------
@app.route("/")
def index():
    return send_file(os.path.join(BASE, "index.html"))


@app.route("/icon.png")
def icon():
    return send_file(os.path.join(BASE, "icon.png"))


@app.route("/logo.jpg")
def logo():
    return send_file(os.path.join(BASE, "logo.jpg"))


@app.route("/admin")
def admin():
    return send_file(os.path.join(BASE, "admin.html"))


# ---------- user auth ----------
@app.post("/api/check")
def check():
    uid = str((request.json or {}).get("id", "")).strip()
    with lock:
        u = load()["users"].get(uid)
    if not u:
        return err("এই আইডি পাওয়া যায়নি")
    return jsonify(ok=True)


@app.post("/api/login")
def login():
    d = request.json or {}
    uid, key = str(d.get("id", "")).strip(), str(d.get("key", "")).strip()
    with lock:
        db = load()
        u = db["users"].get(uid)
        if not u or u["key"] != key:
            return err("আইডি বা অ্যাক্সেস কি ভুল")
        if u.get("expires") is None:  # starts counting at first login
            u["expires"] = time.time() + u["days"] * 86400
        if not active(u):
            return err("আপনার অ্যাক্সেসের মেয়াদ শেষ")
        u["token"] = secrets.token_hex(24)
        save(db)
        return jsonify(token=u["token"], user=public(uid, u), voices=VOICES)


@app.post("/api/me")
def me():
    with lock:
        db = load()
        uid, u = find_user(db)
    if not u or not active(u):
        return err("সেশন শেষ, আবার লগইন করুন", 401)
    return jsonify(user=public(uid, u), voices=VOICES)


@app.post("/api/profile")
def profile():
    d = request.json or {}
    with lock:
        db = load()
        uid, u = find_user(db)
        if not u or not active(u):
            return err("সেশন শেষ", 401)
        if "name" in d:
            u["name"] = str(d["name"])[:40]
        if d.get("voice") in VOICES:
            u["voice"] = d["voice"]
        if "instructions" in d:
            if not is_vip(u):
                return err("কাস্টম ইনস্ট্রাকশনের জন্য VIP Key দরকার", 403)
            u["instructions"] = str(d["instructions"])[:2000]
        if d.get("clear_memory"):
            u["memory"] = []
        save(db)
        return jsonify(user=public(uid, u))


@app.post("/api/vip")
def vip_activate():
    k = str((request.json or {}).get("key", "")).strip().upper()
    with lock:
        db = load()
        uid, u = find_user(db)
        if not u:
            return err("সেশন শেষ", 401)
        v = db["vip"].get(k)
        if not v or v.get("used_by"):
            return err("VIP Key ভুল বা আগেই ব্যবহার হয়েছে")
        v["used_by"] = uid
        base = max(u.get("vip_until", 0), time.time())
        u["vip_until"] = base + v["days"] * 86400
        save(db)
        return jsonify(user=public(uid, u))


# ---------- AI ----------
def gem(model, body):
    r = requests.post(API + model + ":generateContent", json=body, timeout=120,
                      headers={"x-goog-api-key": API_KEY, "Content-Type": "application/json"})
    j = r.json()
    if r.status_code != 200:
        raise RuntimeError(j.get("error", {}).get("message", "AI error"))
    return j


def parse_img(data_url):
    m = re.match(r"data:(image/[\w.+-]+);base64,(.+)", data_url or "", re.S)
    return {"inline_data": {"mime_type": m.group(1), "data": m.group(2)}} if m else None


def system_prompt(u):
    s = ("You are MHX AI, a premium multilingual assistant. Reply in the user's language (Bangla if they write Bangla). "
         "Be warm, clear and capable. You can analyse images, camera photos and screenshots: explain what is shown, "
         "diagnose problems and give step-by-step fixes. Your own name is always MHX AI.")
    if not is_vip(u):
        return s + (" The user is NOT a VIP: if asked to change your name, nickname, how you address them, or to adopt "
                    "a persona, politely say these personalisation features need a VIP key, and that you are MHX AI.")
    s += (" The user IS a VIP and can fully personalise you. Obey every persistent instruction they give about your name, "
          "how you address them, tone, personality, respect level, and so on, in every later reply. "
          "When starting a task (e.g. editing an image), first acknowledge it in the user's preferred style using their "
          "preferred form of address and say you are working on it (e.g. 'OK Ria ma'am, I'm making your photo prettier, "
          "please wait a moment'); when finished, confirm that the work is complete and invite further requests.")
    if u.get("name"):
        s += f" The user's profile name is {u['name']}."
    if u.get("instructions"):
        s += "\nUser's saved custom instructions (always follow):\n" + u["instructions"]
    if u.get("memory"):
        s += "\nPersistent preferences the user gave earlier (always follow):\n- " + "\n- ".join(u["memory"])
    s += ("\nIf the user's latest message sets a NEW persistent preference (a name for you, how to address them, a style "
          "rule), append at the very end of your reply a tag exactly like [[REMEMBER: short preference in English]]. "
          "Otherwise add no tag.")
    return s


@app.post("/api/chat")
def chat():
    d = request.json or {}
    with lock:
        db = load()
        uid, u = find_user(db)
    if not u or not active(u):
        return err("সেশন শেষ, আবার লগইন করুন", 401)
    if not API_KEY:
        return err("সার্ভারে GEMINI_API_KEY সেট করা নেই", 500)
    contents = []
    for m in (d.get("messages") or [])[-20:]:
        parts = []
        img = parse_img(m.get("img")) if m.get("role") == "user" else None
        if img:
            parts.append(img)
        parts.append({"text": m.get("text") or "(ছবি)"})
        contents.append({"role": "model" if m.get("role") == "model" else "user", "parts": parts})
    if not contents:
        return err("খালি মেসেজ")
    try:
        if d.get("edit"):  # image generation / editing
            body = {"contents": contents[-1:], "generationConfig": {"responseModalities": ["TEXT", "IMAGE"]}}
            body["system_instruction"] = {"parts": [{"text": system_prompt(u)}]}
            j = gem(IMAGE_MODEL, body)
        else:
            j = gem(CHAT_MODEL, {"contents": contents, "system_instruction": {"parts": [{"text": system_prompt(u)}]}})
    except Exception as e:
        return err(str(e), 502)
    text, images = "", []
    for p in j.get("candidates", [{}])[0].get("content", {}).get("parts", []):
        if "text" in p:
            text += p["text"]
        idata = p.get("inlineData") or p.get("inline_data")
        if idata:
            images.append("data:%s;base64,%s" % (idata.get("mimeType") or idata.get("mime_type"), idata["data"]))
    notes = re.findall(r"\[\[REMEMBER:(.*?)\]\]", text, re.S)
    text = re.sub(r"\[\[REMEMBER:.*?\]\]", "", text, flags=re.S).strip()
    if notes and is_vip(u):
        with lock:
            db = load()
            uu = db["users"][uid]
            uu["memory"] = (uu.get("memory", []) + [n.strip() for n in notes])[-30:]
            save(db)
    return jsonify(text=text or "…", images=images, remembered=bool(notes and is_vip(u)))


@app.post("/api/tts")
def tts():
    d = request.json or {}
    with lock:
        db = load()
        uid, u = find_user(db)
    if not u or not active(u):
        return err("সেশন শেষ", 401)
    voice = u.get("voice", "Kore")
    body = {"contents": [{"parts": [{"text": str(d.get("text", ""))[:1500]}]}],
            "generationConfig": {"responseModalities": ["AUDIO"],
                                 "speechConfig": {"voiceConfig": {"prebuiltVoiceConfig": {"voiceName": voice}}}}}
    try:
        j = gem(TTS_MODEL, body)
        pcm = base64.b64decode(j["candidates"][0]["content"]["parts"][0]["inlineData"]["data"])
    except Exception as e:
        return err(str(e), 502)
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(24000); w.writeframes(pcm)
    return jsonify(audio=base64.b64encode(buf.getvalue()).decode())


# ---------- admin ----------
@app.post("/api/admin/list")
def a_list():
    if not admin_ok():
        return err("ভুল অ্যাডমিন পাসওয়ার্ড", 401)
    with lock:
        db = load()
    return jsonify(users=db["users"], vip=db["vip"])


@app.post("/api/admin/user")
def a_user():
    if not admin_ok():
        return err("ভুল অ্যাডমিন পাসওয়ার্ড", 401)
    d = request.json or {}
    with lock:
        db = load()
        if d.get("delete"):
            db["users"].pop(str(d["delete"]), None)
            save(db)
            return jsonify(ok=True)
        uid = str(secrets.randbelow(900000) + 100000)
        while uid in db["users"]:
            uid = str(secrets.randbelow(900000) + 100000)
        db["users"][uid] = {"key": secrets.token_urlsafe(6).upper(), "days": max(1, int(d.get("days", 30))),
                            "expires": None, "note": str(d.get("note", ""))[:60], "created": time.time()}
        save(db)
        return jsonify(id=uid, key=db["users"][uid]["key"])


@app.post("/api/admin/vip")
def a_vip():
    if not admin_ok():
        return err("ভুল অ্যাডমিন পাসওয়ার্ড", 401)
    d = request.json or {}
    with lock:
        db = load()
        if d.get("delete"):
            db["vip"].pop(str(d["delete"]), None)
            save(db)
            return jsonify(ok=True)
        k = "VIP-" + secrets.token_hex(4).upper()
        db["vip"][k] = {"days": max(1, int(d.get("days", 30))), "used_by": None, "created": time.time()}
        save(db)
        return jsonify(key=k)


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=int(os.environ.get("PORT", 8000)))
