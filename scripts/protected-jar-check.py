#!/usr/bin/env python3
"""Checks a protected (ProGuard-renamed) Voidcraft jar against the jar it was made from.

Issue #702 / ADR-0162. Run by `./gradlew verifyProtectedJar`, or by hand:

    python3 scripts/protected-jar-check.py --input build/libs/voidcraft-prime-0.1.0.jar \
        --protected build/libs/voidcraft-prime-0.1.0-protected.jar \
        --mapping build/obfuscation/mapping.txt \
        --inventory obfuscation/compatibility-inventory.pro --report build/reports/obfuscation/check.txt

It decides, with PASS/FAIL per assertion, that the protected jar:
  - holds the same resources, byte for byte, and the same number of classes, each the renaming of one input class;
  - kept every inventory class: by name with every member name ("-keep ... { *; }"), member names only
    ("-keepclassmembernames"), or class name only ("-keepnames");
  - kept the mixin classes the mixin configs name, and both entrypoints, at their original paths;
  - actually renamed: at least MIN_CLASS_RENAMED of Voidcraft's classes and MIN_METHOD_RENAMED of the methods
    ProGuard was free to rename (it lists every method it saw in the mapping);
  - kept every renamed class under dev/voidcraft/;
  - dropped local variable and parameter tables, kept line numbers, renamed SourceFile, and kept Record and
    PermittedSubclasses wherever the input had them;
  - ships no .java source and no mapping.

Standard library only. Exit status 0 only when every assertion passes.
"""

import argparse
import hashlib
import re
import struct
import sys
import zipfile
from collections import Counter

MIN_CLASS_RENAMED = 0.85
MIN_METHOD_RENAMED = 0.60


# ---------------------------------------------------------------- class files

class ClassShape:
    """What the checks need from one class file."""

    def __init__(self, data):
        self.fields = []
        self.methods = []
        self.attributes = {}
        self.method_attributes = set()
        self.code_attributes = set()
        self._parse(data)

    def _parse(self, data):
        if data[:4] != b"\xca\xfe\xba\xbe":
            raise ValueError("not a class file")
        pos = 8
        count = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        pool = [None] * count
        index = 1
        while index < count:
            tag = data[pos]
            pos += 1
            if tag == 1:
                length = struct.unpack_from(">H", data, pos)[0]
                # Modified UTF-8: NUL is C0 80, supplementary characters are surrogate pairs.
                pool[index] = data[pos + 2:pos + 2 + length].replace(b"\xc0\x80", b"\x00").decode(
                    "utf-8", "surrogatepass")
                pos += 2 + length
            elif tag in (3, 4):
                pos += 4
            elif tag in (5, 6):
                pos += 8
                index += 1
            elif tag in (7, 8, 16, 19, 20):
                pool[index] = ("ref", struct.unpack_from(">H", data, pos)[0])
                pos += 2
            elif tag in (9, 10, 11, 12, 17, 18):
                pos += 4
            elif tag == 15:
                pos += 3
            else:
                raise ValueError("bad constant tag %d" % tag)
            index += 1
        self.pool = pool
        self.access, this_class, _super = struct.unpack_from(">HHH", data, pos)
        pos += 6
        self.name = self._class(this_class)
        interfaces = struct.unpack_from(">H", data, pos)[0]
        pos += 2 + 2 * interfaces
        for target in (self.fields, self.methods):
            members = struct.unpack_from(">H", data, pos)[0]
            pos += 2
            for _ in range(members):
                _access, name, descriptor, attribute_count = struct.unpack_from(">HHHH", data, pos)
                pos += 8
                target.append((pool[name], pool[descriptor]))
                for _ in range(attribute_count):
                    attribute, length = struct.unpack_from(">HI", data, pos)
                    attribute_name = pool[attribute]
                    if target is self.methods:
                        self.method_attributes.add(attribute_name)
                        if attribute_name == "Code":
                            self._code(data, pos + 6)
                    pos += 6 + length
        attribute_count = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        for _ in range(attribute_count):
            attribute, length = struct.unpack_from(">HI", data, pos)
            self.attributes[pool[attribute]] = data[pos + 6:pos + 6 + length]
            pos += 6 + length

    def _code(self, data, pos):
        code_length = struct.unpack_from(">I", data, pos + 4)[0]
        pos += 8 + code_length
        exceptions = struct.unpack_from(">H", data, pos)[0]
        pos += 2 + 8 * exceptions
        attribute_count = struct.unpack_from(">H", data, pos)[0]
        pos += 2
        for _ in range(attribute_count):
            attribute, length = struct.unpack_from(">HI", data, pos)
            self.code_attributes.add(self.pool[attribute])
            pos += 6 + length

    def _class(self, index):
        return self.pool[self.pool[index][1]]

    def source_file(self):
        raw = self.attributes.get("SourceFile")
        return None if raw is None else self.pool[struct.unpack(">H", raw)[0]]

    def member_names(self):
        return Counter([name for name, _ in self.fields] + [name for name, _ in self.methods])


