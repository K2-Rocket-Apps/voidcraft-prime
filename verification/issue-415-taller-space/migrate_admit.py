"""Append SlabBand.G1 as the last argument of every ContentCatalog.admit( call in the given files; add the import."""
import sys, re

def migrate(path):
    s = open(path).read()
    out, i, n = [], 0, 0
    marker = "ContentCatalog.admit("
    while True:
        j = s.find(marker, i)
        if j < 0:
            out.append(s[i:]); break
        k = j + len(marker); depth = 1
        while depth:
            c = s[k]
            if c == "(": depth += 1
            elif c == ")": depth -= 1
            k += 1
        # k is one past the matching ')'
        out.append(s[i:k - 1]); out.append(", SlabBand.G1)"); i = k; n += 1
    s = "".join(out)
    if n and "import dev.voidcraft.model.content.SlabBand;" not in s:
        s = re.sub(r"(import dev\.voidcraft\.model\.content\.[A-Za-z]+;\n)(?!import dev\.voidcraft\.model\.content)", r"\1import dev.voidcraft.model.content.SlabBand;\n", s, count=1)
    open(path, "w").write(s)
    return n

for path in sys.argv[1:]:
    print(path, migrate(path))
