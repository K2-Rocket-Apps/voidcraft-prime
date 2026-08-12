# Issue #4 bootstrap verification

Executable evidence for
[`CrazyMan28/voidcraft-prime#4`](https://github.com/CrazyMan28/voidcraft-prime/issues/4).

Unlike Issues #1–#3, this issue's harness is not a separate build. The thing being
verified *is* the repository's build, so the checks live in `gradle/` and
`scripts/` where they run on every change, and this directory holds only the
archived output.

## What runs, and what each thing actually proves

| Command | Proves |
|---|---|
| `./gradlew build` | every module compiles on JDK 17, unit tests pass, and all gates below run |
| `./gradlew checkFormat` | no CRLF, trailing whitespace, tab indentation, BOM, missing final newline, or code line over 120 columns |
| `./gradlew checkArchitectureSources` | ADR-0002 boundaries hold in source (fast, reports `file:line`) |
| `./gradlew checkArchitectureBytecode` | ADR-0002 boundaries hold in compiled classes — the authoritative gate ADR-0002 required this issue to add |
| `./gradlew verifySelectedPins` | the resolved graph matches the exact ADR-0001 pins and no excluded optional integration reappeared |
| `./gradlew verifyClientOnlyPackaging` | the built jar marks every client class client-only, so a dedicated server cannot load one |
| `scripts/dedicated-server-smoke.sh` | a headless dedicated server boots with the mod, runs no client code, and shuts down cleanly on a console command |
| `scripts/client-smoke.sh` | the development client starts, creates a GL context, completes its resource reload, and stops without errors |
| `scripts/gate-failure-experiments.sh` | every gate above still fails when a matching defect is seeded |
| `scripts/fresh-clone-build.sh` | a real `git clone` builds green with an empty Gradle cache |

## The two architecture gates, and why there are two

ADR-0002 accepted a source-level rule engine and stated its own limits: it cannot
see a type inferred through `var`, a generated source, or a Kotlin declaration
that is public without saying so. It then made closing that gap an Issue #4
obligation — *"add a bytecode-level dependency check over the compiled classes as
the authoritative gate, with this source scan kept as the fast pre-commit lint."*

Both gates read the same committed rules file,
[`../issue-2-architecture/rules/module-rules.txt`](../issue-2-architecture/rules/module-rules.txt).
The source gate is the **reviewed ADR-0002 implementation itself**, compiled
directly from `verification/issue-2-architecture/tools/src` rather than forked, so
the rule that runs in CI is the rule that was reviewed. The bytecode gate is new,
depends on the JDK alone — it parses class files directly rather than adding a
bytecode library to ADR-0001's pinned graph — and attributes each class to a
module by the class's own package, because the six platform modules share one
compilation unit.

`gate-failure-experiments.sh` demonstrates the difference rather than asserting
it. It seeds a composition-root class that acquires a `net.minecraft.network`
type through `var` without any source file naming that package, then requires
that **the source scan passes and the bytecode gate fails**. If the source scan
ever starts catching that case, the experiment fails and says so.

### What review found in the gate itself

An independent reviewer attacked the bytecode gate by compiling fixtures and
running the real checker, and confirmed four ways to make it **miss** a real
violation. Every one was fixed and every one now has a regression test:

| Evasion | Why the gate missed it |
|---|---|
| A `dev.voidcraft.*` package that no module prefix owns | attribution returned no module and the class was skipped entirely, exempting it from every rule at once |
| `implements Supplier<ServerShip>`, and `<T extends Serializable & ServerShip>` | the class's own `Signature` never reached the signature check, and interface-first erasure keeps the type out of every descriptor |
| `public void go() throws ShipFault` | the `Exceptions` attribute was skipped, so a thrown type never reached the signature check |
| `@Types({ Minecraft[].class })` | the annotation descriptor sweep required a leading `L`, so an array descriptor was rejected |

The review also caught a **false positive introduced by an earlier fix in this
same PR**: a heuristic that treated any `(`…`;` UTF-8 constant as a method
descriptor flagged the string literal `"(x, y) coordinates: Lat/Long; degrees"`
as a reference to `at.Long`, failing the build with no suppression available.
That heuristic was removed — declared members' descriptors are recorded directly,
so it was redundant — and a prose fixture now guards it.

Coverage told the same story: the generic-signature branch, the long/double
double-slot rule, the interface loop, and the array-descriptor branch had **zero**
test coverage and could have been deleted without failing a test. They are
covered now.

Two consequences worth stating plainly. First, on the four evasions above the
"authoritative" gate was *weaker* than the source lint it supersedes, which
caught all four — the pair is complementary in both directions, not a hierarchy.
Second, every defect found in this issue's work was found by an adversarial
attempt to break it, never by reading it.

### Honest limits

- The bytecode gate cannot see a reference assembled at runtime from string
  fragments, or one that exists only in a resource it does not read. The source
  scan covers reflection-by-string and mod metadata. Neither is complete alone.
- The six platform modules share a compile classpath, so a forbidden edge between
  two of them is caught by the gates rather than by the compiler. The eight inward
  modules are separate Gradle projects whose `api` edges are the approved ADR-0002
  edges, so for those the compiler rejects a forbidden edge first.
- Coverage verification is scoped to `dev.voidcraft.buildtools.*`. Re-asserting a
  number over the imported ADR-0002 engine would either pass by accident or push
  someone into duplicating evidence that already exists.

## Archived evidence

| File | Contents |
|---|---|
| [`evidence/runner-isolation-probe.txt`](evidence/runner-isolation-probe.txt) | before/after of the self-hosted runner identity split, run on the runner VM |
| [`evidence/linux-x86_64-jdk17/environment.txt`](evidence/linux-x86_64-jdk17/environment.txt) | host, JDK, and toolchain fixture for the runs below |
| [`evidence/linux-x86_64-jdk17/dedicated-server-smoke.txt`](evidence/linux-x86_64-jdk17/dedicated-server-smoke.txt) | headless dedicated-server boot and clean shutdown |
| [`evidence/linux-x86_64-jdk17/client-smoke.txt`](evidence/linux-x86_64-jdk17/client-smoke.txt) | development client startup under a virtual framebuffer |
| [`evidence/linux-x86_64-jdk17/gate-failure-experiments.txt`](evidence/linux-x86_64-jdk17/gate-failure-experiments.txt) | every gate observed failing on a seeded defect |
| [`evidence/linux-x86_64-jdk17/fresh-clone-build.txt`](evidence/linux-x86_64-jdk17/fresh-clone-build.txt) | empty-cache build from a real clone, with timing and artifact sizes |
| [`evidence/linux-x86_64-jdk17/source-boundary.txt`](evidence/linux-x86_64-jdk17/source-boundary.txt) | ADR-0002 source scan over `modules/` |
| [`evidence/linux-x86_64-jdk17/bytecode-boundary.txt`](evidence/linux-x86_64-jdk17/bytecode-boundary.txt) | ADR-0002 bytecode gate over every compiled class root |
| [`evidence/linux-x86_64-jdk17/format-check.txt`](evidence/linux-x86_64-jdk17/format-check.txt) | formatting gate over the authored file set |
| [`evidence/linux-x86_64-jdk17/test-summary.txt`](evidence/linux-x86_64-jdk17/test-summary.txt) | unit test counts and coverage by package |
| [`evidence/linux-x86_64-jdk17/performance-baseline.txt`](evidence/linux-x86_64-jdk17/performance-baseline.txt) | cold/warm/incremental build times and artifact sizes, and why no tick baseline is claimed |

## What this issue does not claim

- **No gameplay exists.** Twelve of the fourteen modules contain no source at all.
  The two entry points log one line each and register nothing.
- **The client evidence is weaker than the server evidence.** The server smoke
  asserts a full boot-to-clean-shutdown cycle. The client run happens under a
  virtual framebuffer with software rendering on a host with no sound card, so it
  proves startup and stability, not that a human saw the title screen and not
  anything about a real GPU driver.
- **Nothing here measures performance.** Build timings are recorded as reference
  data. ADR-0003's budgets remain unmeasured against Minecraft and Valkyrien
  Skies; Issue #5 owns that.
- **The runner boundary is a POSIX user boundary, not a sandbox.** It stops one
  repository's job reading another's credentials. It does not contain a kernel
  escape, which is why the policy in [`../../docs/RUNNERS.md`](../../docs/RUNNERS.md)
  keeps every secret off this pool rather than relying on the boundary alone.
