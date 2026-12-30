# ADR-0112: The shared crew work framework — tasks, actions, roles, stations, priority and permission

- **Status:** **Accepted**
- **Decision date:** 2026-10-08
- **Owning issue:** #44 (Phase 15, NPC crew and solo automation). It is the foundation #45 (the Engineering and
  Damage Control NPC slice), #46 (enemy command) and #47 (combat decisions) post their work onto.
- **Number:** 0112. `main` ends at 0110; 0111 is reserved by the owner's pending visual-foundation record. Re-check
  at merge if another record lands first.
- **Verification:**
  - `./gradlew build`, which runs every test below and every gate.
  - Model: `CrewModelTest` (the state machine table, invariants, revisions, the knowledge shape).
  - Scheduler: `CrewSchedulerTest` (21 deterministic cases), `CrewLifecycleTest` (reassign, death, disconnect,
    dismissal, unload, retirement, restart, a snapshot that cannot all be restored), `CrewIsolationTest` (the direct-mutation negative test, over bytecode,
    with a seeded violator) and `CrewSchedulerBenchmarkTest` (the actor × task × station tiers).
  - Application: `StationCrewActionsTest` (a player seat and a crew seat issue the same valid and invalid commands
    and get the same answers; humans first at every console of a role, exclusive or shared),
    `CrewApplicationIsolationTest` (the application-side direct-mutation negative test), `CrewViewsTest` (knowledge and permission leakage), `DamageControlCrewFeedTest`
    (create, update, resolve, stale prerequisite) and `CrewTickDriverTest` (the real pipeline end to end).
  - Persistence: `CrewCodecTest` (round trip, closure, pinned format, unknown version, corruption, a byte-flip fuzz)
    and `CrewPersistenceTest` (file store, an unreadable file set aside, restart, identities that outlive their
    owners, shutdown, a ship not yet installed).
  - Diagnostics: `CrewInspectorTest`.
  - Composition: `CrewFrameworkIntegrationTest` (the sandbox *Endeavour*, composed as `VoidcraftBootstrap` composes
    it: a crew Helm order, a player holding the Helm, a crew repair of a real hit), `DevCrewTest`, and
    `EngageAllIntegrationTest.aCrewSeatAtTacticalDoesNotKeepReturnFireFromAnswering`.
  - Live: `scripts/crew-work-smoke.sh` (two dedicated-server boots, below).

## Context

Issue #44 asks for one framework that human crew, automation, NPC crew and enemy ships share: work is posted as
tasks, an actor of the right role takes one, and the action it takes goes through the same capabilities and
commands a player's console or tool uses. The working agreement forbids a parallel simulation for AI convenience,
client-trusted state, and per-tick whole-ship work; ADR-0002 forbids crew code from reaching around the station
pipeline into the systems it would change.

Three server-seat automations already exist — ENGAGE ALL ([ADR-0087](0087-engage-all-ship-automation.md)), the
course keeper ([ADR-0091](0091-helm-courses-that-outlive-their-pilot.md)) and return fire (ADR-0106) — and each is a
bespoke loop. Damage Control has a merged task list ([ADR-0068](0068-one-ship-condition-and-honest-damage-control.md))
that only a player acts on. Nothing let an actor without a body be given work, nor explained why it was or was not
doing any.

Non-goals, from the issue: NPC entities, pathfinding, animation, enemy strategy, dialogue, GOAP or LLM planning, and
any direct AI access to mutable state.

## Decision

### D1. Where it lives

| Module | Package | What |
|---|---|---|
| `voidcraft-model` | `model.crew` | The versioned records: `CrewTask`, `CrewActor`, `CrewWork`, `CrewAction`, `CrewAttempt`, `CrewOutcome`, `CrewReservation`, `CrewDecision`, `CrewView`, `CrewContact`, `CrewPolicy`, `CrewShipSnapshot`, `CrewMetrics` and their enums. |
| `voidcraft-domain` | `domain.crew` | `CrewSystem` (actors, boards, scheduling, journal), `CrewTaskBoard`, the role policies, and the two ports `CrewActionPort` and `CrewViewPort`. |
| `voidcraft-application` | `application.crew` | `StationCrewActions` (the action port), `CrewViews` (the view port), `DamageControlCrewFeed`, `CrewTickDriver`. |
| `voidcraft-persistence` | `persistence.crew` | `CrewCodec`, `RecordCodec`, `CrewPersister`, `FileCrewStore`. |
| `voidcraft-diagnostics` | `diagnostics.crew` | `CrewInspector`, behind `inspect crew`. |

