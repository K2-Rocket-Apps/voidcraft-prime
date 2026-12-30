# ADR-0187: The slipstream chase

- Status: Proposed (the owner's 2026-12-28 warp request, PR C of the chase logic plan).
- Date: 2026-12-29.
- Amends [ADR-0171](0171-warp-drive-state-machine-transit-and-hazards.md). Builds on
  [ADR-0185](0185-warp-drives-factors-and-cores.md)'s drives and factors and
  [ADR-0186](0186-warp-scanners-wakes-and-intercept.md)'s scanners, handles and wakes, and on the ships-that-warp-together
  groups (`WarpGroups`). Keeps the Ship API boundary (ADR-0002 D1): nothing here names a Valkyrien Skies type outside
  the adapter. Plan: `snapshots/chase/chase-plan-2.md` (C1 to C11).

## Context

A ship that went to warp could be met at the end of her lane (INTERCEPT, ADR-0186) but not caught on the way. The
owner asked for a chase: a faster ship follows another into warp, catches her in the corridor, breaks through the wall
of her bubble with a film and a shake, and rides on inside it with her. Several chasers may break in together, and the
crew of the ship broken into must see and feel it too.

## Decisions

### D1. A chaser joins the host's group: one mechanism

The group that ships which go to warp together already form has everything a shared bubble needs: one corridor slot,
places about the leader, `WarpMachine.retime` onto the leader's end, landing together, leaving alone, one factor, one
tunnel on the client, and recovery by observation. A guest is a group member that came in through a second door
(`Group.boarded`), after the leader has gone, at a fixed place off the bubble that never moves anyone already in it.
Her host is the leader of the group of the ship she chased. Formation behaviour is not changed.

A formation leader may order SLIPSTREAM (the owner's decision, 2026-12-29). Boarding another's bubble takes her out
of her formation by `WarpGroups.left`, the way any leader who drops out leaves it, and the rest are treated exactly as
then: each keeps her place, her own warp and her own end tick, and the first of them in formation order leads the rest
(`Group.leader`), so a chaser of one of them breaks into that ship's bubble. Two things were added so that this holds
afterwards, both in `WarpChaseRules`:

- A guest boarding a group whose host leads it from place 0, or a group nobody times yet, sets its end and turbulence
  timing to his (`timeByHost`). A host who leads only because the first ship broke away does not: before, every guest
  who boarded him moved the end of every ship behind him by his drop beat and re-timed their turbulence by his request.
  This held for a leader who dropped out any other way too.
- A guest of hers rides with the new leader from then, at her place unchanged, in her saved record (`rehosted`,
  `SlipstreamJoin.adopted`); a guest who is the new leader herself is no guest (`SlipstreamJoin.unboarded`). Without
  it she rode in a slot her host had left, and after a restart was taken into the bubble he had broken into.

A chaser never goes to warp in the same group as the ship she chases, nor the chased in hers (`WarpChaseRules.apart`,
asked by `WarpGroups.engaged` at ENGAGE and by the foresight at ARM). The first live run (2026-12-29) found it: the
scenario's chaser, armed beside the Kestrel on her lane and engaged a tick after her, went as her follower in her slot,
and was never behind her to catch her. SLIPSTREAM arms her as the chaser she is about to be, so she is not foreseen in
her quarry's group either. Two chasers of one ship may still go as one group.

Several of one formation breaking into one bubble on the same tick, as the scenario's chasers do, come in one after
another in the order they ordered it, each at a place of her own.

### D2. The order: SLIPSTREAM

`voidcraft:nav.slipstream` (NAVIGATION, the Helm's lease, as INTERCEPT is) carries `SlipstreamPayload(handle, side)`
or `SlipstreamCancelPayload`. The handle is one the crew's own scanner shows: a forming field's (its lane must be read,
so a capital scanner or better, else `LANE_NOT_READ`) or a departed wake's (a supercapital scanner or better). A drive
at rest is armed for her lane first, by INTERCEPT's route for a field and by a route to the wake's lane end for a wake;
a busy drive is pursuing as she is. The side is behind, above or below. Cancel is refused `TOO_LATE` once the
break-in is in hand; inside, a ship leaves by aborting her warp. Given from the console's keys, `/warp slipstream
<handle> [behind|above|below]` and `/warp slipstream cancel`, Lumen's `warp_order` (`slipstream`, `slipstream_cancel`,
with a `side` choice) and `/voidcraftdev warp <ship> slipstream ...`. `-Dvoidcraft.warp.chase=off` or `chase=false` in
`config/voidcraft-warp.properties` refuses it `DISABLED`. A Fleet Battle's policy hold refuses it as it refuses warp.

### D3. The catch is solved from both ships' true runs

`SlipstreamSolve` (pure) takes each ship as "at permille p0 at tick t0, moving v a tick" on the lane, so a fresh, a
resumed and a re-based leg are all solved alike, every 20 ticks once both are in her lane. Whether she can be caught is
the chase factor: a Warp drive chases one factor above the one it flies (never past 9), Transwarp and Riptide at their
own (`NOT_FASTER`). When and where come from the real speeds, which include each drive's transit multiplier, so a
Transwarp ship on a long lane is never caught by a Warp ship of the same class (`SHE_IS_FASTER`). A chaser ahead of
her is `AHEAD_OF_HER`, unless she was not ahead once both were moving: then she came up on her since, between two
solves or before the first, and has caught her (the first live run's top-factor chaser, 25 ticks behind a factor 1
Kestrel, was past her before her first solve and was refused, unsaid). Each change of a pursuit's answer is logged
`WARP-CHASE ship=... on=... solved: ...`, a refusal in her crew's words. A catch later than 200 ticks (10 s) before
she arrives is `CATCH_TOO_LATE`. A chaser on another lane, or out of warp, fails the chase, said to her crew.

### D4. A break-in is told ahead and made on its tick

Pursuers of one host whose catches fall within 10 s of the earliest go together, on the latest of those ticks. A
pursuer of the same host whose drive is already under way but who is not solved yet is waited for, no later than a
tear 10 s after the earliest catch (`WarpChases.plan`): the first live run (2026-12-29) caught the Kestrel at once,
and the second chaser, 8 ticks behind the first on her formation beat, broke in by a tear of her own 101 ticks later.
A pursuit belongs to the warp SLIPSTREAM armed her for and ends when her drive is at rest again, however it ended
(`WarpChaseRules.warpOver`); before, one who rode the bubble to its end still held hers, `IN_BUBBLE`, there. Each
join is journalled (`JOIN_INTENT`) and its chunks built when the tear is locked, 100 ticks (5 s) ahead, and the fenced
move is held for the tear's own tick. A host who has left that warp by then calls it off (`SlipstreamJoin.stayed`).
Her chunk wait counts from the notice, so chunks that are slow hold the move past the tear, to the 200 ticks from her
tickets every move is given (`WarpRuntime.moveGate`); TEAR is told when the move is made, and the client waits up to
30 s past the announced tick for it (`WarpBreachCues.LATE_TEAR_TICKS`) rather than dropping the break-in and starting
its film again. A ship whose join is journalled or under way is refused another SLIPSTREAM `TOO_LATE`, as cancel is.
The guest is placed 400 m plus her radius off the bubble's occupied box (`BubbleSlots`), side by side with any guest
already on that side, and journalled `IN_CORRIDOR` in the host's slot with `record.bubble` set in the same save (save
schema 5). One bubble holds `chase_max_ships` ships (default 6, 2 to 6), its formation counted, and the riders of every
ship in it are summed against 32 players, 64 entities and 24,576 blocks (`BUBBLE_FULL`), which keeps the capital
hulls out. A hull's blocks are counted once a warp (`WarpChaseRules.BlockCounts`, by her request) and forgotten when
her warp ends. The chasers of one tear are let in one after another into the bubble as the tear found it
(`WarpChaseRules.Room`), each counted against the next.

### D5. Endings follow the host

The host arrives: guests come out at his lane's end plus their offset. He drops out, aborts, loses his coils or core,
is deleted, unloaded past the grace or quarantined: every guest drops out where he got to, each by her own
`PLACE_INTENT`. A guest who aborts drops out alone and the others stay. A guest whose own coils die stays in his field.
`WarpRecovery.guestFate` is the one rule live and after a restart. Fault points `join` and `bubble`
(`-Dvoidcraft.warp.faultPause`) prove every crash order of the join.

### D6. Inside the bubble, held still

A guest is held still at her place. Her crew and riders are measured from her own ship's anchor and place
(`riderTaken`, `heldAt`, `hostSlotOf`), because a capital guest stands over a kilometre behind her host's slot point.
Ordinary sensors and weapons work between bubble mates.

### D7. Cues: CLOSING, BREAKING_IN, TEAR, JOINED, FAILED

`voidcraft:warp_breach` (`Warp.Breach`, `WarpCodec` breach version 1) carries a stage, a role, both ships' engine ids,
the side, the ticks to the tear and a shake (a strength and a length only). The strain before the tear is 450 permille
for the lead, the tear one knock of 1,000 for 88 ticks. Roles: `CHASER` (the ship breaking in), `HOST` (the bubble's
owner) and `MATE`, appended, for every other ship already in the bubble (formation mates and earlier guests), at 40%
of the shake for as long (`Breach.toldTo`, `WarpChaseRules.breachCrews`). `CLOSING` goes to the chased crew alone, and
only when their own warp scanner reads; it is marked told only once it was sent, so a pass on which it did not read
asks again on the next tick. Every way a pursuit ends goes through `WarpChases.cancel`, which keeps what it still owes
(`WarpChases.ended`): a break-in told and never made is told `FAILED` to everyone it was told to, and a `CLOSING` whose
chaser never broke in is told `FAILED` to the chased crew, which ends their warning (`WarpBreachCues`) and her far
hull (`WarpBreakIns`). That covers a cancel, a failed solve or join, a new order replacing the old, and the chaser's
warp ending (`cleanUp`); the chased ship arriving or leaving her warp fails the next solve. A server stop ends every
pursuit and disconnects every client, which forgets every cue. Both ships go to red alert at `BREAKING_IN` through
their own alert book (`ShipAlertKind.SLIPSTREAM_BREACH`, critical, 200 ticks, lapsing by itself); mates are not raised
(`WarpChaseRules.alarmed`). What stealth does to the cues is D13.

### D8. The Helm chase page: `voidcraft:warp_chase`

Once a second, right after the scan, each crew in space is sent `WarpChaseProjection` (`WarpChaseCodec` version 1,
at most 8 rows): the one they chase first, from the server's own reckoning, then the forming fields and departed wakes
their scanner's latest picture shows, by the handles SLIPSTREAM takes. A wake under a field's number is left out,
because SLIPSTREAM names the field first. A field whose lane is not read says `LANE_NOT_READ`. Nothing is reckoned for
a field still forming or a wake until both ships are in the lane. A reckoning's why is its `Refusal`'s ordinal, and the
client takes its `text()` and `fix()`. It is sent only when it changes, and the empty page once to anyone who leaves the
crew. The client keeps it as `WarpChaseView` (`WarpChaseClient.chase()`). Lumen reads it as `ship_system_status`
`chase`, and its manual has a `slipstream` topic.

### D9. CLOSING reads the chased ship's own scanner, in the corridor too

`tellClosing` asks `scans.latest(chased)` for `READING`. That holds in the corridor. Both fenced moves into the corridor
settle in `voidcraft:space` (`settleWarpMove(..., SpaceDimension.KEY)`). The scan takes every active ship framed there
that has a crew or a scanner, and keeps a latest picture for each, every pass. A scanner reads when the last power solve
served it, and `PowerAllocationSystem` has no dimension filter. So the chased crew are told unless their scanner is
missing, destroyed, damaged, unpowered or drowned by their own hot coils. That is the scanner's ordinary rule, and the
cue says so by not coming.

### D10. A returning crew is found anywhere in the corridor

A player who joins in the corridor after their ship was lost is looked for anywhere in its sector (`strandedSlot`), not
only within 1,000 m of a slot point. One whose ship is known to be lost is brought out even though her host still holds
the slot. Anyone else is brought out only from a slot no ship holds. Nobody aboard a ship is moved.

### D11. The chase scenario

`ChaseScenario` (`chase`, `transwarp-chase`, `riptide-chase`, and the `-quarry` forms where the player is aboard the one
chased). The Kestrel and 1 to 5 chasers (default 2), all Endeavours, are built in open space. Each chaser carries a
capital warp scanner in place of her own, which is one block. The Kestrel goes at factor 1. Each chaser orders
SLIPSTREAM once her scanner reads the Kestrel's field. They hold until the Kestrel engages and every chaser is poised,
then go together, at most 600 ticks after the first is poised. The first live run (2026-12-29, a dedicated server,
no client) measured the tear 22 to 23 s after the ships stand with Warp, 32 s with Riptide and 53 s with Transwarp,
whose drive is slower to charge: the catch itself comes at once, and only the 100-tick notice is left before it. A chaser whose scanner never read the Kestrel stays behind and says so.

### D12. The ships of a break-in are shown from the corridor

Until the tear the chaser and the host are in corridor slots 20 km apart, so neither client holds the other, and for
the first moments after the move her chunks are still coming in. The far hulls (ADR-0182) withhold everything in the
corridor. A break-in is the one exception (`FarHullSight.shownInBreach`, pure, beside `hidden`):

- From the locked tear (`BREAKING_IN`) the chaser's crew are shown the host and his mates, and the crews of the host
  and of every mate are shown the chaser. While she only closes, the crew of the ship she chases, who were told
  `CLOSING`, are shown her, which gives them more time. Nobody else is shown anything of the corridor.
- It ends `FarHullSight.AFTER_TEAR_TICKS` (200) after the tear, when it fails, or when either ship leaves the warp it
  began in (her or his record no longer in `TRANSIT` under the same request). `WarpBreakIns` keeps each break-in as
  far as it was told, in memory only: after a restart the corridor is blind until the next is told.
- The server sends them on their own channel, `voidcraft:far_hull_breach` (`FarHullNetworking.BREACH`, the motion
  message's bytes), from a stream of their own (`FarHullBreachStream`). No hello, distance or range decides it, so it
  works with the player's far-hull setting off; the operator's `enabled=false` still turns it off. Every update is at
  the world's origin, unturned and at rest: the pose is never used, so nothing sent says where a slot is. Each level is
  pushed once, unasked, coarsest first, on `far_hull_shape`, inside the same per-player credit and server total as the
  ordinary far hulls, a break-in's queue first. A hull still shown is updated every 40 ticks so the client keeps her.
- A 300 m ship: her shape is demanded the tick her break-in opens and scanned in about 12 ticks (about 380 resident
  sections at 32 a tick); her coarsest level (12 m cells, a few kilobytes) goes on the next tick; all three levels
  are there in about 1.2 s at the default 8,192 bytes a tick, and in about 2 s at the ceiling of 32,768 quads for her
  finest.
  The tear is told 100 ticks ahead, so she is whole before it.
- The client keeps them in a store of their own (`FarHullClient.breachStore`), which the far pass never draws, near or
  far, and which hides no engine copy. `BreachHulls` is what the picture draws her with: `size`, `engineHas` (the far
  hulls' handover rule, `FarHullOwnership.NEAR_COVERAGE`), and `draw`, which puts her middle where the picture says,
  on its axes, stretched and rolled as `WarpRenderMatrix` does it, at the best level held whose mesh is up or can go up
  inside the far pass's frame budget, and puts GL state back. Gone entries and the client's own expiry free them and
  their meshes; a disconnect clears them.

### D13. Stealth and a break-in

The rules already say it, and nothing new is made for the chase. A cloaked ship cannot go to warp, and a ship in warp
cannot raise her cloak (ADR-0171, `cloak engaged`, `IN_WARP`), so no chaser or host is ever cloaked in the corridor.
Camouflage may be up, and it hides a ship from everyone not aboard her (ADR-0148 D5, `hiddenFromPlayer`). So:

- Her far hull is withheld from everyone her stealth hides her from, as every far hull is (ADR-0182 decision 2).
- A cue says where the chaser comes through, so, as a hidden ship's other warp events are (ADR-0171, ADR-0186 D4),
  `CLOSING`, `BREAKING_IN`, `TEAR`, `JOINED` and `FAILED` are withheld from every player of the host's and mates' crews
  she is hidden from (`WarpRuntime.breachToldTo`), and the host is not put on red alert for her. A camouflaged chaser
  comes in unfelt and unseen; once in the bubble the engine still hides her from them.
- Her own crew are aboard her and are always told. A camouflaged host or mate is withheld from the chaser's crew, who
  then see their break-in into a bubble with nothing in it.

## What is off, and why

- Flying inside the bubble is off and has no switch. A switch that did nothing would be a placeholder. Flight needs
  `seen()` to accept a guest out to the bubble's edge, and refusals for tractors and transporters between bubble mates.
  Neither is built.
- A forming field's warp factor is not read: `WarpFieldReading` has no factor, so a field row's is 0. Only the one
  chased (from the reckoning) and a wake (which records it) show a factor.
- Knowing that a ship was lost while her crew were away is memory only. After a restart the sector rule still brings
  them out of a slot no ship holds, but not out of a host's bubble that still flies.
- No bridge console draws the chase page yet. That is the look's part, in another checkout.
- A break-in's far hulls are not wired into the picture in this checkout: `WarpBreach.StandIn` is the look's, and it
  calls `BreachHulls`.
- Nothing here has been run live. What only a running game shows: whether a break-in's hull comes in time and looks
  right where the picture puts her, the stand-in's hand-over to the engine's copy, the scanner's 360 W on a capped
  plant, factor and arm order timing, Riptide's halved read range at under 1 km, the break-in's timing against the
  film, and the cues on each crew's screen.

## Consequences

- `Warp.ChaseJoin`, `Warp.BreachStage` and `Warp.BreachRole` (`MATE` appended) and the refusals `NOT_FASTER`,
  `CATCH_TOO_LATE`, `SHE_IS_FASTER` and `AHEAD_OF_HER` are wire order: new values go last.
- A fifth far-hull channel, `voidcraft:far_hull_breach`, server to client, in the motion message's bytes. An older
  client does not listen and is sent nothing on it.
- Save schema 5 (`WarpSaveCodec`): `record.bubble` and the journal's `joining`. Schemas 1 to 4 read as no bubble. A
  newer file is refused and kept byte for byte, as before. No new file or directory.
- Crew codec pin `dbaebb77...` (the slipstream payloads); `obfuscation/compatibility-inventory.pro` keeps both
  payload records.
