"""Seeded-defect tests for scripts/protected-jar-check.py (Issue #702).

Each test compiles a tiny "input" jar and a hand-renamed "protected" jar with javac, writes the mapping that
relates them, and checks that the checker passes the faithful pair and fails each defect. Run with
`python3 -m unittest discover -s scripts -p test_protected_jar_check.py -v` (`./gradlew testProtectedJarCheck`).
"""

import importlib.util
import os
import shutil
import subprocess
import tempfile
import unittest
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = importlib.util.spec_from_file_location("protected_jar_check", os.path.join(HERE, "protected-jar-check.py"))
CHECK = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CHECK)

ORIGINAL = {
    "dev/voidcraft/demo/Kept.java": """package dev.voidcraft.demo;
public final class Kept { public int count; public int count() { return count; } }
""",
    "dev/voidcraft/demo/Pair.java": """package dev.voidcraft.demo;
public final class Pair { public int left; public int right; public int left() { return left; } }
""",
} | {"dev/voidcraft/demo/Worker%d.java" % i: """package dev.voidcraft.demo;
public final class Worker%d { private int total; public int run(int step) { int next = total + step; total = next;
 return next; } public int peek() { return total; } }
""" % i for i in range(20)}

RENAMED = {
    "dev/voidcraft/demo/Kept.java": ORIGINAL["dev/voidcraft/demo/Kept.java"],
    "dev/voidcraft/demo/a.java": """package dev.voidcraft.demo;
public final class a { public int left; public int right; public int left() { return left; } }
""",
} | {"dev/voidcraft/demo/b%d.java" % i: """package dev.voidcraft.demo;
public final class b%d { private int a; public int a(int b) { int c = a + b; a = c; return c; } public int b() {
 return a; } }
""" % i for i in range(20)}


def mapping_text():
    lines = ["dev.voidcraft.demo.Kept -> dev.voidcraft.demo.Kept:",
             "    int count -> count", "    1:1:int count() -> count",
             "dev.voidcraft.demo.Pair -> dev.voidcraft.demo.a:",
             "    int left -> left", "    int right -> right", "    1:1:int left() -> left"]
    for i in range(20):
        lines += ["dev.voidcraft.demo.Worker%d -> dev.voidcraft.demo.b%d:" % (i, i),
                  "    int total -> a", "    2:3:int run(int) -> a", "    3:3:int peek() -> b"]
    lines += ["%s -> %s:" % (marker, marker) for marker in MARKERS]
    return "\n".join(lines) + "\n"


MARKERS = ["dev.voidcraft.bootstrap.VoidcraftBootstrap", "dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap"]

INVENTORY = """-keep class dev.voidcraft.demo.Kept { *; }
-keepclassmembernames class dev.voidcraft.demo.Pair { <fields>; <methods>; }
"""