`CrewSystem` names no power, damage, atmosphere, shield or sensor type. ADR-0002 lets anything in `voidcraft-domain`
name anything else there, so that rule cannot say it; `CrewIsolationTest` reads every compiled class under
`dev/voidcraft/domain/crew/` and fails on any constant-pool reference to another `dev/voidcraft/domain/` package, and
a seeded violator proves the scan bites.

### D2. Tasks are posted by the system that owns the work

A producer posts a `CrewTaskReport`: a source key unique on the ship, a role, the work (`CrewWork.StationOrder` —
a station command kind, target and payload — or `CrewWork.DamageControl` — a Damage Control task with its tool),
a `CrewPriority` (urgency and consequence, 0 to 1000 each), an optional deadline, a `CrewReachability`, and the
source's own version. Re-posting the same key updates that task: the same content is `UNCHANGED`; different
content keeps the task id. Only a change to the **work** or its **location** bumps the task's **revision** (what an
actor would do, or where); a new priority, deadline, reachability or source version re-scores and re-indexes the task
in place, so an answer already in flight still completes it. Re-posting a key for a different role is a producer
bug and throws. Withdrawing the key cancels it with `SOURCE_WITHDRAWN`.
`sync(ship, prefix, reports)` posts a whole producer's list and withdraws what it no longer lists, so a producer
never has to remember what it posted. A full board (`maxTasksPerShip`, 256) refuses the post by name and evicts
nothing.

Producers own completion. A crew task's `COMPLETED` means only that the action was applied by the system that
decides the outcome; a Damage Control task leaves the board when its owning system stops listing it.

### D3. The task state machine

`OPEN → RESERVED → EXECUTING → COMPLETED`, with `WAITING_RETRY` for a refusal that may pass, `FAILED` for a final
refusal or spent retries, and `CANCELLED` for a withdrawal, a passed deadline or a cancel. The table is
`CrewTaskState.NEXT`; `CrewModelTest` asserts it is exactly this:

| From | To |
|---|---|
| OPEN | RESERVED, CANCELLED |
| RESERVED | EXECUTING, OPEN, WAITING_RETRY, CANCELLED |
| EXECUTING | COMPLETED, WAITING_RETRY, FAILED, RESERVED, OPEN, CANCELLED |
| WAITING_RETRY | OPEN, FAILED, CANCELLED |
| COMPLETED, FAILED, CANCELLED | — |

A task names an assignee exactly while it is held and an end reason exactly once it has ended; the records refuse
anything else. Actors move `ACTIVE ↔ SUSPENDED | DISCONNECTED | DEAD`, and losing `ACTIVE` releases what they held.

### D4. Scheduling

