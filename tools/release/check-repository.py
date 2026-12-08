"""Check tracked release metadata, local Markdown links, and packaging boundaries."""
from pathlib import Path
from urllib.parse import unquote, urlsplit
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
paths = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT, text=True).split("\0")
tracked = set(filter(None, paths))
errors: list[str] = []
blocked_suffixes = {".apk", ".aab", ".jks", ".keystore", ".p12", ".pfx", ".bundle"}
for name in sorted(tracked):
    if Path(name).suffix.lower() in blocked_suffixes:
        errors.append(f"Unexpected tracked binary or signing material: {name}")

version = dict(line.split("=", 1) for line in (ROOT / "syncme-release.properties").read_text().splitlines() if line)
patterns = {"version": r"\d+\.\d+\.\d+", "build": r"[1-9]\d*", "versionCodeBase": r"[1-9]\d*"}
for field, pattern in patterns.items():
    if not re.fullmatch(pattern, version.get(field, "")):
        errors.append(f"Invalid release field: {field}")

docs = [ROOT / name for name in sorted(tracked) if name.lower().endswith(".md")]
local_link = re.compile(r'\]\(([^ )]+)\)|src="([^"]+)"')
for doc in docs:
    links = local_link.findall(doc.read_text(encoding="utf-8"))
    for link, image in links:
        url = urlsplit((link or image).strip("<>"))
        target = unquote(url.path)
        if url.scheme or url.netloc or not target or target.startswith("/"):
            continue
        if not (doc.parent / target).exists():
            errors.append(f"{doc.relative_to(ROOT)}: missing {target}")

if errors:
    raise SystemExit("\n".join(errors))
print(f"Verified tracked files, version metadata and local documentation links ({len(tracked)} files).")
