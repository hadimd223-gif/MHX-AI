"""Run:  python embed.py
Copies index.html, admin.html, glory.html, the shortener pages, icon.png and logo.jpg INTO server.py (so server.py alone is enough to deploy).
Run it again after you edit any of those files, then upload the new server.py."""
import base64, os, re
here = os.path.dirname(os.path.abspath(__file__))
files = ["index.html", "admin.html", "glory.html", "gloryshortener.html", "shortener.html", "vipshortener.html", "voiceshortener.html", "panelshortener.html", "multishortener.html", "multiadmin.html", "multi.png", "shortguard.js", "icon.png", "logo.jpg"]
block = "# <<ASSETS>>\nASSETS = {\n" + "".join(
    '    "%s": "%s",\n' % (f, base64.b64encode(open(os.path.join(here, f), "rb").read()).decode()) for f in files if os.path.exists(os.path.join(here, f))) + "}\n# <</ASSETS>>"
p = os.path.join(here, "server.py")
s = open(p, encoding="utf-8").read()
s2 = re.sub(r"# <<ASSETS>>.*?# <</ASSETS>>", lambda m: block, s, flags=re.S)
open(p, "w", encoding="utf-8").write(s2)
print("embedded:", ", ".join(files))
