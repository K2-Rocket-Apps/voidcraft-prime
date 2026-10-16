# Issue #491: Windows shield persistence verification

Date: 2026-10-14. Platform: Windows x86-64, Temurin OpenJDK 17.0.20.1,
Gradle 8.12, Fabric Loom 1.10.5, Minecraft 1.20.1. Base: `develop` at
`a218081b81d70aa2709ade06ecd77d0609911cfb`.

The [policy and root-cause report](../../docs/shield-persistence.md) distinguish
the evidenced unhandled-I/O crash path from the original external lock/permission
owner, which was not identified. The schema, ship physics and gameplay are unchanged.

## Executed regression checks

```powershell
.\gradlew.bat :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.ShieldSaveFailureTest --tests dev.voidcraft.persistence.shield.FileShieldStoreWindowsTest --console=plain
.\gradlew.bat :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.ShieldSaveFailureTest.globalDenialHasBoundedTickWorkAndDoesNotStarveTailShips --console=plain
.\gradlew.bat :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.shield.*' checkArchitectureSources --console=plain
.\gradlew.bat build --continue --console=plain
.\gradlew.bat build --console=plain
git diff --check
```

The first command was run **before** the fix and failed twice for the intended
reasons: a denied ship left another ship unsaved/dirty, and a locked legacy temp
prevented staging. The second was run before the review correction and failed
because one tick attempted all 130 denied banks. Both defects were fixed and
re-executed successfully; the final directory-denial test also verifies that all
130 banks eventually recover and are durable.

The full `build --continue` executed **8,367 JUnit tests with zero failures,
zero errors and zero skips**, including 26 shield persistence tests (15 new)
and the new two-Endeavour spawn/save/reload integration test. All four Windows
handle/permission tests executed; none were skipped. There are 16 new test
cases overall. The 40 asset-pipeline and 15 mesh-geometry Python tests also passed.
The continue run retained a formatting failure detected before a 121-column
test line was wrapped. The final ordinary `build --console=plain` succeeded:
83 tasks, 8 executed and 75 up-to-date, after rechecking that correction.

Architecture source and bytecode checks, all seven selected pins, committed
lifecycle/force/conformance/identity/weapon evidence, and client-only packaging
(1,238 entries kept off the server) were checked. Generated assets initially
failed because this Windows checkout converted unchanged text exports to CRLF;
restoring their exact indexed LF bytes fixed the gate and added no content
changes to the PR.

Independent review in a separate same-family agent context found the unbounded
tick retry burst. The fix adds the fair 64-entry budget; its regression was run
red and green by the implementer, and the reviewer inspected the correction and
found no further actionable defects. This was not cross-model review. The
reviewer did not run Gradle concurrently with the implementer's checks.

## Runtime verification blocker

A local Python console harness attempted two dedicated-server boots in an
isolated `build/shield-live-20261014-133841/` directory. Its first launch executed:

```powershell
.\gradlew.bat runServer --console=plain -Dvoidcraft.devCommands=true --init-script build/shield-live-20261014-133841/runtime.init.gradle
```

Gradle failed **before Minecraft started** resolving
`:minecraftClientRuntimeLibraries`: the existing strict lock state includes
`io.netty:netty-transport-native-epoll:4.1.82.Final`, which was not resolved on
Windows. No lock refresh/write or dependency change was used to bypass it.
The log is local at `build/shield-live-20261014-133841/boot-1.log`.

Consequently, real Minecraft ship spawning, dedicated-server restart and real
client verification remain unverified for this fix. The two-Endeavour test
exercises the production spawn service over the fake Ship API and reloads banks
into a fresh shield system with the existing component registry; it does not
claim a Minecraft/VS process restart. Windows runtime launch qualification is
a follow-up prerequisite for that live check. Keep Issue #491 open and the fix
PR in draft until the required live acceptance can be completed.
