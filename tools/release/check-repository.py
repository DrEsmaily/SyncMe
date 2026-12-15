"""Check tracked release metadata, repository hygiene, local Markdown links, and packaging boundaries."""
from pathlib import Path
from urllib.parse import unquote, urlsplit
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
SELF_REL = str(Path(__file__).resolve().relative_to(ROOT))
paths = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT, text=True).split("\0")
tracked = set(filter(None, paths))
errors: list[str] = []

blocked_suffixes = {".apk", ".aab", ".jks", ".keystore", ".p12", ".pfx", ".bundle"}
blocked_filenames = {
    "AGENTS.md",
    "CLAUDE.md",
    "GEMINI.md",
    ".cursorrules",
    ".windsurfrules",
    "LICENSE-COMMERCIAL",
}
binary_suffixes = {
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico", ".ttf", ".otf",
    ".jar", ".gz", ".mp4", ".ogg", ".wav", ".aar", ".so",
}
_legacy = "\x69\x72"
disallowed_tld_or_pkg = re.compile(
    rf"(?:\b{_legacy}(?:\[\.\]|\\\.|\.)syncme\b|\bsyncme(?:\[\.\]|\\\.|\.){_legacy}\b|https?://[a-z0-9.-]+\.{_legacy}(?:/|\b))",
    re.IGNORECASE,
)

for name in sorted(tracked):
    path = Path(name)
    if path.suffix.lower() in blocked_suffixes:
        errors.append(f"Unexpected tracked binary or signing material: {name}")
    if path.name in blocked_filenames:
        errors.append(f"Disallowed repository file tracked in git: {name}")
    if name != SELF_REL and path.suffix.lower() not in binary_suffixes:
        try:
            text = (ROOT / name).read_text(encoding="utf-8")
        except UnicodeDecodeError:
            continue
        if disallowed_tld_or_pkg.search(text):
            errors.append(f"Disallowed legacy domain or package identifier in {name}")

version = dict(
    line.split("=", 1)
    for line in (ROOT / "syncme-release.properties").read_text(encoding="utf-8").splitlines()
    if line
)
patterns = {"version": r"\d+\.\d+\.\d+", "build": r"[1-9]\d*", "versionCodeBase": r"[1-9]\d*"}
for field, pattern in patterns.items():
    if not re.fullmatch(pattern, version.get(field, "")):
        errors.append(f"Invalid release field: {field}")
else:
    apk_version_code = int(version["versionCodeBase"]) * 10 + 2
    changelogs_dir = ROOT / "fastlane" / "metadata" / "android" / "en-US" / "changelogs"
    changelog_codes = [
        int(entry.stem)
        for entry in changelogs_dir.glob("*.txt")
        if entry.stem.isdigit()
    ]
    if apk_version_code not in changelog_codes:
        errors.append(f"Missing fastlane changelog for current ARM64 versionCode {apk_version_code}")
    if changelog_codes and apk_version_code < max(changelog_codes):
        errors.append(
            f"Non-monotonic versionCodeBase: {apk_version_code} is older than existing changelog {max(changelog_codes)}"
        )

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
print(f"Verified tracked files, repository hygiene, version metadata, and local documentation links ({len(tracked)} files).")
