# Releasing the protected jar

How the rename-only protected jar (Issue #702, [ADR-0162](decisions/0162-rename-only-obfuscation-of-the-distributed-jar.md))
fits into CI and the release pipeline, and the exact, still-disabled procedure for serving it to players. The
obfuscation itself is in [`docs/obfuscation.md`](obfuscation.md).

**Nothing here is active for players yet.** ADR-0162 D6 needs the owner's explicit approval before the website
serves a protected jar, and that switch lives in the website repository, which this work does not touch.

## What is active now

### Every pull request (CI)

`.github/workflows/ci.yml` runs a **`protected-jar`** job, last in the existing chain and in the same
`voidcraft-prime-shared-runner` group — no new concurrency group. It:

1. builds the protected jar and checks it against its input (`./gradlew verifyProtectedJar`);
2. boots it as a **packaged** dedicated server (`VOIDCRAFT_SERVER_JAR=… scripts/dedicated-server-smoke.sh`, not
   `runServer`);
3. runs `scripts/protected-jar-live.py --phases persistence,decompile,server` — crew-fixture compatibility, a
   ReTrace, a Vineflower decompilation, and ship systems on a packaged server.

It is an **addition**. Every other job still tests the unprotected development build exactly as before, so a
problem in obfuscation cannot hide a problem there, or the other way round. It runs even if an earlier Minecraft
job failed (it needs only `build`), so its verdict is always reported, and it never uploads the mapping or a jar —
only reports.

The client pairings, Sodium/Iris and capital-hull timing (`--phases multiplayer,renderers,perf`) are about an
hour more, so they run only on a manual **Run workflow → CI** with **full_protected_jar** ticked.

### The development build

Unchanged. `./gradlew build`, `check` and `assemble` never run ProGuard; their task graphs are identical to
before this work (160 / 128 / 67 tasks). The `proguard` configuration is locked and checksummed like every other,
and no normal build resolves it.

## Every internal release publishes both jars (owner-approved, ADR-0162 Amendment 1)

On **every** release — every merge into `main`, `develop` or `qa` — the internal GitHub Release (ADR-0128 D3; the dev
team, not players) now carries **both** jars, built and tested from the same commit:

- `voidcraft-prime-<version>.jar` — the ordinary build (readable names), plus the sources jar, as before;
- `voidcraft-prime-<version>-protected.jar` and its `.sha256` — the rename-only obfuscated build. `release.yml` runs
  `verifyProtectedJar` and `scripts/check-player-download.py` on it first.

So you can download and compare both from the same release. The ProGuard `mapping.txt` (and `seeds.txt` and the
check report) is archived as a **restricted Actions artifact** `proguard-mapping-<tag>`, kept 90 days — downloadable
only by people with repository access, the dev team and not players — and is **never** a Release asset and never
committed.

Escape hatch: if ProGuard is ever broken, a manual **Actions → Release → Run workflow** with **skip_protected_jar**
ticked publishes the ordinary jar without the protected one. A normal merge never sets it, so both jars ship.

### Reading a player's crash report

Fetch `proguard-mapping-<tag>` for the build the player ran, then:

```bash
./gradlew retraceProtected \
  -Pvoidcraft.retraceMapping=mapping.txt \
  -Pvoidcraft.retraceInput=player-crash.txt \
  -Pvoidcraft.retraceOutput=readable.txt
```

Keep the mapping access-controlled: anyone holding it can read the renamed names in crash reports. It is not a
signing key, and saved data does not depend on it (ADR-0162 D4).

## The public-release switch (NOT activated; needs owner approval)

The player-facing channel is the **website** download (`K2-Rocket-Apps/voidcraft-prime-website`,
`content/client-releases.json`), served content-addressed by SHA-256. Its publication checklist
(`docs/CONTENT.md` there) takes the jar from the internal GitHub Release. Today that is the **unprotected** jar.

Switching players to the protected jar is a website change plus an owner approval, done **only** when ADR-0162 D6
is accepted. This repository does not make it. When the owner approves, the website operator's existing checklist
changes in exactly one way:

1. The owner approves an exact protected build: its version, source commit and the protected jar's SHA-256.
2. Take `…-protected.jar` from that build's internal Release (produced by the manual run above), **not** the plain
   jar and **never** the sources jar.
3. Before upload, run, against that downloaded file and the SHA-256 the release recorded:

   ```bash
   python3 scripts/check-player-download.py <the downloaded jar> --sha256 <the release's protected-jar SHA-256>
   ```

   It passes only when the file is byte-for-byte the tested protected jar, is named `…-protected.jar`, carries
   `META-INF/LICENSE`, holds no `.java` source and no mapping, and most of its classes are renamed. It fails the
   unprotected jar and the sources jar.
4. Upload it to the downloads disk at `client/<sha256>/<name>`, add the manifest entry with the approval record,
   and follow the rest of the website's checklist (`site:verify --digest`, deploy, re-download and compare).

**What must never reach players, on any channel:** the sources jar, the unprotected jar, or the mapping. The
website serves one content-addressed file per release and nothing else; the mapping stays an internal artifact.

Until all of that is approved and done, players keep getting the unprotected jar they get today, and no code in
this repository changes that.
