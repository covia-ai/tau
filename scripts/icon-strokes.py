#!/usr/bin/env python3
"""Gives the bundled Lucide icons Tau's stroke: 1.5 px, square caps and
mitred joins, so every line ends and turns on the τ mark's own square
terminals.

Run it over the icon folder after adding an icon; it is idempotent, so
icons it has already restyled are left as they are:

    python3 scripts/icon-strokes.py src/main/resources/icons/lucide

Only the root <svg> element's stroke attributes change. An open arc (a path
drawn only of arcs, as in the feed's radio waves) keeps its round ends, so
curves stay as drawn; circles have no ends or corners and need nothing.
A dot drawn as a zero-length line ("h.01") becomes a 1.5 px square, which is
intended. Pass --check to list the files that would change and exit 1 if any
would, without writing.
"""
import re
import sys
from pathlib import Path

ROOT_ATTRS = {
    "stroke-width": "1.5",
    "stroke-linecap": "square",
    "stroke-linejoin": "miter",
}

# A path made only of moves and arcs: its open ends stay round.
ARC_ONLY = re.compile(r"^\s*[Mm][^A-Za-z]*(?:[Aa][^A-Za-z]*)+$")
PATH = re.compile(r"<path\b([^>]*?)(/?)>", re.S)
ROOT = re.compile(r"<svg\b[^>]*>", re.S)


def set_attr(tag, name, value):
    pattern = re.compile(r'(\s)' + re.escape(name) + r'="[^"]*"')
    if pattern.search(tag):
        return pattern.sub(lambda m: f'{m.group(1)}{name}="{value}"', tag, count=1)
    end = -2 if tag.endswith("/>") else -1
    return tag[:end].rstrip() + f' {name}="{value}"' + tag[end:]


def restyle(svg):
    root = ROOT.search(svg)
    if root is None:
        return svg
    tag = root.group(0)
    for name, value in ROOT_ATTRS.items():
        tag = set_attr(tag, name, value)
    svg = svg[:root.start()] + tag + svg[root.end():]

    def arcs(m):
        attrs, close = m.group(1), m.group(2)
        d = re.search(r'\sd="([^"]*)"', attrs)
        if d is None or not ARC_ONLY.match(d.group(1)) or "stroke-linecap" in attrs:
            return m.group(0)
        return f'<path{attrs.rstrip()} stroke-linecap="round"{" " if close else ""}{close}>'

    return PATH.sub(arcs, svg)


def main(argv):
    check = "--check" in argv
    folders = [a for a in argv if a != "--check"] or ["src/main/resources/icons/lucide"]
    changed = []
    for folder in folders:
        for f in sorted(Path(folder).glob("*.svg")):
            before = f.read_text(encoding="utf-8")
            after = restyle(before)
            if after != before:
                changed.append(f)
                if not check:
                    f.write_text(after, encoding="utf-8")
    for f in changed:
        print(("would restyle " if check else "restyled ") + str(f))
    return 1 if check and changed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
