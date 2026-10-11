# Issue #426 security triage

Independent GPT-6.1 Sol review, 2026-10-09. No dependency pins were changed,
and no Gradle or game client was launched during this review. This is scoped
advisory triage, not a claim that the entire baseline is vulnerability-free.

## Dependency findings

Reviewed `build/security-tools/dependency-check-report/dependency-check-report.json`:
Dependency-Check 13.0.0, NVD last-modified 2026-10-08T17:46:19Z, 38 dependencies
with matches and 20 distinct CVE IDs. Read report descriptions and inspected the
actual remapped VS 2.4.11 jar with ZIP constant-pool searches and `javap -c -p` /
`javap -v -p`; this included `VSJacksonUtil`, `VSPipelineSerializer`, YAMLParser
and the classes carrying Jackson type annotations.

| Finding | Applicability in examined runtime |
|---|---|
| Fabric matches for Loom Desktop CVE-2019-14432 / CVE-2024-23742 | Incorrect product identity: a Fabric Loom mapping prefix is not the Electron video-recording application. |
| Fabric matches for Rust containers/model, Go containers/common, BigTree Events, MediaWiki Report, hapi/content and dilawar sound | Incorrect product identities. These Java Fabric modules/source jars do not contain those Rust/Go/PHP/JavaScript/C++ implementations. |
| Kotlin CVE-2020-29582 | Detected stdlib 2.0.0 is later than the advisory's fixed 1.4.21. |
| Kotlin CVE-2026-53914 | Concerns unsafe compiler build-cache metadata deserialization; the matched Kotlin stdlib/JDK7 runtime jars do not implement the compiler build cache. This does not assess separately installed Kotlin build tooling or remote build-cache trust. |
| SnakeYAML 1.33 CVE-2022-1471 | Real affected library version. No direct VS SnakeYAML Constructor/load call was found. Bundled Jackson YAMLParser uses SnakeYAML ParserImpl events, not object construction through the vulnerable Constructor. No reachable untrusted object-construction path was established; this is not a claim that 1.33 is patched. |
| Jackson 2.14.0 CVE-2026-54512 / CVE-2026-54513 | Real affected library version. No non-Jackson class in the inspected VS jar invokes default-typing activation, BasicPolymorphicTypeValidator or allowIfSubTypeIsArray. Collision shapes and joints use NAME with declared subtypes. Persisted VSPipelineData does use MINIMAL_CLASS: polymorphism exists, but no attacker-controlled approved generic-container type-ID path or array-allowlist configuration required by these advisories was established. Preserve this distinction; do not report all Jackson alerts as false package matches. |
| Jackson CVE-2026-54514 / CVE-2026-54515 / CVE-2023-35116 | No VS bean-binding InetSocketAddress field was found (the one address reference is an unrelated explicit network operation), no ACCEPT_CASE_INSENSITIVE_PROPERTIES setup was found, and constructing an in-memory cyclic object graph is not established as external input. No applicable path demonstrated in this review. |
| Log4j API 2.17.1 CVE-2026-34479 / CVE-2026-34477 | The first affects the Log4j 1 bridge XML layout, whose classes are absent from the inspected jar; the second affects Log4j Core TLS network appenders rather than API alone. Separate Minecraft/Core/configuration artifacts are outside this runtime-mod-only scan. |
| Log4j API CVE-2026-49844 | Real API-version match; requires non-finite attacker-controlled MapMessage data and a JSON-producing consumer. No VS MapMessage consumer was found. No applicable route demonstrated. |

