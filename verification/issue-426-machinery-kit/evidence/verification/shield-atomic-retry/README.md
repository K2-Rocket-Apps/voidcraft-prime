# Native Windows shield-save qualification

Two native client attempts on 2026-10-11 stopped before their first photograph
when Java 17's atomic replacement of an existing shield snapshot raised
`AccessDeniedException`. Controlled probes reproduced the intermittent denial;
the installed JDK uses Windows `MoveFileEx` with replacement. A deliberately
held read handle without delete sharing produced the same error, and releasing
it allowed the exact atomic move. No specific background process was identified.

`probe.log` records the failing existing-target atomic probes, plus successful
new-target and non-atomic comparison probes. The latter are diagnostic only:
non-atomic replacement is not an acceptable persistence fallback.
`retry.log` completed 1,000 replacements; five initial denials all recovered on
one additional immediate atomic attempt. `lock.log` records the controlled lock.

The production change is confined to `FileShieldStore`: write the temporary
snapshot once and retry the same atomic rename once, only on access denial.
There is no sleep, target deletion, non-atomic fallback, or generic exception
suppression. Persistent denial still surfaces and leaves the previous valid
snapshot and unacknowledged dirty bank intact.

`shield-atomic-retry-behavior-red.log` records four tests with two failures before
the retry implementation. `shield-atomic-retry-green.log` records 278 passing
persistence tests and format/source/bytecode architecture gates. The independent
Sol rerun is `shield-atomic-independent-review.log`; its four-test XML includes
`SHIELD_ATOMIC_REPLACE_PASS completed=1000 java=17.0.20.1`, printed only after all
1,000 native snapshots were saved and decoded successfully.

The earlier exploratory JShell probe under ignored `build/` printed a later
PASS snippet after an exception. That marker is invalid and is not used here.
The compiled JUnit loop above is the completed native replacement evidence.

Executed commands:

```text
.\gradlew.bat :voidcraft-persistence:test checkFormat checkArchitectureSources checkArchitectureBytecode --console=plain
.\gradlew.bat :voidcraft-persistence:test --tests dev.voidcraft.persistence.shield.FileShieldStoreAtomicRetryTest --console=plain
```

These results qualify the bounded retry; they do not guarantee that persistent
external file locks can never interrupt a Minecraft save.