class ProtectedJarCheckTest(unittest.TestCase):

    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.input = self.jar("input", ORIGINAL, debug="lines,source,vars")
        self.protected = self.jar("protected", RENAMED, debug="lines,source")
        self.mapping = self.write("mapping.txt", mapping_text())
        self.inventory = self.write("inventory.pro", INVENTORY)

    def tearDown(self):
        shutil.rmtree(self.dir)

    def write(self, name, text):
        path = os.path.join(self.dir, name)
        with open(path, "w", encoding="utf-8") as out:
            out.write(text)
        return path

    def jar(self, name, sources, debug, resources=None, source_file="SourceFile"):
        src = os.path.join(self.dir, name + "-src")
        classes = os.path.join(self.dir, name + "-classes")
        os.makedirs(classes)
        files = []
        for path, text in sources.items():
            full = os.path.join(src, path)
            os.makedirs(os.path.dirname(full), exist_ok=True)
            with open(full, "w", encoding="utf-8") as out:
                out.write(text)
            files.append(full)
        subprocess.run(["javac", "--release", "17", "-g:" + debug, "-d", classes] + files, check=True,
                       capture_output=True)
        jar = os.path.join(self.dir, name + ".jar")
        with zipfile.ZipFile(jar, "w") as out:
            for root, _, names in os.walk(classes):
                for each in names:
                    full = os.path.join(root, each)
                    with open(full, "rb") as handle:
                        data = handle.read()
                    if name.startswith("protected") and source_file is not None:
                        data = rename_source_file(data, source_file)
                    out.writestr(os.path.relpath(full, classes), data)
            for entry, data in (resources or {"fabric.mod.json": b"{}", "META-INF/LICENSE": b"terms"}).items():
                out.writestr(entry, data)
            with open(os.path.join(classes, "dev/voidcraft/demo/Kept.class"), "rb") as handle:
                marker_bytes = handle.read()
            if name.startswith("protected") and source_file is not None:
                marker_bytes = rename_source_file(marker_bytes, source_file)
            for marker in ("dev/voidcraft/bootstrap/VoidcraftBootstrap.class",
                           "dev/voidcraft/adapter/fabric/client/VoidcraftClientBootstrap.class"):
                out.writestr(marker, marker_bytes)
        return jar

    def check(self, **overrides):
        args = type("Args", (), {"input": self.input, "protected": self.protected, "mapping": self.mapping,
                                 "inventory": self.inventory})()
        for key, value in overrides.items():
            setattr(args, key, value)
        return CHECK.run(args)

    def failures(self, report):
        return [line for line in report.lines if line.startswith("FAIL")]

    def test_a_faithful_pair_passes(self):
        report = self.check()
        self.assertEqual([], self.failures(report), "\n".join(report.lines))

    def test_a_kept_class_that_was_renamed_fails(self):
        self.inventory = self.write("inventory.pro", INVENTORY + "-keep class dev.voidcraft.demo.Worker0 { *; }\n")
        self.assertTrue(any("kept whole" in line for line in self.failures(self.check())))

    def test_a_record_that_lost_its_member_names_fails(self):
        renamed = dict(RENAMED)
        renamed["dev/voidcraft/demo/a.java"] = "package dev.voidcraft.demo;\npublic final class a { public int a; public int b; public int c() { return a; } }\n"
        self.protected = self.jar("protected2", renamed, debug="lines,source")
        self.assertTrue(any("member names" in line for line in self.failures(self.check())))

    def test_local_variable_tables_left_in_fail(self):
        self.protected = self.jar("protected3", RENAMED, debug="lines,source,vars")
        self.assertTrue(any("local variable" in line for line in self.failures(self.check())))

    def test_a_changed_resource_fails(self):
        self.protected = self.jar("protected4", RENAMED, debug="lines,source",
                                  resources={"fabric.mod.json": b"{\"x\":1}", "META-INF/LICENSE": b"terms"})
        self.assertTrue(any("byte-identical" in line for line in self.failures(self.check())))

    def test_a_jar_that_was_not_renamed_fails(self):
        self.protected = self.input
        identity = "\n".join("%s -> %s:" % (n, n) for n in ["dev.voidcraft.demo.Kept", "dev.voidcraft.demo.Pair"]
                             + ["dev.voidcraft.demo.Worker%d" % i for i in range(20)] + MARKERS) + "\n"
        self.mapping = self.write("identity.txt", identity)
        failed = self.failures(self.check())
        self.assertTrue(any("classes renamed" in line for line in failed))
        self.assertTrue(any("SourceFile" in line for line in failed))

    def test_a_resource_naming_a_renamed_class_fails(self):
        # The defect stage 3 found: Loom's Fabric-Loom-Client-Only-Entries listed original class paths.
        resources = {"fabric.mod.json": b"{}", "META-INF/LICENSE": b"terms",
                     "META-INF/client-entries.txt": b"dev/voidcraft/demo/Worker3.class;assets/x.png"}
        self.input = self.jar("input2", ORIGINAL, debug="lines,source,vars", resources=resources)
        self.protected = self.jar("protected5", RENAMED, debug="lines,source", resources=resources)
        self.assertTrue(any("names a renamed class" in line for line in self.failures(self.check())))

    def test_a_source_file_in_the_jar_fails(self):
        with zipfile.ZipFile(self.protected, "a") as out:
            out.writestr("dev/voidcraft/demo/Kept.java", "class Kept {}")
        self.assertTrue(any("no source files" in line for line in self.failures(self.check())))


def rename_source_file(data, value):
    """Rewrites the SourceFile attribute's Utf8 constant, as ProGuard's -renamesourcefileattribute does."""
    shape = CHECK.ClassShape(data)
    current = shape.source_file()
    if current is None:
        return data
    old = current.encode("utf-8")
    new = value.encode("utf-8")
    marker = len(old).to_bytes(2, "big") + old
    return data.replace(b"\x01" + marker, b"\x01" + len(new).to_bytes(2, "big") + new, 1)


if __name__ == "__main__":
    unittest.main()
