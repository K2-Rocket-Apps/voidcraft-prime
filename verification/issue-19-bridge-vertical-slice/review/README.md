# Issue #19 independent review

One reviewer context, no time limit, briefed on correctness bugs, server
authority, architecture-rule compliance, session/lease security, test
quality, and whether the ADR/verification README's disclosure claims are
actually enforced by the code. It read the full diff by directory rather
than as one pass and was told explicitly not to re-report anything already
named in the verification README's "Honest gaps" section.

Cross-model review did not happen. AGENTS.md records that cross-model review
is not required unless the repository owner asks for it.

## Findings and resolutions

| # | Severity | Finding | Resolution |
|---|---|---|---|
| 1 | BLOCKER | `BridgeRegistrations` registered **one** `BlockEntityType` for both the Helm and Engineering console blocks, and its single factory hardcoded `StationRoles.ENGINEERING`. `BridgeStationBlock.newBlockEntity` (which reads the placed block's own role) only runs at first placement; every block-entity reconstruction from saved NBT — i.e. every chunk load, every server restart — calls the shared factory instead, so a placed Helm console silently became an Engineering-role, SHARED station on the very next reload: wrong menu, wrong display name, and it re-bound the station itself as `ENGINEERING` at that cell | Helm and Engineering now register **separate** `BlockEntityType`s (`helmStationBlockEntityType`, `engineeringStationBlockEntityType`), each tied to exactly one block and each factory hardcoding that block's own role/sharing. `BridgeStationBlockEntity`'s constructor now takes its type as a parameter instead of reading a single shared static, and `BridgeStationBlock.newBlockEntity`/`getTicker` pass/accept the correct one |
| 2 | MAJOR | `HelmConsoleScreen.HELM_STATUSES` was a hand-typed 5-entry array (`IDLE, FLYING, ASSISTED, SATURATED, E-STOP`) read by `HELM_IDX_STATUS`'s raw ordinal, but `HelmStatus` has 10 values in a different order. Real `EMERGENCY_STOP` (ordinal 2) displayed as "ASSISTED"; real `ACHIEVED` (ordinal 3, i.e. flying normally) displayed as "SATURATED"; everything from `INFEASIBLE` (5) through `UNLOADED` (9) clamped to "E-STOP" | Replaced with all 10 `HelmStatus` values in enum order, with a comment tying the array to the enum it must track |
| 3 | MAJOR | `BridgeStationBlockEntity.onUse` discarded the result of `gateway.acquire(...)`. When acquisition failed (station already exclusively leased, proximity/context no longer valid), the player still got a fully interactive menu whose every button silently no-opped — the command bus correctly refuses the unleased submit, but nothing tells the player why nothing happened | `onUse` now checks `acquired.isAvailable()`; on refusal it closes the session it just opened and declines the interaction (`InteractionResult.FAIL`) instead of opening a non-functional menu |
| 4 | MINOR | Station sessions use one fixed incarnation per actor (ADR-0019 D9). Switching consoles calls `gateway.openSession` for the new console before the old console's menu-close (which runs `onMenuClosed` → `closeSession`) has fired, so `StationProtocol.openSession`'s `live.incarnation() >= key.incarnation()` check (always true at incarnation 1) refuses the new session with `REPLAY_OR_SEQUENCE`. Unreachable under strict single-client vanilla interaction ordering but reachable on a duplicated/lagged use packet | `onUse` now proactively calls `gateway.closeSession(session, tick)` — a safe no-op when no such session exists — before opening the new one |

Not flagged, and correctly not new findings: the disclosed discrete-Helm,
single-reactor-Engineering, unpersisted-binding, and fixed-incarnation
simplifications from the verification README's "Honest gaps"; the
`voidcraft-adapter-fabric-client → voidcraft-adapter-fabric` architecture
edge (scoped to `Block`/`BlockEntityType`/`MenuType`/menu classes only,
matching ADR-0019 D6); the role-gating in
`HelmStationProjector`/`EngineeringStationProjector`/`BridgeAlertProjector`,
which the README itself already states is exercised only by tests, not by
any physical-console path.

Every fix above was re-verified by execution: `./gradlew build checkFormat
checkArchitectureSources checkArchitectureBytecode verifyClientOnlyPackaging
verifySelectedPins` passes after the fixes, including a `compileJava
compileClientJava --rerun-tasks` pass to force a fresh compile of the
edited Fabric/Fabric-client source sets.
