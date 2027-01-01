# World readers

The [query table](world-questions.tsv) maps 337 public Minecraft 1.20.1 method signatures to proposed
handling rules. It records the decision for each overload separately. For example, asking a level for its
own height uses its bounds, while sampling the top of a column for weather has to account for a ship.

| Policy | Intended use |
|---|---|
| `ship-blocks` | Read or update the level that owns the addressed block. Two ships can share numeric block coordinates. |
| `ship-aware` | Account for hulls, room water, support or the transform between the deck and the world. |
| `raw` | Keep the operation on the host world for the reason given in the row. |
| `not-spatial` | The call itself selects no place. Check subsequent calls through returned services separately. |

## Reproducing the inventory

`./gradlew :test --tests '*WorldReaderInventoryTest'` opens the mapped common and client jars from the test
classpath without starting a game. It finds public methods on the world types, including static helpers.
The signature consists of the name and full JVM descriptor. Constructors and synthetic methods are excluded.
A call counts only when its receiver is a world type or inherits from one. Overriding a method on a subclass
does not make the subclass a separate question.

The scan covers the level interfaces declaring methods plus Level, ServerLevel and ClientLevel. On the
mapped jars for 1.20.1 that gives 7,436 classes and 337 signatures. The 6,410 sites in 3,349 reader methods
include 6,396 direct calls and 14 method references. Looking only for direct invocation instructions misses
ten readers. For example, BlockGetter.getBlockStates uses a method reference to read each position in a
stream. The compiler records the target of that reference in the bootstrap arguments of invokedynamic.

The [reader list](world-reader-calls.tsv) records 5,367 distinct combinations of reader and query. Each
row includes the planned policy. Look up the full query signature in the query table for the reason.

`build/reports/ship-engine/world-readers.tsv` lists each reader and the distinct queries it invokes.
`world-reader-changes.tsv` in the same directory reports additions as `unlisted` and removals as `stale`.
A change of policy appears as both. The comparison catches changes of caller even when the totals match.
`world-readers.txt` reports calls, references, reader count and missing or stale decisions. The report is
advisory in Phase 3. A decision describes routing intent. It does not demonstrate that the implementation
takes that path.

Direct calls through chunks, light sections or height maps can bypass the level methods. The runtime watcher,
separate checks of those entry points, Voidcraft callers, test links and the Phase 4 enforcement checks
remain necessary.
