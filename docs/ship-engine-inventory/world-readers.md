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

The ZIP describes the prototype scan but omits its original JSON. The reconstructed set uses the level
interfaces declaring methods plus Level, ServerLevel and ClientLevel. This gives 7,436 class entries and
337 signatures. The prototype also reported 6,410 call sites in 3,349 reader methods. Compare the generated
totals with those figures before interpreting any difference.

`build/reports/ship-engine/world-readers.tsv` lists each reader and the distinct queries it invokes.
`world-readers.txt` reports direct calls, reader count and missing or stale decisions. The report is
advisory in Phase 3. A decision describes routing intent. It does not demonstrate that the implementation
takes that path.

Direct calls through chunks, light sections or height maps can bypass the level methods. The runtime watcher,
separate checks of those entry points, Voidcraft callers, test links and the Phase 4 enforcement checks
remain necessary.
