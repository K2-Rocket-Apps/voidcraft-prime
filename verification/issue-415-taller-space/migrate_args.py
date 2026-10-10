"""A Phase B tool (Issue #415): append one argument to every call of a method in the files it is given.

    migrate_args.py '<call text up to and including the opening parenthesis>' '<argument to append>' file...

Every occurrence of the call text has `, <argument>` added just before its matching closing parenthesis, however many lines the
call spans and however deeply its own arguments nest. When the argument is `SlabBand.G1` the import is added if missing.
Used for `ContentCatalog.admit(`, `new PlacementJob(` and `StructureAudit.audit(`, whose callers in tests gain generation 1's band.
"""
import re
import sys


def migrate(path, marker, argument):
    s = open(path).read()
    out, i, n = [], 0, 0
    while True:
        j = s.find(marker, i)
        if j < 0:
            out.append(s[i:])
            break
        k = j + len(marker)
        depth = 1
        while depth:
            c = s[k]
            if c == "(":
                depth += 1
            elif c == ")":
                depth -= 1
            k += 1
        out.append(s[i:k - 1])
        out.append(", " + argument + ")")
        i = k
        n += 1
    s = "".join(out)
    if n and argument.startswith("SlabBand.") and "import dev.voidcraft.model.content.SlabBand;" not in s:
        s = re.sub(r"(import dev\.voidcraft\.model\.content\.[A-Za-z]+;\n)(?!import dev\.voidcraft\.model\.content)",
                   r"\1import dev.voidcraft.model.content.SlabBand;\n", s, count=1)
    open(path, "w").write(s)
    return n


if __name__ == "__main__":
    marker, argument = sys.argv[1], sys.argv[2]
    for path in sys.argv[3:]:
        print(path, migrate(path, marker, argument))
