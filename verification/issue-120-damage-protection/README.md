# Issue #120 damage-protection verification

The production bootstrap now reads a world-local `voidcraft/damage-claims.txt` and composes the
reloadable claim policy, with missing configuration denied. The #31 torpedo cascade fixture uses
that same runtime and a real claim file. Its authorized path exercises launcher, projectile,
queue, shield, hull, causal, topology, and power consequences; its denied variant changes the
claim before launch and checks that the round leaves no committed shield or hull impact.

The focused model, domain, application, persistence, and fake-adapter tests cover principal
transport, exact-incarnation server automation actor lookup, raw automation nomination refusal,
policy decisions, queue save/reload, pre-v2 unknown-attacker migration, projectile
flight, revocation at commit, same-tick dependent-plan invalidation, rollback retry, and client
origin refusal. The independent review found that a refused first P8 plan could leave later plans
based on its P7 overlay; those plans now defer and resolve again, with reverse undo and lifecycle
regression tests. It also found a rolled-back first plan had the same dependency problem; the
failed plan remains retryable while its later dependents are deferred. A later authority review
found that P3 weapon and launcher queues were keyed only by ship key, allowing a successor epoch
to resolve its predecessor's attack. Pending attacks now retain the exact source handle and the
two red-before/green-after lifecycle regressions prove that stale shots and rounds are discarded.

On Windows 11 / Temurin 17.0.20.1, the 50-warmup / 500-measured fake-adapter benchmark reported:

| Checkout | P50 queue-to-commit | P95 queue-to-commit | P50 / P95 allocation | Maximum Ship API samples |
|---|---:|---:|---:|---:|
| `main` (`d1b4c80`, fixture `ALLOW_ALL`) | 1,249 µs | 2,932 µs | 24,224 / 24,224 B | 17 |
| Issue #120 branch (attributed actor predicate) | 429 µs | 1,247 µs | 24,128 / 24,512 B | 17 |

Both runs used the same host and task-local JDK. Timing is sensitive to JIT warmup and host load;
the measurements do not establish a speedup. The attributed branch run remains bounded to 17 Ship
API samples and allocates within 288 B of the historical main median. A separate order-balanced
1,000,000-evaluation benchmark measured the actual configured owner lookup at 12 ns and 0 B per
evaluation after JIT warmup, versus a sub-nanosecond rounded `ALLOW_ALL` result and 0 B. The policy
uses one immutable map snapshot lookup per evaluation and introduces no claim or block scan. A
reference Linux server run remains to be recorded.

The strict root `:test` gate on this Windows host refuses 21 Windows LWJGL natives absent from the
repository's Linux-pinned `gradle/verification-metadata.xml`; `checkFormat` reports 14 CRLF
findings in unchanged checkout files. The non-Minecraft module tests, root compilation, and
architecture-source gate pass. Root tests were run separately in Gradle's diagnostic lenient
verification mode; that result must not be treated as a strict build pass. The required live
dedicated-server attack, denial, and seeded-denial smoke run is still outstanding. Issue #107's
developer fire command and fixture rig are not implemented and are explicit non-goals of #120.
