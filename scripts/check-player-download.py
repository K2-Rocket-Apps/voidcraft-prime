#!/usr/bin/env python3
"""Decides whether one jar may be offered to players (Issue #702, ADR-0162 D6).

    python3 scripts/check-player-download.py <jar> --sha256 <hex|file.sha256> [--report <file>]

The website's publication checklist (voidcraft-prime-website docs/CONTENT.md) takes a jar from this repository's
internal GitHub Release and serves it to testers, content-addressed by SHA-256. This is the check to run on that
exact file, downloaded, before it is uploaded, and again on what the website serves. It needs nothing but the jar
and the hash the release job recorded for the protected jar it tested.

PASS/FAIL per assertion; exit 0 only when all pass:
  - the jar's SHA-256 is the one the release job tested and recorded (so it is that tested file, byte for byte);
  - it is a protected jar, not the sources jar or the unprotected jar: its name ends -protected.jar, it holds no
    .java file and no ProGuard mapping, and most of its classes have short, renamed simple names;
  - it is a loadable Fabric mod jar that carries its licence: fabric.mod.json and META-INF/LICENSE, both
    entrypoints, and the mixin configs fabric.mod.json names;
  - none of its classes keeps a local variable table (a sign of an unprotected build).
Standard library only.
"""

import argparse
import hashlib
import json
import os
import re
import sys
import zipfile

MIN_SHORT_NAMES = 0.80


def local_variable_tables(data):
    """Whether a class file's methods carry LocalVariableTable (scans the constant pool's attribute names)."""
    return b"LocalVariableTable" in data


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("jar")
    parser.add_argument("--sha256", required=True, help="the tested jar's SHA-256, or a .sha256 file holding it")
    parser.add_argument("--report")
    args = parser.parse_args()

    expected = args.sha256
    if os.path.isfile(expected):
        with open(expected, encoding="ascii") as handle:
            expected = handle.read().split()[0]
    expected = expected.strip().lower()

    lines = []
    failed = 0

    def check(ok, what, detail=""):
        nonlocal failed
        lines.append("%s %s%s" % ("PASS" if ok else "FAIL", what, (": " + detail) if detail else ""))
        if not ok:
            failed += 1

    with open(args.jar, "rb") as handle:
        digest = hashlib.sha256(handle.read()).hexdigest()
    check(re.fullmatch(r"[0-9a-f]{64}", expected) is not None, "the expected SHA-256 is a SHA-256", expected[:16])
    check(digest == expected, "the jar is byte for byte the protected jar the release job tested",
          "sha256 " + digest)
    check(os.path.basename(args.jar).endswith("-protected.jar"), "the file is named as a protected jar",
          os.path.basename(args.jar))

    with zipfile.ZipFile(args.jar) as jar:
        names = jar.namelist()
        sources = [n for n in names if n.endswith(".java")]
        check(not sources, "it holds no Java source (it is not the sources jar)", ", ".join(sources[:3]))
        mappings = [n for n in names if re.search(r"(mapping|seeds|configuration)\.txt$", n)]
        check(not mappings, "it holds no ProGuard mapping, seeds or configuration", ", ".join(mappings[:3]))
        check("fabric.mod.json" in names, "it holds fabric.mod.json")
        check("META-INF/LICENSE" in names, "it carries META-INF/LICENSE (ADR-0128)")
        meta = json.loads(jar.read("fabric.mod.json")) if "fabric.mod.json" in names else {}
        check(meta.get("custom", {}).get("voidcraft:engine", "old") == "old"
              and "valkyrienskies" in meta.get("depends", {}), "it uses the released ship engine")
        entrypoints = [e if isinstance(e, str) else e.get("value") for side in meta.get("entrypoints", {}).values()
                       for e in side]
        missing = [e for e in entrypoints if e.replace(".", "/") + ".class" not in names]
        check(entrypoints and not missing, "both entrypoints are present by their kept names", ", ".join(missing))
        configs = [m if isinstance(m, str) else m.get("config") for m in meta.get("mixins", [])]
        absent = [c for c in configs if c not in names]
        check(configs and not absent, "every mixin config fabric.mod.json names is present (%d)" % len(configs),
              ", ".join(absent))
        classes = [n for n in names if n.startswith("dev/voidcraft/") and n.endswith(".class")]
        short = [n for n in classes if len(n.rsplit("/", 1)[1].split("$")[0]) <= len("aaa.class")]
        ratio = len(short) / max(1, len(classes))
        check(ratio >= MIN_SHORT_NAMES, "most classes are renamed (%d of %d have short names, at least %.0f%%)"
              % (len(short), len(classes), 100 * MIN_SHORT_NAMES))
        with_tables = [n for n in classes if local_variable_tables(jar.read(n))]
        check(not with_tables, "no class keeps a local variable table", ", ".join(with_tables[:3]))

    text = "\n".join(lines) + "\n%s: %d failed\n" % ("FAIL" if failed else "PASS", failed)
    sys.stdout.write(text)
    if args.report:
        os.makedirs(os.path.dirname(os.path.abspath(args.report)), exist_ok=True)
        with open(args.report, "w", encoding="utf-8") as out:
            out.write(text)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