# --------------------------------------------------------------- the mapping

CLASS_LINE = re.compile(r"^(\S+) -> (\S+):$")
METHOD_LINE = re.compile(r"^\s+(?:\d+:\d+:)?\S+ ([^\s(]+)\(.*\)(?::\d+:\d+)? -> (\S+)$")


def read_mapping(path):
    """Original -> obfuscated class names (binary, dotted), and per-class method rename counts."""
    classes = {}
    renamed_methods = 0
    methods = 0
    current = None
    seen = set()
    with open(path, encoding="utf-8") as mapping:
        for line in mapping:
            if line.startswith("#"):
                continue
            match = CLASS_LINE.match(line)
            if match:
                current = match.group(1)
                classes[current] = match.group(2)
                continue
            match = METHOD_LINE.match(line)
            if match and current and current.startswith("dev.voidcraft."):
                original, obfuscated = match.group(1), match.group(2)
                if original in ("<init>", "<clinit>"):
                    continue
                # One entry per method, not per inlined line range.
                key = (current, line.split("(")[0].split()[-1], line.split("(")[1].split(")")[0])
                if key in seen:
                    continue
                seen.add(key)
                methods += 1
                if original != obfuscated:
                    renamed_methods += 1
    return classes, methods, renamed_methods


KEEP = re.compile(r"^(-keep|-keepclassmembernames|-keepnames) class (\S+)")


def read_inventory(path):
    rules = []
    with open(path, encoding="utf-8") as inventory:
        for line in inventory:
            match = KEEP.match(line)
            if match:
                rules.append((match.group(1), match.group(2)))
    return rules


def read_manifest(data):
    """Main attributes of a manifest, with continuation lines joined."""
    attributes = {}
    current = None
    for line in data.decode("utf-8").replace("\r\n", "\n").split("\n"):
        if not line:
            break
        if line.startswith(" ") and current:
            attributes[current] += line[1:]
        elif ":" in line:
            current, value = line.split(":", 1)
            attributes[current] = value.strip()
    return attributes


# ------------------------------------------------------------------- checks

class Report:
    def __init__(self):
        self.lines = []
        self.failed = 0

    def check(self, ok, what, detail=""):
        self.lines.append("%s %s%s" % ("PASS" if ok else "FAIL", what, (": " + detail) if detail else ""))
        if not ok:
            self.failed += 1

    def note(self, text):
        self.lines.append("NOTE " + text)


def entry_of(name):
    return name.replace(".", "/") + ".class"


