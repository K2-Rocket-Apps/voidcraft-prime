# ADR-0162: Rename-only obfuscation of the distributed jar

- **Status:** **Accepted, 2026-11-15** (the owner approved it). Amendment 1 (below) records the owner's decision that
  every internal release publishes both jars. D6's player-facing website switch still needs its own action in the
  website repository and is not done here.
- **Issue:** [#702](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/702).
- **Plan:** [`VOIDCRAFT_PRIME_OBFUSCATION_PLAN.md`](../../VOIDCRAFT_PRIME_OBFUSCATION_PLAN.md) (#698, corrected by
  #699).
- **Amends:** [ADR-0128](0128-licence-distribution-and-release-channels.md) D2 and D3 only as D6 describes, and only
  once that approval is given.
- **Detail:** [`docs/obfuscation.md`](../obfuscation.md) (the compatibility inventory and how to maintain it).

## Context

ADR-0128 makes Voidcraft Prime closed source and all rights reserved, and its public alpha sends the jar to people
outside the team. A Fabric mod jar decompiles to readable Java. The largest single aid to reading it is its
identifiers: about 2,900 production classes whose names say what they do. The plan weighed ProGuard, R8, yGuard and
commercial obfuscators. It recommends ProGuard, renaming only, applied after Loom's `remapJar`, with a scoped keep set.

Renaming is safe only where nothing depends on a name at run time. The audit for this record (`docs/obfuscation.md`)
found six such surfaces in the code. The plan named three of them (entrypoints, mixins, `RecordCodec`). The audit
corrected one claim and added three:

- `MatchRecordCodec` writes hand-built JSON with literal keys. It is not `RecordCodec`, and match records need no
  keep rule.
- `RecordJson` renders Lumen's read-tool answers with record component names as the JSON keys the model reads.
- The Bug Recorder writes `Screen` and container-menu simple names into recordings and matches them on replay. It
  also takes the first two names of its own package as "Voidcraft's own" for screens and loggers.
- Two Voidcraft interfaces are implemented by mixins, and so are copied onto classes ProGuard never sees:
  `VsPlayerContinuity.Link` and `AppearanceRegion`.

## Decisions

**D1. ProGuard, renaming only.** Shrinking and optimisation are off (`-dontshrink`, `-dontoptimize`). There is no
string encryption, no control-flow obfuscation and no second obfuscator. There is no blanket `-dontwarn` or
`-ignorewarnings`. An unresolved reference is treated as a missing library, because a missing library hides which
methods override Minecraft's.

**D2. Release-only and opt-in.** The step runs on `remapJar`'s production (intermediary) output and nowhere else. It
is not part of `build`, `check` or `assemble`. Every existing gate keeps testing the unprotected classes exactly as
before. Minecraft, Fabric Loader, Fabric API, Valkyrien Skies, VS Core and the JDK are library inputs only. The
Gradle task takes them from Loom's resolved configurations, so they cannot drift from the build. Minecraft is given
to ProGuard with every dependency mod's access widener applied, as Fabric Loader applies them at run time. ProGuard
resolves only accessible members, and Voidcraft calls members that only the wideners make accessible.

**D3. The keep set comes from the code.** Two files hold the rules. `obfuscation/voidcraft.pro` is reviewed by hand
and holds the posture, the attributes and the rules that are not a class list. `obfuscation/compatibility-inventory.pro`
is generated from the code by `ObfuscationInventory`, and `ObfuscationInventoryTest` fails the build when the two
differ. The following are kept:

- both entrypoints;
- every class the eight mixin configs name (72) with all their members;
- the Voidcraft interfaces mixins implement;
- every type `RecordCodec` reaches from the crew snapshot and identity marks (sealed variants by simple name,
  records with their components and canonical constructors, including `HelmIntent.handling`);
- the member names of every record `RecordJson` reaches from the projections `ReadTools` renders;
- the names of Voidcraft screens and container menus;
- the `dev.voidcraft` package prefix;
- enum `values()` and `valueOf`.

The attributes `Record`, `PermittedSubclasses`, `Signature`, `*Annotation*`, `InnerClasses`, `EnclosingMethod`,
`NestHost`, `NestMembers`, `Exceptions`, `SourceFile` (renamed) and `LineNumberTable` are kept. Local variable and
parameter tables are dropped.

**D4. The mapping is a private, per-release diagnostic.** ProGuard's mapping is written outside the repository and is
never committed. It is never attached to a public or player-facing download. It is retained per release, indexed by
the release tag, and is what ReTrace uses to read a player's crash report. Anyone holding it can read the renamed
classes in crash reports. It is access-controlled diagnostic metadata, not a signing key. Saved data does not depend
on it: D3's kept names are what keep old saves readable. `-applymapping` is not used.

**D5. Proven on the protected jar, not on the development classes.** The protected jar counts as working only when
the exact protected file has passed these checks:

- it boots a packaged Fabric dedicated server and a packaged client (not `runServer` or `runClient`);
- every mixin applies;
- pre-obfuscation crew files decode;
- a protected client joins both a protected server and an unprotected one;
- an obfuscated stack trace retraces;
- a decompiler shows the renaming took effect.

Issue #702's later stages record each check with the command that ran it.

**D6. Channels (needs separate approval before it applies).** The internal GitHub Releases of ADR-0128 D3 keep their
current assets until the owner decides otherwise. For a player-facing channel, only the protected jar is published,
never the sources jar, the unprotected jar or the mapping. Its SHA-256 must match the artifact the protected-jar
tests ran against. The release integration is prepared with this switch off. Turning it on is the owner's decision
and is recorded as an amendment here.

## Amendment 1 — internal releases publish both jars (owner, 2026-11-15)

The owner approved this ADR and decided that the internal GitHub Release channel (ADR-0128 D3; the dev team, not
players) publishes **both** jars on **every** release — every merge into `main`, `develop` or `qa`, not only a manual
run. Each release now carries the ordinary jar, the sources jar (unchanged) and the rename-only `-protected.jar` with
its SHA-256, all built and tested from the same commit, so the team can download and compare both. The ProGuard
mapping stays a restricted Actions artifact, never a Release asset (D4). `release.yml` builds the protected jar on
every release with an escape hatch (`skip_protected_jar`) for a ProGuard breakage.

This changes only the internal channel. **D6's player-facing switch is unchanged by this amendment**: the website
(`K2-Rocket-Apps/voidcraft-prime-website`) still serves players the unprotected jar until that switch is flipped in
the website repository, which is a separate action this repository does not perform.

## Consequences

- A new class that Mixin, a codec or the Bug Recorder finds by name fails `ObfuscationInventoryTest` until
  `./gradlew writeObfuscationInventory` is run and the difference reviewed. A new mixin in an existing config, or a
  new crew record, is picked up automatically on regeneration.
- What stays readable after renaming: everything kept above (the mixin set and the crew save format among them), all
  string literals, and all structure and control flow. ADR-0128's server-authoritative design is what protects
  gameplay. Obfuscation is deterrence, not a security boundary. ADR-0128's note on LGPL §4 is unchanged: renaming
  Voidcraft does not stop anyone replacing or debugging Valkyrien Skies.
- Log lines name renamed classes when they print a class name. Crash triage needs the mapping for that release.

## Rejected options

- **R8.** It targets DEX, and its aggressive defaults conflict with Mixin and reflection (plan section 3).
- **Rewriting the mixin configs and refmap after renaming mixins.** Fragile, and it buys little: the mixin set is
  small and mostly names Minecraft's own members.
- **Keeping all record component names in `model` and `contract`.** Simpler, but it keeps about 750 records' field
  names where 73 are needed.
- **String encryption and control-flow obfuscation.** Deferred by the plan (sections 4.4 and 4.5); out of scope for
  #702.
