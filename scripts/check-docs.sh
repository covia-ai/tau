#!/usr/bin/env bash
# Checks that Tau's docs stay findable and linked: every doc under docs/ is in
# the AGENTS.md map and the design-docs skill's table, every relative link and
# #anchor in the docs, README, AGENTS.md and CHANGELOG resolves, and the
# changelog has an Unreleased section. Run from anywhere; exits 1 on a problem.
set -euo pipefail
cd "$(dirname "$0")/.."
py=$(command -v python3 || command -v python)
exec "$py" -I - <<'PY'
import os, re, sys, unicodedata

problems = []
docs = sorted(f for f in os.listdir("docs") if f.endswith(".md"))
docs += sorted(f"proposals/{f}" for f in os.listdir("docs/proposals") if f.endswith(".md"))
agents = open("AGENTS.md", encoding="utf-8").read()
skill = open(".claude/skills/design-docs/SKILL.md", encoding="utf-8").read()
for d in docs:
    if f"`{d}`" not in agents:
        problems.append(f"AGENTS.md: docs/{d} is not in the map")
    if f"`docs/{d}`" not in skill:
        problems.append(f"design-docs skill: docs/{d} is not in its table")

def slugs(path):
    out, seen = set(), {}
    fence = False
    for line in open(path, encoding="utf-8"):
        if line.lstrip().startswith("```"):
            fence = not fence
            continue
        m = None if fence else re.match(r"^#{1,6}\s+(.*?)\s*#*\s*$", line)
        if not m:
            continue
        text = re.sub(r"`([^`]*)`", r"\1", m.group(1))
        text = re.sub(r"\[([^\]]*)\]\([^)]*\)", r"\1", text)
        s = "".join(c for c in text.lower()
                    if c in " -_" or unicodedata.category(c)[0] in "LN")
        s = s.replace(" ", "-")
        n = seen.get(s, 0)
        seen[s] = n + 1
        out.add(s if n == 0 else f"{s}-{n}")
    return out

cache = {}
files = ["README.md", "AGENTS.md", "CHANGELOG.md"] + [f"docs/{d}" for d in docs]
link = re.compile(r"\[[^\]]*\]\(\s*([^)\s]*)\s*\)")
for f in files:
    if not os.path.exists(f):
        problems.append(f"{f}: missing")
        continue
    text = open(f, encoding="utf-8").read()
    text = re.sub(r"```.*?```", "", text, flags=re.S)
    for target in link.findall(text):
        if target in ("", "#"):
            problems.append(f"{f}: a link with no target")
            continue
        if re.match(r"^[a-z]+:", target):
            continue
        path, _, anchor = target.partition("#")
        dest = os.path.normpath(os.path.join(os.path.dirname(f), path)) if path else f
        if not os.path.exists(dest):
            problems.append(f"{f}: link to {target}: no such file")
            continue
        if anchor and dest.endswith(".md"):
            if dest not in cache:
                cache[dest] = slugs(dest)
            if anchor not in cache[dest]:
                problems.append(f"{f}: link to {target}: no such heading")

if not re.search(r"^## Unreleased", open("CHANGELOG.md", encoding="utf-8").read(), re.M):
    problems.append("CHANGELOG.md: no '## Unreleased' section")

for p in problems:
    print(p)
print(f"check-docs: {len(problems)} problem(s) in {len(files)} files")
sys.exit(1 if problems else 0)
PY
