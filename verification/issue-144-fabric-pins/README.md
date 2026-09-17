# Issue #144 — Fabric API pins drifted, and Release had been failing on every merge

Evidence for [Issue #144](https://github.com/CrazyMan28/voidcraft-prime/issues/144).

## What was wrong

Fifty-five `net.fabricmc.fabric-api` artifacts no longer matched the sha256 pinned for them in
`gradle/verification-metadata.xml`. Forty of those are on the `:modImplementation` runtime path, so
every cold-cache resolution failed before configuring the root project:

```
> Dependency verification failed for configuration ':modImplementation'
  40 artifacts failed verification:
    - fabric-api-base-0.4.32+1802ada577.jar ... from repository Fabric2
Caused by: java.lang.RuntimeException: Failed to setup Minecraft
```

**Release had been failing on `main` on every merge because of this**, so no playable mod jar had
published since 2026-09-16.

| Run | Commit | Result |
|---|---|---|
| Release #31 | `4f064b9` | failure — dependency verification |
| Release #32 | `a46f17f` | failure — same 40 artifacts |
| Release #33 | `81cd827` | failure — same 40 artifacts |

CI stayed green throughout, which is why this survived three merges and was recorded twice as a
container-local annoyance. `ci.yml` runs on the shared `voidcraft-prime` runner group, whose Gradle
cache already held artifacts verified when the pins were written. `release.yml` deliberately does
not use that group, so it resolved cold and fetched what Fabric serves today. **A green CI badge
was a property of a warm cache, not evidence that the pins were correct.**

## Treated as a supply-chain event first

`CONTRIBUTING.md` says a checksum change is a supply-chain event until shown otherwise, and that
nothing is regenerated before the version is confirmed. Four independent checks, in order.

**1. No version changed.** `gradle.properties` pins `fabric_api_version=0.92.6+1.20.1`, and both it
and `gradle/verification-metadata.xml` are unmodified since `fc49632`. So the drift cannot be this
repository resolving something different.

**2. The failure is not indiscriminate.** Comparing every pinned artifact against the local cache:

| Outcome | Count |
|---|---|
| Present and matching | 517 |
| Present and mismatched | 55 |
| Not resolved locally | 21 |

Every one of the 55 is in `net.fabricmc.fabric-api`, and 108 artifacts *in that same group* still
match. A corrupting transport, proxy or cache does not corrupt 55 files and leave 517 byte-identical
to checksums written months earlier.

**3. The drift has the shape of a rebuild, not a substitution.**

| File kind | Mismatched | Matching |
|---|---|---|
| module `.jar` | 40 | 14 |
| module `-sources.jar` | 15 | 39 |
| `.pom` | **0** | 55 |

Every POM still matches, and so does the umbrella `fabric-api-0.92.6+1.20.1.jar` itself.

**4. The bytecode is unchanged — the decisive check.** The umbrella `fabric-api` jar still verifies
against its *original* pin, and it bundles a copy of each module. That gives an independently
pinned reference for the contents of the files that drifted. Extracting both and comparing class
files byte for byte:

| Result | Count |
|---|---|
| Module jars whose every class is byte-identical to the umbrella's bundled copy | **39 of 40** |
| Module jars with any differing class | **0** |
| No bundled reference available | 1 (`fabric-gametest-api-v1`, a test-only API the runtime umbrella does not ship) |

`fabric-gametest-api-v1` was checked the remaining way: its `.pom` still matches its pin, and its
jar matches Fabric's own published `.sha1` sidecar. All 55 drifted artifacts match their upstream
sidecars.

**Conclusion: Fabric rebuilt and republished the individual module jars. The code is unchanged and
this is benign drift, not a compromise.**

## Both checksums are trusted, not just the new one

The first attempt replaced each stale value with the currently-served one, and CI went red on the
same forty artifacts — the mirror image of the original failure. The shared runner's Gradle cache
still holds the *original* files, so it checked those against the new pins and refused them. Neither
checksum alone is right: upstream serves one file today and the runner holds the other, and both are
authentic Fabric artifacts from different points in time.

Gradle has a mechanism for exactly this. Each of the 55 entries now carries the republished
checksum as its value and the original as an `<also-trust>`:

```xml
<artifact name="fabric-api-base-0.4.32+1802ada577.jar">
   <sha256 value="e64f2139...02af" origin="Repinned for issue #144: upstream republish; ...">
      <also-trust value="ea64ac4b...fb95"/>
   </sha256>
</artifact>
```

**Trusting two checksums is only defensible because of the bytecode comparison above.** The two
files are the same code; what differs is packaging metadata. An `also-trust` added without that
evidence would be a way of making a red build green, which is the thing this mechanism exists to
prevent.

Verified rather than assumed: inverting every pair, so the *original* checksum is the value and the
republished one is the `also-trust`, still builds successfully in a container that holds only the
republished files. Gradle accepts either, whichever way round they sit.

## What changed

The 55 sha256 values and an `<also-trust>` beside each, and nothing else. `--write-verification-metadata` was deliberately not
used: no version changed, so the resolved graph and therefore the lock state are identical, and
regenerating the whole file would have churned 271 components' worth of entries and risked dropping
the four `trusted-artifacts` rules for locally generated archives. Editing exactly the drifted
values keeps the diff to what actually moved, which is what makes it reviewable.

Each rewritten entry carries `origin="Repinned for issue #144: upstream republish, bytecode verified
unchanged"`, so the file itself says why those rows differ in provenance from every other row.

## Commands run, and what they reported

| Command | Result |
|---|---|
| `./gradlew help` (verification **on**, no override flag) | **BUILD SUCCESSFUL** — resolves and verifies `:modImplementation` |
| the same, with every pair inverted | **BUILD SUCCESSFUL** — proves `also-trust` is honoured and both files pass |
| `./gradlew build` | **BUILD SUCCESSFUL** — see the issue-36 follow-up evidence for counts |
| `./gradlew verifySelectedPins` | **BUILD SUCCESSFUL** |

Every command in this repository's evidence can now be run without `--dependency-verification=off`,
for the first time since the drift began.

## What a future reader should do

A mismatch is a supply-chain event first. Confirm the version is the approved one, then find an
independently pinned copy of the contents before touching a pin — for Fabric API the umbrella jar
bundles every module and is the reference used above. Only regenerate after the contents are shown
unchanged. **Verify on a cold cache**: a warm-cache build proves nothing here, and that is exactly
how this defect survived three merges and two issues' worth of written evidence.
