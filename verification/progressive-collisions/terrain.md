# #667 · Ground excavation evidence

The [operator notes](../../docs/collisions.md#terrain-fracture-issue-667-b9-experimental) explain how to opt in.
This is a contact and persistence test, with no live client or server result.

## Red and green

| Case | Before implementation or correction | Passing assertion |
|---|---|---|
| Explicit operator opt-in | Parser refused B9 | Default and disabled dimensions stay off. Explicit overworld opt-in works. |
| Ground receipts | Schema 3 rejected by v2. Missing world side refused 0 J. | Old schema 2 still reads. 60 J spent out of 100 J refuses 40 J. An uncertain commit refuses all 100 J. A missing side refuses its 90 J. |
| Keel on stone at 120 m/s | World spent 0 J | 18 distinct stone cells in two 3 by 3 layers, 4,608,000 J. A and B sum to ledger consumption. Replaying P8 and reloading the episode cannot remove replacements. |
| One initial veto and one permission lost before commit | Zero removals | 14 cells removed, 512,000 J refused. Neither blocked ray reaches its second layer. |
| Unknown construction, replacement and bedrock | 16 removed instead of 12 | 12 removed, no edit through the three blocked columns. |
| Slide at ±120 m/s | 9 cells in one direction | Leading-edge order cuts a 5 by 3 track either way. 15 distinct stone cells cost 1,302,000 J. |

The fixture supplies a server material grid and permission callback. It runs the episode book, measured footprint,
crush planner, damage engine, slice coordinator and in-memory journal. The separate persistence test uses real files.
The two-metre sweep is the projection of one 60 Hz step. It does not prove VS physically moved that distance.

## Execution

The four suites passed together on JDK 17 using an isolated class directory and the repository's JUnit Platform
launcher. 54 started, 54 passed, none skipped. The Fabric adapter compiled separately against Loom's remapped
classes. The first Gradle build caught concurrent edits to structural support, and the retry overlapped another
Gradle compilation in the same output directory. Neither run establishes a clean whole-project build.

The Gradle invocation for the four suites and integration checks was

```sh
./gradlew --offline --no-daemon --max-workers=2 compileJava \
  :voidcraft-adapter-fake:test --tests '*GroundCrashDriverIntegrationTest' \
  :voidcraft-domain:test --tests '*ContactSliceCoordinatorTest' \
  :voidcraft-model:test --tests '*CollisionConfigTest' \
  :voidcraft-persistence:test --tests '*FileContactSliceJournalTest' checkFormat --continue
```

Open checks include live protection and replication, physical server restart at each fault point, world-save
ordering, terrain changes under the real hull, and performance during simultaneous impacts. The driver requires
a successful hull commit. It does not excavate when only the terrain yields. Large static collapse, backend
coupling and continuous terrain contact beyond the measured columns remain open.
