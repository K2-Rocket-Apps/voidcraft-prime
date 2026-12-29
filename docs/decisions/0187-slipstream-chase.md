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
her is `AHEAD_OF_HER`, and a catch later than 200 ticks (10 s) before she arrives is `CATCH_TOO_LATE`. A chaser on
another lane, or out of warp, fails the chase, said to her crew.

### D4. A break-in is told ahead and made on its tick

Pursuers of one host whose catches fall within 10 s of the earliest go together, on the latest of those ticks. Each
join is journalled (`JOIN_INTENT`) and its chunks built when the tear is locked, 100 ticks (5 s) ahead, and the fenced
move is held for the tear's own tick. A host who has left that warp by then calls it off (`SlipstreamJoin.stayed`).
The guest is placed 400 m plus her radius off the bubble's occupied box (`BubbleSlots`), side by side with any guest
already on that side, and journalled `IN_CORRIDOR` in the host's slot with `record.bubble` set in the same save (save
schema 5). One bubble holds `chase_max_ships` ships (default 6, 2 to 6), its formation counted, and the riders of every
ship in it are summed against 32 players, 64 entities and 24,576 blocks (`BUBBLE_FULL`), which keeps the capital
hulls out.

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
of the shake for as long (`Breach.toldTo`, `WarpRuntime.breachMates`). `CLOSING` goes to the chased crew alone, and
only when their own warp scanner reads. Both ships go to red alert at `BREAKING_IN` through their own alert book
(`ShipAlertKind.SLIPSTREAM_BREACH`, critical, 200 ticks, lapsing by itself); mates are not raised.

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
then go together, at most 600 ticks after the first is poised. The break-in comes about 35 to 40 s after the ships
stand. A chaser whose scanner never read the Kestrel stays behind and says so.

## What is off, and why

- Flying inside the bubble is off and has no switch. A switch that did nothing would be a placeholder. Flight needs
  `seen()` to accept a guest out to the bubble's edge, and refusals for tractors and transporters between bubble mates.
  Neither is built.
- A forming field's warp factor is not read: `WarpFieldReading` has no factor, so a field row's is 0. Only the one
  chased (from the reckoning) and a wake (which records it) show a factor.
- Knowing that a ship was lost while her crew were away is memory only. After a restart the sector rule still brings
  them out of a slot no ship holds, but not out of a host's bubble that still flies.
- No bridge console draws the chase page yet. That is the look's part, in another checkout.
- Nothing here has been run live. What only a running game shows: the scanner's 360 W on a capped plant, factor and
  arm order timing, Riptide's halved read range at under 1 km, the break-in's timing against the film, and the cues on
  each crew's screen.

## Consequences

- `Warp.ChaseJoin`, `Warp.BreachStage` and `Warp.BreachRole` (`MATE` appended) and the refusals `NOT_FASTER`,
  `CATCH_TOO_LATE`, `SHE_IS_FASTER` and `AHEAD_OF_HER` are wire order: new values go last.
- Save schema 5 (`WarpSaveCodec`): `record.bubble` and the journal's `joining`. Schemas 1 to 4 read as no bubble. A
  newer file is refused and kept byte for byte, as before. No new file or directory.
- Crew codec pin `dbaebb77...` (the slipstream payloads); `obfuscation/compatibility-inventory.pro` keeps both
  payload records.
