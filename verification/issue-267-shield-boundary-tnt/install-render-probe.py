#!/usr/bin/env python3
"""Installs the calls of ShieldBoundaryRenderProbe into the two shield renderers, for one live run only.

Usage: install-render-probe.py <ShieldFieldRenderer.java> <PlasmaShield.java>

Legacy's count goes where Legacy's mesh has been tessellated; Plasma's where its skin pass and its arcs
have drawn, and is committed where PlasmaShield.draw returns true (see the probe's own comment). Every
anchor must match exactly once in today's source, and a file that already mentions the probe is refused,
so a renderer that has moved, or a harness left installed, stops the run here with the anchor named
instead of producing a build that silently counts nothing. The calling script backs both files up first
and restores them in its exit trap; this script never restores anything itself.
"""

from __future__ import annotations

import sys
from pathlib import Path

PROBE = "ShieldBoundaryRenderProbe"

LEGACY = [
    (
        "Legacy draw completion",
        "        } finally {\n"
        "            tesselator.end();\n"
        "        }\n",
        "        } finally {\n"
        "            tesselator.end();\n"
        "            ShieldBoundaryRenderProbe.record(vertices.size(), disc);\n"
        "        }\n",
    ),
]

PLASMA = [
    (
        "Plasma draw entry",
        "    static boolean draw(Matrix4f pose, Vector3d camera, List<Bubble> bubbles, Style style) {\n",
        "    static boolean draw(Matrix4f pose, Vector3d camera, List<Bubble> bubbles, Style style) {\n"
        "        ShieldBoundaryRenderProbe.plasmaBegin();\n",
    ),
    (
        "Plasma skin pass and successful return",
        "            for (Bubble bubble : bubbles) {\n"
        "                skin(pass, Part.PLASMA, bubble);\n"
        "                left = parts(pass, bubble, left);\n"
        "            }\n"
        "            return true;\n",
        "            for (Bubble bubble : bubbles) {\n"
        "                skin(pass, Part.PLASMA, bubble);\n"
        "                ShieldBoundaryRenderProbe.plasmaShell(bubble.shipToWorld(), bubble.shape(), bubble.hits());\n"
        "                left = parts(pass, bubble, left);\n"
        "            }\n"
        "            ShieldBoundaryRenderProbe.plasmaDrawn();\n"
        "            return true;\n",
    ),
    (
        "Plasma arcs and sparks",
        "                one(pass, Part.FLARE, bubble, hit, flares);\n"
        "                one(pass, Part.SPARK, bubble, hit, sparks);\n",
        "                one(pass, Part.FLARE, bubble, hit, flares);\n"
        "                one(pass, Part.SPARK, bubble, hit, sparks);\n"
        "                ShieldBoundaryRenderProbe.plasmaArc(bubble.shipToWorld(), bubble.shape(), hit);\n",
    ),
]


def check(path: Path, edits: list[tuple[str, str, str]]) -> str:
    text = path.read_text(encoding="utf-8")
    if PROBE in text:
        raise SystemExit(f"FAIL: {path} already calls {PROBE}; a previous harness is still installed")
    for name, needle, _ in edits:
        found = text.count(needle)
        if found != 1:
            raise SystemExit(f"FAIL: the {name} anchor matched {found} times in {path}, not once; "
                             "the renderer has moved, so update install-render-probe.py with it")
    return text


def install(path: Path, edits: list[tuple[str, str, str]]) -> None:
    text = check(path, edits)
    for _, needle, replacement in edits:
        text = text.replace(needle, replacement, 1)
    expected = sum(replacement.count(PROBE + ".") for _, _, replacement in edits)
    if text.count(PROBE + ".") != expected:
        raise SystemExit(f"FAIL: {path} holds {text.count(PROBE + '.')} probe calls after the edit, not {expected}")
    # Written as LF whatever the platform, as .gitattributes keeps every Java source.
    with open(path, "w", encoding="utf-8", newline="\n") as out:
        out.write(text)


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print(__doc__, file=sys.stderr)
        return 2
    renderer, plasma = Path(argv[1]), Path(argv[2])
    # Both are checked before either is written, so a refusal leaves neither half-installed.
    check(renderer, LEGACY)
    check(plasma, PLASMA)
    install(renderer, LEGACY)
    install(plasma, PLASMA)
    print(f"installed {PROBE}: {len(LEGACY)} Legacy and {len(PLASMA)} Plasma anchors")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