Primary advisory prerequisites: [Jackson generic-container validator bypass](https://github.com/FasterXML/jackson-databind/security/advisories/GHSA-j3rv-43j4-c7qm),
[Jackson array allowlist bypass](https://github.com/FasterXML/jackson-databind/security/advisories/GHSA-rmj7-2vxq-3g9f),
[SnakeYAML researcher advisory](https://github.com/google/security-research/security/advisories/GHSA-mjmj-j48q-9wg2),
[Apache Log4j advisories](https://logging.apache.org/security.html), and
[JetBrains fixed security issues](https://www.jetbrains.com/privacy-security/issues-fixed/).

No exploitable high/critical advisory was confirmed in the examined paths.
That conclusion is based on missing exploit prerequisites, not on the fact that
the dependencies predate this change. Shaded Jackson/SnakeYAML remain affected
versions and merit an upstream dependency-update assessment through the approved
pin-update flow; this scoped review is not an exhaustive gadget or packet audit.
Untrusted downloaded worlds/configurations and additional mods can alter the
serialization trust boundary and are not qualified here.

## Change-specific checks and coverage limits

Issue #426 adds no player command or new packet channel. It versions the existing
server-to-client plume payload with a bounded quarter-grid anchor and capped
sample count. Unknown layouts and malformed anchors are refused; the anchor is
retained with held samples, and client effects decide no gameplay outcome.
Condition projection
reads server-owned state and writes the replicated presentation property on the
server thread. Existing dev command authorization remains permission level 4
plus the default-off dev-command flag. Authoring inputs and temporary capture
harnesses are developer-controlled. Earlier independent launcher review found
and execution-verified path/restoration defects, recorded in `review.md`.

The controller reran Semgrep auto after the final plume changes: 461 rules /
4,211 files, with the same deterministic PD RNG and Python compatibility findings
triaged as nonsecurity. The final Gitleaks current-tree text snapshot covered
47.57 MB / 5,116 authored files, with the same four test hex `SECRET_` sentinel matches
in `KnowledgeFixtures.java` at lines 36, 37, 38 and 40. These are synthetic hidden
game-state values used by disclosure tests, not credentials.
These scan outputs were reported by the controller, not rerun by this reviewer.
Full Git history was not scanned: promisor history retrieval failed and was
stopped. No history-clean claim is justified.

Dependency-Check scanned the existing remapped runtime-mod cache, including source
jars and shaded metadata. It does not establish full resolved-build coverage or
native/JNI binary safety. Maven Central network identification and OSS Index
lookups were disabled; the .NET analyzer was disabled for this Java/JNI project.
NVD/CPE associations are heuristic, as the incorrect Fabric matches demonstrate.
This repository has no existing security.yml; this record does not imply a green
security CI workflow or introduce unrelated CI work under Issue #426.

Controller scan invocations (tools installed only under ignored `build/`):

```text
build/security-tools/gitleaks/gitleaks.exe dir build/security-tools/source-snapshot-final --redact --report-format json --report-path build/security-tools/current-leaks-final.json
build/security-tools/python/Scripts/semgrep.exe scan --config build/security-tools/semgrep-auto.yaml --metrics off --disable-version-check --jobs 2 --timeout 10 . --json --output build/security-tools/semgrep-final.json
build/security-tools/dependency-check/bin/dependency-check.bat --project "Voidcraft Prime issue 426 unchanged runtime pins" --scan .gradle/loom-cache/remapped_mods --noupdate --disableCentral --disableOssIndex --disableAssembly --connectiontimeout 5000 --failOnCVSS 7 --format JSON --format HTML --out build/security-tools/dependency-check-report
```

The Gitleaks input is a contained snapshot of authored text selected by
`git ls-files --cached --others --exclude-standard`, excluding binary files and
symlinks. The Semgrep config is the official `https://semgrep.dev/c/auto` rules
downloaded for the scan; its 25 partial-parser errors and four files over 1 MB
remain disclosed coverage limits. The Dependency-Check command's advisory exit
is triaged above, rather than represented as a clean scanner exit.


## Sculpted current-tree scan triage — 2026-10-11

Separate GPT-6.1 Sol review inspected the actual JSON reports, logs and finding
source, and executed read-only Python checks. The snapshot manifest contains
5,709 UTF-8 files / 74,965,179 bytes; every listed snapshot file decoded as UTF-8
and matched its recorded byte count. Gitleaks itself reports approximately
73,349,359 scanned bytes, not the full snapshot byte total. Its four matches are
KnowledgeFixtures.java lines 36, 37, 38 and 40: synthetic hidden-state sentinels
used to detect disclosure in tests, not credentials. No full Git-history scan
was performed and no history-clean claim is made.

The fresh Semgrep report has the same two finding identities as semgrep-final.json:
PointDefenseEngagementMath.java:113 uses a fresh seeded Random for reproducible
server gameplay hit/miss results, not passwords or tokens; jfr-summary.py:53-54
flags errors= on Popen as requiring Python 3.6+, a compatibility rule rather than
command injection (argument vector, no shell). Neither establishes a security
vulnerability in the inspected use. No new security finding was reported by
these scans. This is not proof that no vulnerability exists.

Actual Semgrep coverage was 461 executed rules / 4,643 targets, despite the
initial configuration listing 1,074 rules. The JSON contains 28 errors (two
syntax errors, 26 partial-parsing errors); the log reports 26 files over 1 MB
skipped and 1,089 ignore-pattern matches. It was limited to tracked files. The
first Windows cp1252 startup attempt failed before scanning; the UTF-8 retry
below produced the actual report. These are disclosed coverage limitations.

Qualitative change-boundary inspection confirms that StaticMeshModels reads at
most 262,145 bytes per resource and rejects resources above 262,144 bytes, limits
the index to 4,096 entries, allows only fixed owned block/item model paths, closes
streams and publishes immutable prepared maps. StaticMeshData limits vertices
448, faces112, texture mappings64 and alias depth8; validates numeric bounds,
grid coordinates, indices, UVs and face geometry before baking. Resource packs
remain client presentation inputs, not gameplay authority. This is a bounded
parser audit, not exhaustive adversarial resource-pack or JVM-heap qualification.
The versioned existing plume channel remains server-to-client, bounded in count,
encoded size and finite quarter-grid origin; condition projection reads committed
server state and mutates only the replicated appearance through the suppressed
server mutation boundary with revision/backing checks and a 128-record budget.
No new player-authoritative gameplay entry point was identified in these paths.

Controller commands (this reviewer inspected outputs; did not rerun scanners):

```text
python build/sculpted_security_snapshot.py
build/security-tools/gitleaks/gitleaks.exe dir build/security-tools/sculpted-source-snapshot --redact --report-format json --report-path build/security-tools/sculpted-current-leaks.json
PYTHONUTF8=1 build/security-tools/python/Scripts/semgrep.exe scan --config build/security-tools/semgrep-auto.yaml --metrics off --disable-version-check --jobs 2 --timeout 10 . --json --output build/security-tools/sculpted-semgrep.json
```

The environment assignment above denotes PYTHONUTF8=1 for the Windows process.
Gitleaks exited1 with the four triaged fixtures; the actual Semgrep run exited0
with two findings. Python checks executed via `python -` independently checked
manifest counts/bytes/UTF-8 decoding, four finding locations, Semgrep result
identity against the earlier report, scanned target count and error categories.
No Gradle/client/heavy tests were launched. Dependency pins remain unchanged;
the dependency review above uses the October8 report and NVD timestamp, with no
fresh dependency scan or fresh-NVD claim. This scoped review does not satisfy an
absent security.yml workflow or replace remaining CI and owner approval gates.
