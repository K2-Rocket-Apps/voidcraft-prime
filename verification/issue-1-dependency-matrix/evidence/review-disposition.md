# Review disposition

Two independent reviews were performed before Issue #1 was committed:

1. a read-only Codex subagent audit against the complete GitHub issue and
   working tree;
2. a read-only Claude Opus audit in a network-isolated-from-GitHub-write,
   capability-dropped container using the curated issue artifacts.

The Claude report is preserved verbatim in
[`claude-cross-model-review.txt`](claude-cross-model-review.txt) with
`review_exit_status=0` and concludes `NO BLOCKERS`.

## Blocking findings resolved before the Claude verdict

- `VISION.md` status, Issue #1 checkbox, next issue, blockers, and D-001 were
  updated.
- `verification-inputs.sha256` was expanded from six entries to every one of
  the 18 harness inputs; the final clean-cache run regenerated it.
- Exact native/API artifact URLs, hashes, commands, ABI output, and positive and
  negative JNI evidence were archived.
- API inventory rows now name their owning VS Fabric/Core module, and the
  internal backend enum/config ownership is explicit.

## Claude follow-up findings

- **M1 resolved:** generated-artifact trust was narrowed from
  `loom_mappings_.*` to the exact selected
  `loom_mappings_1_20_1_layered_hash_2198_v2.*` prefix, and `loom` trust now
  names only the `mappings` artifact. A final empty-cache attempt then exposed
  nondeterministic raw ZIP bytes in Loom's four virtual split-Minecraft
  coordinates; those are trusted by exact group/name/version, while the
  downloaded `com.mojang:minecraft:1.20.1` input remains checksummed. The final
  passing empty-cache/offline run validates this complete narrowed set.
- **M2 resolved:** ADR-0001 now distinguishes the separately fetched/hashed
  embedded Krunch coordinates from Gradle-resolved lockfile entries.
- **M3 retained as an explicit follow-up:** Linux x86-64/JDK 17 is the one
  primary build fixture required by Issue #1. Windows and other packaged native
  targets remain unqualified until Issue #5 supplies hardware-backed runtime
  evidence.
- **L1 documented:** the absent historical `com.jozufozu.flywheel` group is a
  deliberate defensive exclusion.
- **L2 retained:** signature verification is disabled because the dependency
  ecosystem is not uniformly signed; SHA-256 artifact and metadata verification
  remains mandatory.
- **L3 retained:** the JOML compile-only exclusion is verified for Minecraft
  1.20.1 and must be re-evaluated by any Minecraft/VS migration issue.
