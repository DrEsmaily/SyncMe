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
    current_changelog = changelogs_dir / f"{apk_version_code}.txt"
    if current_changelog.is_file():
        changelog_bytes = current_changelog.read_bytes()
        if not changelog_bytes.strip():
            errors.append(f"Empty fastlane changelog: {current_changelog.relative_to(ROOT)}")
        elif len(changelog_bytes) > 500:
            errors.append(
                f"Fastlane changelog exceeds 500 UTF-8 bytes ({len(changelog_bytes)}): {current_changelog.relative_to(ROOT)}"
            )


def _heading_slugs(md_path: Path) -> set[str]:
    slugs: set[str] = set()
    seen: dict[str, int] = {}
    in_fence = False
    for line in md_path.read_text(encoding="utf-8").splitlines():
        if line.lstrip().startswith(("```", "~~~")):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        match = re.match(r"^#{1,6}\s+(.*?)\s*#*\s*$", line)
        if not match:
            continue
        raw = re.sub(r"`([^`]+)`", r"\1", match.group(1)).strip().lower()
        slug = re.sub(r"[^\w\s-]", "", raw, flags=re.UNICODE)
        slug = re.sub(r"\s+", "-", slug.strip())
        if not slug:
            continue
        count = seen.get(slug, 0)
        seen[slug] = count + 1
        slugs.add(slug if count == 0 else f"{slug}-{count}")
    return slugs


def _strip_code_spans(text: str) -> str:
    lines: list[str] = []
    in_fence = False
    for line in text.splitlines():
        if line.lstrip().startswith(("```", "~~~")):
            in_fence = not in_fence
            continue
        if not in_fence:
            lines.append(re.sub(r"`+[^`]*`+", "", line))
    return "\n".join(lines)


docs = [ROOT / name for name in sorted(tracked) if name.lower().endswith(".md")]
slug_cache: dict[Path, set[str]] = {}
local_link = re.compile(r'\]\(([^ )]+)\)|src="([^"]+)"')
for doc in docs:
    links = local_link.findall(_strip_code_spans(doc.read_text(encoding="utf-8")))
    for link, image in links:
        url = urlsplit((link or image).strip("<>"))
        target = unquote(url.path)
        fragment = unquote(url.fragment).lower()
        if url.scheme or url.netloc or target.startswith("/"):
            continue
        if not target:
            if not fragment:
                continue
            target_path = doc.resolve()
        else:
            target_path = (doc.parent / target).resolve()
            if not target_path.exists():
                errors.append(f"{doc.relative_to(ROOT)}: missing {target}")
                continue
        if fragment and target_path.is_file() and target_path.suffix.lower() == ".md":
            if target_path not in slug_cache:
                slug_cache[target_path] = _heading_slugs(target_path)
            if fragment not in slug_cache[target_path]:
                errors.append(f"{doc.relative_to(ROOT)}: missing anchor #{fragment} in {target or doc.name}")

if errors:
    raise SystemExit("\n".join(errors))
print(f"Verified tracked files, repository hygiene, version metadata, and local documentation links ({len(tracked)} files).")