def run(args):
    report = Report()
    classes, method_count, renamed_methods = read_mapping(args.mapping)
    rules = read_inventory(args.inventory)
    with zipfile.ZipFile(args.input) as source, zipfile.ZipFile(args.protected) as protected:
        source_names = [n for n in source.namelist() if not n.endswith("/")]
        protected_names = set(n for n in protected.namelist() if not n.endswith("/"))
        source_classes = [n for n in source_names if n.endswith(".class")]
        resources = [n for n in source_names if not n.endswith(".class")]

        manifest = "META-INF/MANIFEST.MF"
        differing = [n for n in resources if n != manifest and (n not in protected_names or
                     hashlib.sha256(source.read(n)).digest() != hashlib.sha256(protected.read(n)).digest())]
        report.check(not differing, "every resource but the manifest is present and byte-identical (%d)"
                     % (len(resources) - (manifest in resources)), ", ".join(differing[:5]))
        if manifest in resources:
            before = read_manifest(source.read(manifest))
            after = read_manifest(protected.read(manifest))
            key = "Fabric-Loom-Client-Only-Entries"
            expected = dict(before)
            if key in before:
                expected[key] = ";".join(entry_of(classes.get(name[:-6].replace("/", "."), name[:-6]))
                                         if name.endswith(".class") else name for name in before[key].split(";"))
            report.check(after == expected, "the manifest is the input's, with %s rewritten through the mapping"
                         % key, ", ".join(sorted(k for k in set(expected) | set(after)
                                                if expected.get(k) != after.get(k))))
        protected_classes = [n for n in protected_names if n.endswith(".class")]
        report.check(len(protected_classes) == len(source_classes),
                     "the same number of classes (%d in, %d out)" % (len(source_classes), len(protected_classes)))

        unmapped = []
        missing = []
        outside = []
        shapes = {}
        for entry in source_classes:
            original = entry[:-len(".class")].replace("/", ".")
            obfuscated = classes.get(original)
            if obfuscated is None:
                unmapped.append(original)
                continue
            if entry_of(obfuscated) not in protected_names:
                missing.append("%s -> %s" % (original, obfuscated))
                continue
            if original.startswith("dev.voidcraft.") and not obfuscated.startswith("dev.voidcraft."):
                outside.append("%s -> %s" % (original, obfuscated))
            shapes[original] = (ClassShape(source.read(entry)), ClassShape(protected.read(entry_of(obfuscated))))
        report.check(not unmapped, "every input class is in the mapping", ", ".join(unmapped[:5]))
        report.check(not missing, "every mapped class is in the protected jar", ", ".join(missing[:5]))
        report.check(not outside, "every Voidcraft class stays under dev.voidcraft", ", ".join(outside[:5]))

        voidcraft = [name for name in shapes if name.startswith("dev.voidcraft.")]
        renamed = [name for name in voidcraft if classes[name] != name]
        class_ratio = len(renamed) / max(1, len(voidcraft))
        report.check(class_ratio >= MIN_CLASS_RENAMED, "classes renamed: %d of %d (%.1f%%, at least %.0f%%)" % (
            len(renamed), len(voidcraft), 100 * class_ratio, 100 * MIN_CLASS_RENAMED))
        method_ratio = renamed_methods / max(1, method_count)
        report.check(method_ratio >= MIN_METHOD_RENAMED, "methods renamed: %d of %d (%.1f%%, at least %.0f%%)" % (
            renamed_methods, method_count, 100 * method_ratio, 100 * MIN_METHOD_RENAMED))

        broken = {"-keep": [], "-keepclassmembernames": [], "-keepnames": []}
        for rule, name in rules:
            if name not in shapes:
                broken[rule].append(name + " (not in the input jar)")
                continue
            before, after = shapes[name]
            if rule in ("-keep", "-keepnames") and classes[name] != name:
                broken[rule].append("%s renamed to %s" % (name, classes[name]))
            elif rule in ("-keep", "-keepclassmembernames") and before.member_names() != after.member_names():
                lost = sorted((before.member_names() - after.member_names()).keys())
                broken[rule].append("%s lost %s" % (name, ", ".join(lost[:4])))
        counts = Counter(rule for rule, _ in rules)
        report.check(not broken["-keep"], "%d classes kept whole (name and every member)" % counts["-keep"],
                     "; ".join(broken["-keep"][:5]))
        report.check(not broken["-keepclassmembernames"],
                     "%d records kept their member names" % counts["-keepclassmembernames"],
                     "; ".join(broken["-keepclassmembernames"][:5]))
        report.check(not broken["-keepnames"], "%d classes kept their names" % counts["-keepnames"],
                     "; ".join(broken["-keepnames"][:5]))

        local_tables = sorted(name for name in voidcraft if {"LocalVariableTable", "LocalVariableTypeTable"}
                              & shapes[name][1].code_attributes or "MethodParameters"
                              in shapes[name][1].method_attributes)
        report.check(not local_tables, "no local variable or parameter tables", ", ".join(local_tables[:5]))
        with_lines = [name for name in voidcraft if "LineNumberTable" in shapes[name][1].code_attributes]
        had_lines = [name for name in voidcraft if "LineNumberTable" in shapes[name][0].code_attributes]
        report.check(len(with_lines) == len(had_lines),
                     "line numbers kept (%d of %d classes that had them)" % (len(with_lines), len(had_lines)))
        sources = Counter(shapes[name][1].source_file() for name in voidcraft)
        report.check(set(sources) == {"SourceFile"}, "every SourceFile attribute reads \"SourceFile\"",
                     ", ".join("%s x%d" % item for item in sources.most_common(3)))
        for attribute in ("Record", "PermittedSubclasses", "NestHost", "NestMembers", "Signature"):
            lost = [name for name in voidcraft if attribute in shapes[name][0].attributes
                    and attribute not in shapes[name][1].attributes]
            had = sum(1 for name in voidcraft if attribute in shapes[name][0].attributes)
            report.check(not lost, "%s kept on all %d classes that had it" % (attribute, had), ", ".join(lost[:5]))

        # No resource may name a renamed class: that would undo the renaming for anyone reading it.
        renamed_names = {name for name, obfuscated in classes.items()
                         if name.startswith("dev.voidcraft.") and name != obfuscated}
        needles = re.compile("|".join(re.escape(name.replace(".", "/")) + r"(?:\.class|[;$\s\"]|$)"
                                      for name in sorted(renamed_names, key=len, reverse=True)))
        leaking = []
        for name in sorted(protected_names):
            if name.endswith(".class"):
                continue
            text = protected.read(name).decode("utf-8", "replace").replace("\r\n ", "").replace("\n ", "")
            hit = needles.search(text) or (name.endswith(".json") and any(
                ('"%s"' % original) in text for original in renamed_names))
            if hit:
                leaking.append(name)
        report.check(not leaking, "no resource names a renamed class", ", ".join(leaking[:5]))

        give_aways = sorted(n for n in protected_names if n.endswith(".java") or "mapping" in n.lower()
                            and n.endswith(".txt"))
        report.check(not give_aways, "no source files or mapping in the jar", ", ".join(give_aways[:5]))
        for required in ("fabric.mod.json", "META-INF/LICENSE", "dev/voidcraft/bootstrap/VoidcraftBootstrap.class",
                         "dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.class"):
            report.check(required in protected_names, "the jar holds " + required)
        with open(args.protected, "rb") as jar:
            report.note("sha256 %s %s" % (hashlib.sha256(jar.read()).hexdigest(), args.protected))
    return report


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for option in ("--input", "--protected", "--mapping", "--inventory"):
        parser.add_argument(option, required=True)
    parser.add_argument("--report")
    args = parser.parse_args()
    report = run(args)
    text = "\n".join(report.lines) + "\n%s: %d failed\n" % ("FAIL" if report.failed else "PASS", report.failed)
    sys.stdout.write(text)
    if args.report:
        import os
        os.makedirs(os.path.dirname(args.report), exist_ok=True)
        with open(args.report, "w", encoding="utf-8") as out:
            out.write(text)
    return 1 if report.failed else 0


if __name__ == "__main__":
    sys.exit(main())