Event-driven and bounded. An actor is planned only when something it could act on changed: it was enlisted,
resumed or reassigned; its task ended; a task of one of its roles opened; a retry came due; a console was bound or
unbound. At most `actorsPlannedPerTick` (16) actors are planned a tick server-wide, first come first served; the
rest keep their place and are counted as deferred. One actor's plan scores at most `candidatesPerActor` takeable
heads of each role index it holds, walking at most four times that many entries of each index to find them, so a run
of work this actor cannot take (the wrong tool, someone else's reservation) does not hide work it can. Nothing
iterates every task, every actor or anything of the ship's.

**Parked work.** An open task that is `UNREACHABLE`, or that no role policy acts on (a decompression or hazard
task, D6), is kept out of the open indexes entirely and wakes nobody when it is posted; it re-enters them, and wakes
the role's actors, the moment a re-post makes it actionable. An idle actor journals why it is idle, naming parked
work by its reason (`UNREACHABLE`, `NO_ACTION_AVAILABLE`), so a crew standing still beside a blocked breach says so.

The score is `urgencyWeight·urgency + consequenceWeight·consequence + deadline pressure + aging − unknown-route
penalty`. Deadline pressure rises to `deadlineWeight` inside `deadlineWindowTicks`; aging earns a point per
`agingTicks` up to `maxAging`, which is what stops low-priority work starving behind a steady stream of higher work
(asserted with and without aging). Between tasks, ties break on task id. Between actors, the one woken first is
planned first and takes the task, so the order actors are woken in is part of the outcome; every collection is
insertion- or comparator-ordered, and the same posts, answers and ticks always give the same decisions, dispatches
and board (asserted by replaying a whole run and comparing all three).

Eligibility is the role the task names, the equipment its work needs, and reachability (`UNREACHABLE` is never
taken; `UNKNOWN` costs a penalty). Every rejection is named. A task is reserved by one actor; a reservation lapses
after `reservationTicks` without an answer. A held task may be preempted by a candidate at least
`preemptionMargin` better; the action in flight is then stood down and its late answer is stale. A retryable
refusal waits a doubling backoff from `retryBaseTicks` to `retryMaxTicks`; `maxAttempts` refusals fail the task.
Every number is in `CrewPolicy`, which validates itself; `CrewPolicy.standard()` is the shipped configuration.

### D5. Actions go through the station pipeline or the repair gate, and nowhere else

`CrewActionPort` is the only way an actor acts. Its production binding, `StationCrewActions`, does one of two
things:

- **A station order** opens a server seat (`StationAccessMode.SERVER`, which waives only stage 7's proximity,
  because until #45 there is no crew body) at the ship's lowest-numbered console of the task's role, and submits a
  `CommandEnvelope` through `StationGateway.submit` — the same eleven stages, in the same order, deciding the same
  answer as a player's console key. The answer is read from the next drain's acknowledgement: `APPLIED` completes
  the task; a refusal is reported with its own fault code.
- **A repair** starts a `RepairRequest` through `RepairActionGateway.start`, the gate a player's tool reaches, with
  its own access, tool, material and hazard checks; its result is read back each tick.

`StationCrewActionsTest` drives a player's `PHYSICAL` seat and a crew seat through identical valid and invalid
commands — a throttle, a handler refusal, a reactor scram from the wrong console, a throttle from Tactical — and
asserts identical answers.

**Humans first, by role, and crew outrank no automation.** A crew seat takes no console while anybody but the crew
— a player, ENGAGE ALL, return fire, a kept course — holds a live lease at any console of the same role on the same
ship, exclusive or shared: it submits without the lease and is told `NO_CONTROL_LEASE`, which is retryable. When
anybody but the crew claims any console of a role, every crew seat at a console of that role on that ship yields
(`LeaseYield`), because a ship's Helm flight control and her engagement are one per ship, not one per console
([ADR-0100](0100-engage-all-and-kept-courses-hold-the-ships-role.md)). Its action in flight is answered as
`INTERRUPTED` with the fault `STATION_YIELDED`, and the queued order never applies. Return fire counts a seat that
yields to it as no crew at all (`StationGateway.yieldingSeat`), so a crew seat at Tactical does not keep it from
answering. The lease-yield chain is
`crewActions.over(LeaseYield.first(engageAll, courseKeeper, returnFire))`: `over` refuses to stand any automation
down for a crew seat's own claim, so a crew actor cannot evict ENGAGE ALL or a kept course from a console, while a
player's claim still stands both down.

### D6. Role policies, and Damage Control

`CrewRolePolicies.standard()` gives every console role `StationOrderPolicy` — sit at the lowest-numbered console of
the role and submit the order exactly as posted — and Damage Control `DamageControlPolicy`. Deciding which orders
to post (flying a course, picking a target, rerouting power) is #45's, #46's and #47's, posted onto the same board.

`DamageControlCrewFeed` posts what the ship's Damage Control console lists — `DamageControlWork.merge` of the
decompression, hazard and repair systems' own tasks — under `dc:<kind>:<x>,<y>,<z>[:p<path>][:c<component>]`, and
withdraws what they stop listing. It re-reads a ship only when one of the three systems' versions moved, and only for
a ship with a Damage Control actor aboard. Repair work orders carry the recipe's tool and become a repair started
with that tool. Decompression and hazard tasks have no crew action a bodyless actor can apply yet; the policy says so
(`CrewRolePolicy.acts`), so they are parked (D4) and journalled by name (`NO_ACTION_AVAILABLE`) rather than given an
invented action. A task's urgency is its severity banded to steps of 100 permille, so a hit that moves a severity by
a few hundredths re-scores nothing and wakes nobody.

### D7. Knowledge: what an actor's seat was told, and no more

`CrewViews` offers an actor two reads, both ones a player at the same seat already has: the ship's consoles of the
roles it holds, and the contacts its **own open seats** were told, each passed through `ContactDisclosure` — the
projector that decides what reaches a player's screen — and narrowed to `CrewContact`, whose only components are a
token, tier, state, confidence, age and the disclosed fields. It names no ship and carries no spoof flag;
`ContactRecord` never leaves `CrewViews`. An actor with no seat knows of no contacts; another actor's seat's contacts
stay hidden; a disclosure refusal gives nothing; a ship that is not active is an empty, unloaded view.
`CrewViewsTest` asserts each, including that a spoofed contact reaches the crew exactly as it would reach a player.

### D8. The tick

`CrewTickDriver.tick(drained, tick)` runs in P3, after ENGAGE ALL, the course keeper and return fire — so a crew seat
never races an automation seat for a console in the same tick — and before the repair gate advances, so a repair a
crew actor starts advances that tick. In order: collect the drained answers and report them; retire ships the
lifecycle retired; mark each crewed ship active or inactive from the directory; sync Damage Control work for active
ships with a Damage Control actor; nudge ships whose consoles changed; plan. A ship that is not loaded keeps its crew
and board, holds nothing, and plans nothing. Its own cost a tick is one directory read per crewed ship and one
version check per ship with a Damage Control actor (at most 32 actors a ship), plus the planning budget; the Damage
Control lists are re-read only when one of their systems' versions moved.

### D9. Diagnostics

Every scheduling decision is journalled per ship (bounded at `journalPerShip`, 64), each with a `CrewReason`:
`POSTED`, `SELECTED`, `REJECTED` with the rejection, `PREEMPTED`, `DISPATCHED`, `RESULT` with the outcome and fault,
`RETRY`, `COMPLETED`, `FAILED`, `CANCELLED`, `RELEASED`, `IDLE` with the reason (journalled when it changes, not
every look), `ACTOR` for an enlistment, reassignment or lifecycle change, `RECOVERED`, and `NOT_RESTORED` for
anything a stored file held that could not be installed, with why. `/voidcraftdev inspect crew <ship>` prints the header
counts, every actor's hold, pending answer or idle reason, every task with its state, score, due tick, holder and last
outcome, the ended tasks and the journal, each list capped and the cap reported. It reads; it changes nothing.
`/voidcraftdev crew <ship> ...` enlists, dismisses, suspends, disconnects or resumes an actor, posts a Helm throttle
order, or cancels a task — each one of the framework's own public operations, and each scoped to the ship it names:
an actor or task of another ship is not reached. See
[`docs/dev-commands.md`](../dev-commands.md) ("Crew work").

### D10. Persistence and staleness

Each ship's roster and board are saved to `<world>/voidcraft/crew/ship-<key>.dat` by `CrewPersister` from P10 when they
changed and on shutdown, atomically (write, then move); an empty ship deletes its file, and a retired ship's file is
deleted. On shutdown every ship is written, not only the changed ones, so each file's `savedTick` is the server's last
tick and a restart rebases by exactly the time it was down. Everything is loaded once at start, before any ship is
active, and every stored actor and task identity is reserved before a new one can be minted; each ship's state is
installed only when the ship is active again, and until then the ship is never saved over, so a ship that stays
unloaded keeps her file. A file that cannot be read is reported and moved aside (`ship-<key>.dat.unreadable` or
`identities.dat.unreadable`, then `.unreadable-2` and so on), where nothing the server writes later can overwrite it.

The identity high-water marks — the next actor serial and the next task id — are saved in
`<world>/voidcraft/crew/identities.dat` whenever they move, and reserved at load beside every stored identity, so a
dismissed actor's key and an ended task's id are not minted again after a restart even when no ship's file still
names them. That file has its own schema version (`CrewCodec.IDENTITIES_VERSION`), so a snapshot bump cannot refuse
it and then write a fresh low-water file over the bytes a compatible build might still recover.

Held work is saved as `OPEN` with its original `openSince`, because the seat or repair it was held through does not
survive a restart. Install rebases every stored tick by `now − savedTick`, clamped at zero, journals `RECOVERED`, and
wakes the role's actors.

`CrewCodec` is `RecordCodec` over a closed set of shapes, with a CRC32 and version frame. `CrewCodecTest` pins a
SHA-256 of the shape string of every reachable record, enum and sealed family from `CrewShipSnapshot`, and a
separate pin of `CrewIdentities`. Any change at all to either fails its pin. Adding an enum constant at the end is
additive: old files still read, so it re-pins the hash and keeps `CrewCodec.VERSION` (as `NOT_RESTORED` did). Adding,
renaming, reordering or removing a record component, or renaming, reordering or removing a constant, changes what
old files mean and must bump `CrewCodec.VERSION` or `IDENTITIES_VERSION` for that file. An unknown version or a
corrupt frame is refused with its own exception, and a byte-flip fuzz over a sample file yields only a success or
`CorruptCrewDataException`.

ADR-0140 writes ship snapshots as schema 3: schema 2 added three `AssistFlags` components; schema 3 adds
explicit `HelmIntent.Handling`. Both older versions default handling to LEGACY. The schema 1
reader consumes exactly the original four flags and preserves them, defaulting independent angular damping,
linear damping and weight support to false; every other field keeps its original shape. A frozen schema 1 frame
covers all sixteen legacy flag combinations, targets, emergency stop, following task fields, actor identities and
non-Helm orders. A frozen schema 2 frame covers all 128 seven-flag combinations, actor identities and
following task fields. Schema 3 round trips all 256 assist/profile combinations. `identities.dat` remains schema 1,
and unsupported snapshot or identity versions still fail closed before any state is installed.

Schema 4 stores a full `AimSpec` in each target selection. The reader consumes the optional subsystem
index in schemas 1 through 3. An absent index means hull centre and a present index retains the specified
subsystem. A frozen schema 3 frame from develop `b675377b6` covers both forms followed by a tractor order.
The identity file remains at schema 1.

A contact token belongs to one observer's plot. A new plot can reuse the same number for another ship.
After decoding a snapshot, install reserves every task ID and journals `NOT_RESTORED` for each selection,
mark, track list or navigation order naming a previous contact. Token-free clears and unrelated orders
still return to the board. The next save omits refused tasks.

**Revisions, not source versions, decide staleness.** Source versions reset when a ship reloads, so they are kept
for diagnostics only. A change to the work or its location bumps the task's revision (D2), and an answer for an older
revision than the task now carries is `STALE_RESULT`: the actor is released with `SOURCE_CHANGED` and the new
revision is offered again. No separate stale state was added; a stale prerequisite is handled the same way:
`DamageControlCrewFeedTest` changes the tool a repair needs while one is in flight, and the actor is stood down; a
blocked task is parked with the reason journalled, and clearing it re-dispatches the work.

### D11. Identities

Crew actors are `ActorKey(4_700_000_000_000_000_000 + serial)`, strictly below `5_000_000_000_000_000_000`; a
stored actor outside that range is not restored. A player's key is the low 63 bits of a version 3 or 4 UUID, whose
bit 62 is always clear, so every player key is below 2⁶² (about `4_611_…`); return fire, the course keeper and the
scripted scenario crews start at 5, 6 and 7 × 10¹⁸. The crew range lies between the two. Crew seat sessions are `Long.MAX_VALUE − 2²³ + slot`, where a slot is a free one of 2²² that no
open crew seat holds, so a slot is reused only once its seat is closed. Actor serials are never reused across
dismissal or restart (D10).

*Added by [ADR-0147](0147-ship-automation-console.md):* the ship automation rules' seats are
`Long.MAX_VALUE − 2²⁴ + slot` (slots below 2²³, between the computer's band at `MAX − 2²⁵` and the crew's), and their
actors `9 × 10¹⁸ + floorMod(ship, 2 × 10¹⁷)`.

## Measurements

`CrewSchedulerBenchmarkTest`, in the build. It runs a steady state: an answer comes three ticks after each dispatch,
and each completion is replaced by a new task. AMD Ryzen 7 8845HS, 16 threads, Temurin 17.0.18, in-process with the
fake action port, 2026-10-08:

| Tier | Ships × actors × tasks × stations | Tick p50 / p95 / p99 / max | Per planning turn | Plans a tick (max) | Wait for an actor, mean / max |
|---|---|---|---|---|---|
| small | 1 × 4 × 32 × 4 | 0.0 / 36 / 43 / 86 µs | 6.9 µs | 4 | 47 / 741 ticks |
| corvette | 1 × 16 × 128 × 8 | 0.1 / 169 / 203 / 292 µs | 9.4 µs | 16 | 14 / 369 ticks |
| capital | 1 × 32 × 256 × 16 | 175 / 276 / 334 / 2,698 µs | 11.9 µs | 16 | 47 / 1,629 ticks |
| fleet | 16 × 256 × 2,048 × 128 | 177 / 255 / 313 / 2,338 µs | 11.6 µs | 16 | 177 / 1,798 ticks |

These were measured after the review fixes (the parked set and the bounded takeable scan). A board sixteen times
larger (16 → 256 tasks) costs a planning turn 10.9 → 14.3 µs. The isolated maxima are single samples that do not
recur between runs (a run before the fixes saw 3,401 µs on the corvette tier and 354 µs on the capital); no profiler
was attached, so they are not attributed. The test asserts the planning
budget is never exceeded, work completes, p99 stays under 20 ms, and the 256-task turn costs under eight times the
16-task one. Small tiers' p50 is near zero because most ticks plan nobody. The fleet tier's wait is the planning
budget, not the cost: 256 actors share 16 plans a tick. Raising `actorsPlannedPerTick` trades tick time for latency,
and #47's multi-ship validation should set it against a measured server.

## Consequences

- #45, #46 and #47 post orders to this board and get scheduling, retries, preemption, persistence, diagnostics and
  the human-first rule without writing their own loops. ENGAGE ALL, the course keeper and return fire stay as they
  are. Moving them onto the board is a possible later refactor, not part of this issue.
- A crew actor changes nothing a player at the same console could not change, and is told nothing that player would
  not be told.
- The format pin makes any change to a saved shape a visible, reviewed decision.

## What is not done, by name

- **Live repair by a crew actor is refused.** On a live server `FabricRepairAccess` asks for a player holding the
  tool within reach, and a crew actor has no body, so the repair gate refuses it. That is the truthful answer until
  #45 gives crew a body and a path. The in-process test enlists the actor in `ScenarioCrewRoster`, the scripted
  crew's access stand-in, as the developer scenarios already do. The production roster stays empty unless a scenario
  enlists someone.
- **Decompression and hazard tasks** are on the board and refused with `NO_ACTION_AVAILABLE`; there is no crew remedy for
  them until #45.
- **Standing down a crew Helm seat can end a course it was flying.** A crew seat that set the autopilot holds the
  Helm's flight token like any other seat, so when it yields or stands down the course keeper's rules (ADR-0091)
  apply to it as to a player who leaves. #45, which gives crew a reason to fly a course, has to decide whether a
  crew course should be kept.
- **Live run.** `scripts/crew-work-smoke.sh` drives the dev verbs on a real dedicated server over two boots: a crew
  Helm actor carries out a throttle order on the fixture cascade hull through the station pipeline, a suspended actor
  takes nothing, the roster, board and identity marks survive a restart, and a new actor after the restart gets a
  key that was never minted before. It does not exercise a crew repair, for the body reason above.
- **Review.** Two separate same-family agent contexts reviewed the branch with different briefs: one on authority,
  permission and the direct-mutation boundary, one on lifecycle, persistence, determinism and scale. Between them
  they found a role-wide humans-first gap (the blocker), crew seats holding a shared console beside a player, crew
  seats keeping return fire off Tactical, an isolation test scoped to too few packages, the actor key range sitting
  inside the automation range, session slots that could collide on wrap, dev verbs reaching other ships' crews,
  revisions that a re-scoring bumped, work hidden behind work an actor could not take, Damage Control urgency
  churn, identities re-minted after a restart, a shutdown that did not refresh `savedTick`, an unreadable file
  that the next save overwrote, and a not-yet-installed ship saved over. Each was fixed and re-verified by running
  the tests named above and both smokes; the Helm-course item above is recorded rather than fixed. A later
  same-family pass on lifecycle and persistence found unreadable `identities.dat` left in place and then overwritten,
  and the identity shape missing from the format pin; both are fixed (`unreadableIdentitiesAreSetAside`,
  `identitiesFormatIsPinned`). This is not a cross-model review. The issue's `review:cross-model` label is not
  required unless the owner asks for one, per `AGENTS.md`.
