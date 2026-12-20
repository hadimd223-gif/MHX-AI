# MHX AI — Starter Project

**Target package:** `com.mhx.ai`

## কী আছে
- Python Flask backend
- Admin login ও web control panel
- মেয়াদহীন Admin license
- নির্দিষ্ট দিনের Public license (এক ডিভাইস)
- Direct Public license (মেয়াদযুক্ত, আনলিমিটেড ডিভাইস)
- File 1 / File 2 upload এবং destination path field
- License activation API
- Magisk module-এর নিরাপদ placeholder

## চালানো
Python 3.10+ লাগবে।

```bash
cd server
python -m venv .venv
# Linux/macOS:
. .venv/bin/activate
# Windows:
# .venv\\Scripts\\activate
pip install -r requirements.txt
```

`server/.env.example` দেখে environment variable সেট করো। কমপক্ষে `ADMIN_PASSWORD` এবং `FLASK_SECRET` বদলাবে।

```bash
python app.py
```

তারপর browser-এ `http://127.0.0.1:5000` খোলো। ডিফল্ট username `admin`; password হবে `ADMIN_PASSWORD`-এ যেটা সেট করেছো।

## গুরুত্বপূর্ণ সীমাবদ্ধতা
এই ZIP সম্পূর্ণ production-ready Android app নয়। Android-এ অন্য অ্যাপের উপর স্বয়ংক্রিয় floating window দেখানো বা তার private data-তে ফাইল বসানো সাধারণ module দিয়ে নির্ভরযোগ্য/নিরাপদভাবে করা যায় না। তাই এখানে অন্য process-এ injection বা Free Fire/অন্য অ্যাপের data পরিবর্তনের কোড নেই। তোমার নিজের `com.mhx.ai` অ্যাপের ভেতরে UI এবং file-apply logic যোগ করতে হবে; Android নির্দেশনা `android/README.md`-এ আছে।

Production-এ HTTPS, API authentication, rate limiting, CSRF protection, signed download token, database backup এবং secure secret storage যোগ করো। এই starter-টি public internet-এ সরাসরি deploy কোরো না।
