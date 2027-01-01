# ADR-0187: The slipstream chase

- Status: Proposed (the owner's 2026-12-28 warp request, PR C of the chase logic plan). Amended 2026-12-30: flying
  and fighting inside the bubble (D6, D14 to D16) and the chased crew's warning (D17), the master plan's section 9.
  Amended 2026-12-30 again: PURSUE and ENGAGE ALL follow their target through warp (D18), master plan B10, Phase 7c.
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
her quarry's group either.

Since the owner's flight of `chase 5` (2026-12-29: every chaser went to warp in the Kestrel's group, a group warp, not a
chase) a chaser goes in no group at all, as in the Movie, where every ship is in her own bubble. `WarpChaseRules.apart`
keeps two ships apart when either has a pursuit, by every path: ENGAGE inside the 60-tick window, a RESUME (which
engages again through the same check), and a formation leader's order, because a leader who orders SLIPSTREAM leaves her
group at the order and her guests are rehosted (`WARP-GROUP ship=... leaves her group: she chases ...`). Pursuits are
not saved, so after a restart two ships both restored mid-warp are kept apart until their warps end; a group warp a
restart caught mid-charge therefore goes on ship by ship. Boarding at the tear still puts the guest in her host's group:
that is the one bubble she broke into.

Several chasers breaking into one bubble come in one after another, each on her own tick (D4).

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
`WARP-CHASE ship=... on=... solved: ...`, a refusal in her crew's words. A catch at or after her arrival is
`CATCH_TOO_LATE` (D20; it was any catch later than 10 s before she arrives). A chaser on another lane, or out of warp,
fails the chase, said to her crew.

### D4. A break-in is told ahead and made on its tick

The chase is told from 17 s out, as the Movie tells it, when the lane has the time: since D20 the approach is
`ChaseBerths.approach(room)`, 340 ticks or as much as is left before her arrival, never under 120
(`APPROACH_FLOOR_TICKS`), and her arrival waits for a tear that needs longer (`WarpChases.firstOf`, `holds`). Each chaser of one tear has a tick of her own: the first's plus
`ChaseBerths.beat(kind, order)` (0, 0.45, 0.8, 1.2 and 1.55 s, times 0.8 for Transwarp and 1.2 for Riptide). The
server logs `WARP-BREACH stage=CLOSING chaser=... in=... berth=... order=... together=... tick=... to=...` when it tells
it and `WARP-JOIN ... rest=... box=... centre=... hostbox=... place=...` when she is placed.

Pursuers of one host whose catches fall within 10 s of the earliest go together, on the latest of those ticks. A pursuer
of the same host whose drive is already under way but who is not solved yet is waited for, no later than a tear 10 s
after the earliest catch (`WarpChases.plan`): the first live run (2026-12-29) caught the Kestrel at once, and the second
chaser, 8 ticks behind the first on her formation beat, broke in by a tear of her own 101 ticks later. A pursuit belongs
to the warp SLIPSTREAM armed her for and ends when her drive is at rest again, however it ended
(`WarpChaseRules.warpOver`); before, one who rode the bubble to its end still held hers, `IN_BUBBLE`, there. Each join
is journalled (`JOIN_INTENT`) and its chunks built when the tear is locked, 100 ticks (5 s) ahead, and the fenced move
is held for the tear's own tick. A host who has left that warp by then calls it off (`SlipstreamJoin.stayed`). Her chunk
wait counts from the notice, so chunks that are slow hold the move past the tear, to the 200 ticks from her tickets
every move is given (`WarpRuntime.moveGate`); TEAR is told when the move is made, and the client waits up to 30 s past
the announced tick for it (`WarpBreachCues.LATE_TEAR_TICKS`) rather than dropping the break-in and starting its film
again. A ship whose join is journalled or under way is refused another SLIPSTREAM `TOO_LATE`, as cancel is. The guest is
placed at her berth beside the host, as in the Movie (`ChaseBerths.rest`: berth by her side and rank, 0 to 4 for behind,
above, below, behind, behind), and moved out by `ChaseBerths.clear` until her box stands 8 m (`ROOM`) clear of every box
already in the bubble. The 400 m it was before had no reason but clearance, which the boxes now give. The guests come
out of warp beside each other in the same places. She is journalled `IN_CORRIDOR` in the host's slot with
`record.bubble` set in the same save (save schema 5). One bubble holds `chase_max_ships` ships (default 6, 2 to 6), its
formation counted, and the riders of every ship in it are summed against 32 players, 64 entities and 24,576 blocks
(`BUBBLE_FULL`), which keeps the capital hulls out. A hull's blocks are counted once a warp
(`WarpChaseRules.BlockCounts`, by her request) and forgotten when her warp ends. The chasers of one tear are let in one
after another into the bubble as the tear found it (`WarpChaseRules.Room`), each counted against the next.

### D5. Endings follow the host

The host arrives: guests come out at his lane's end plus their offset. He drops out, aborts, loses his coils or core,
is deleted, unloaded past the grace or quarantined: every guest drops out where he got to, each by her own
`PLACE_INTENT`. A guest who aborts drops out alone and the others stay. A guest whose own coils die stays in his field.
`WarpRecovery.guestFate` is the one rule live and after a restart. Fault points `join` and `bubble`
(`-Dvoidcraft.warp.faultPause`) prove every crash order of the join.

### D6. Inside the bubble: led in, then flying (amended 2026-12-30)

While the break-in film leads her in, a guest is held still at her place: for `ChaseBerths.LED_TICKS` (160 ticks, 8 s)
after her join settles. Her crew and riders are measured from her own ship's anchor and place (`riderTaken`, `heldAt`,
`hostSlotOf`), because a capital guest stands over a kilometre behind her host's slot point.

From then she flies (the master plan's section 9, step 5; B10's "Inside"; `BubbleFlight`). The rule is one table of
where she is (`BubbleFlight.Place`) and what the station bus's domain hold (ADR-0171 D3) still holds:

| Place | Who | FLIGHT | WEAPONS | TRACTOR, TRANSPORTER |
|---|---|---|---|---|
| `ALONE` | a ship alone in warp, or not yet in the corridor | held | held | held |
| `WITH_OTHERS` | a host, or a formation mate, with another ship in the bubble | held | free | held |
| `LED` | a guest whose break-in still leads her | held | free | held |
| `FREE` | a guest past her break-in | free | free | held |

- The host is not let go. He is the bubble's middle and flies the lane, and his journal, slot and arrival are where the
  corridor thinks he is. Formation mates (ships that went to warp together) stay held as well: they did not break in,
  have no berth that moves with them, and letting them go needs the same live run this rule has had.
- A held tractor or transporter press, and a `LED` guest's Helm press, is told to her crew in words (`WARP-HELD`, at
  most once in 100 ticks a ship and domain): a tractor beam or a transporter cannot reach across a warp bubble's field,
  and "the Helm is yours when she is through". Every other hold is as it was and says nothing new.
- While she flies, her arrival offset follows her: his own place coming out plus where her anchor is from his now
  (`BubbleFlight.liveOffset`), so the host's arrival, drop-out, abort or coil loss (D5) brings her out where she is
  relative to him. Her berth's spread arrival place is not used once she flies: the first live run came out 34 m off,
  the spread stretching a berth she had left.
- After a restart a guest who was taken back into the bubble (`WarpRecovery.guestFate` STAY) is let go at once, from
  wherever the save put her: the film does not play again.
- `WarpRecovery.seen()` is unchanged. It answers IN_SLOT within 2,000 m (`WarpRuntime.AT_TARGET_METRES`) of her target
  (her berth) or of the slot's middle. The edge is 1,500 m from the host's middle and her berth is inside the bubble,
  so a guest at the edge is still seen; a guest moved 2,000 m away by something else is still lost.
  `SlipstreamJoinTest.aFlyingGuestIsSeenInHerSlotOutToTheEdgeAndLostBeyondIt` pins it.

Ordinary sensors work between bubble mates: SENSORS is never held. Weapons work both ways while the guest moves:
`BubbleMatesFireTest` fires each gunboat's beam at the other through the real Tactical pipeline from 40 m to 100 m.

### D14. The bubble's edge: 1,500 m from his middle

A flying guest whose hull's middle is more than `BubbleFlight.EDGE_METRES` (1,500 m) from her host's, measured in the
lane's frame, drops out alone at her own point of the lane: `WarpMachine.leftBubble` (`DropCause.LEFT_BUBBLE`,
`WARP-EDGE`), she leaves his group, and her arrival place is her own lane point (`WarpArrivals.alone`). The host and the
others ride on. `chase-fly` says so to the player and ends.

### D15. Nobody flies through a bubble mate: a keep-out push

The host does not move and is held by the engine; a guest under thrust could tunnel through his hull between two
physics steps. So the engine's collisions stay on, and on each new physics observation (`physTickIndex`) a flying
guest whose hull box comes within `BubbleFlight.KEEP_OUT_METRES` (4 m, half of `ChaseBerths.ROOM`) of another hull's
in the bubble, and is not already opening at `min(4 m/s, 0.5 per second of depth)` along the shallowest axis, is given
a one-time impulse back out on that axis (`BubbleFlight.keepOut`, `WARP-KEEPOUT`). It rides her actuator frame
exactly as a kinetic shield's impulse does (ADR-0179: applied on the frame's first physics step only, never a per-tick
wrench a stalled server would repeat) and is dropped when more than 2 ticks old. Boxes are the lane-frame hull boxes
(`WarpChaseRules.Hull`), so a turned hull is boxed generously, never too small.

### D16. A guest who shoots out her host's coils brings both out

D5's coil loss, reached by fire: a guest's weapons are free in the bubble, and a host whose coils are all destroyed
drops out with `COIL_LOST`; every guest's ride then ends `HOST_DROPPED` at his point of the lane.
`GuestFireBreaksTheHostsCoilsTest` proves it by beam fire through the Tactical pipeline, shot by shot, until
`WarpDriveModel` counts no coil (the master plan's section 9, step 6). It is not a new rule; the test passed on its
first run.

### D17. The chased crew's warning and the breach alert

A chased ship whose own warp scanner reads the chaser (D9) shows `VESSEL CLOSING IN SLIPSTREAM - CONTACT 14 S` (the
seconds to contact; "N VESSELS" when more than one), from `WarpBreachCues.alert` (`WarpBreachAlert`, kind `CLOSING`,
`vessels`, `contactTicks`). A ship without a scanner that reads gets no warning, by the owner's word. At the tear the
alert is `WARP BUBBLE BREACHED - VESSEL IN SLIPSTREAM` (`voidcraft.ship_alert.slipstream_breach`). The words are lang
keys (`voidcraft.warp.alert.closing`, `closing_many`, `breached`, `breached_many`); the look draws them.

### D18. PURSUE and ENGAGE ALL follow their target through warp

The owner's word: "PURSUE and ENGAGE ALL can follow through warp with the same keys from the Helm server seat." A ship
under PURSUE or ENGAGE ALL (ADR-0087, ADR-0106) whose target goes to warp follows her with no new key: ENGAGE ALL's
own Helm seat presses the keys a crew's Helm has (factor, SLIPSTREAM, INTERCEPT, CONFIRM, ENGAGE, cancel), as station
commands through `StationGateway`, so every lease, consent and refusal of ADR-0171, ADR-0186 and D2 still decides.

- **What it follows by.** Her own warp scanner's latest picture only (`WarpScanService.seenOf`): the target's forming
  field by the handle her crew were shown, or her departed wake. No route, destination or order of the target's is
  read, and nothing said names a ship, place or number (`WarpFollowReport.words()`). A ship whose scanner reads
  nothing is told why (no scanner, destroyed, damaged, unpowered, drowned by her own hot coils) and loses her target
  as before.
- **The order.** SLIPSTREAM when her chase factor, her own factor raised to her top first, beats the target's
  (`SlipstreamSolve.chaseFactor`); else INTERCEPT to the end of the field's lane. A field is followed only by a
  scanner class that reads its lane; a lesser one says "lane not read" and waits for her departed wake. A wake is
  followed by SLIPSTREAM, which arms her for the end of the wake's lane.
  ENGAGE is pressed only once the target has gone. Out of warp, or once broken into her bubble, the target is held
  while her sensors look for her, and the pursuit is taken up again (`WarpPursuit`, pure, application layer).
- **Engineering still confirms.** CONFIRM is pressed from the Helm seat, which the drive allows only with nobody at
  Engineering or in the Captain's chair; otherwise the follow waits for their sign-off, as a crew's Helm does
  ("waiting for Engineering to confirm"). No consent is bypassed.
- **ENGAGE ALL follows only the target it was engaging.** A target that cannot be followed is let go and the next
  hostile is taken, as one her sensors lost.
- **Words.** Every step and every refusal is said once in the console's words: chat to her crew, a `WARP-FOLLOW` log
  line, `inspect combat`'s `warp follow:` line, the Tactical console's five status words (`WarpFollowWords` at
  `TAC_IDX_WARP_FOLLOW`) and the Automation Console's two cards. A refusal names the reason (switched off, Fleet
  Battle, no scanner, lane not read, no charge, not faster, the drive's own refusal) and stays shown after the
  engagement stands down, until the next order.
- **Switches, and why the defaults differ.** Two Automation Console switches (ADR-0147): `WARP_FOLLOW_PURSUIT`, on by
  default, and `WARP_FOLLOW_ENGAGE`, off by default. A pursuit is the crew's own order to chase one named ship until
  she is destroyed; following her into warp is what that order means, so it is on. ENGAGE ALL is an order to fight
  what is here; warping after one of several would take the ship from the rest of the fight, from her station and
  from what her crew planned, so it is off until her crew switch it on. A ship whose crew switched following off is
  never warped by it. The book reads each switch's own default for a ship nobody has touched, and the saved file
  records only switches changed from their defaults (`ShipAutomationSwitches.changed`), so every older file reads as
  before. Lumen reaches both switches through `automation_switch` and needs no new tool: the follow adds no key.
- **Fleet Battle.** A match ship never goes to warp by it ("a Fleet Battle holds her").
- **Who decides.** Whoever holds the Helm's lease. The seats are ENGAGE ALL's own server seats, so a crew member who
  takes the Helm, or any other control, stands the automation down, as before (ADR-0096, ADR-0100); a follow then
  ends and no warp order follows.
- **Across the warp's moves.** The fence of each fenced move releases the seats' leases and suspends their sessions
  (ADR-0171). While a follow holds her, ENGAGE ALL waits for the ship to be active again (up to 600 ticks), adopts her
  new handle and opens the same seats again (a new incarnation of the same sessions); if a crew member took the Helm
  or Tactical in between, it stands down with `STATION_CREWED`. The autopilot letting go for warp (`WARP`) does not
  end it. Warp recovery is untouched: nothing here moves, saves or restores a ship.
- **Run live** on 2026-12-30 on a windowless dedicated server, no client, in `scenario chase-fly` with
  `/voidcraftdev engage <chaser> on pursue-<Kestrel>` and no warp order given: a pursuit that broke into her bubble by
  her wake and fought on inside, seated again after the move; one that could not catch her (both at factor 3),
  ordered INTERCEPT, came out at the end of her lane and found her again; and one whose crew switched following off,
  which said so and never touched her drive. 30 of 30 checks, judged from the server's `WARP-` lines and
  `inspect combat`. A pursuit ordered while she still charges fights her as before and may destroy her first.

### D19. A held tear, a guest let go, and a move that waits for its ground

These follow up the exacthull review (2026-12-30), findings 3 and 4, as the owner decided them.

- The tick a guest's lead ends and she is let go (`WarpRuntime.fly`), her own crew alone are told `FREE`
  (`WarpChaseRules.freedCrews`). The client keeps that moment in `WarpHelmFree` (`WarpChaseClient.helmFree()`), and
  the prompt reads it instead of counting the lead on its own clock.
- A pending move counts only the ticks its gate is `CHUNKS` (`MoveWaits`). The ticks a join is held for its tear's
  own tick are not a wait for ground.
- A join that passes its tear's tick still waiting for ground tells the tear's crews `HELD` once, so the film neither
  rips the wall early nor gives her up as late. Her real tear is told as `TEAR` when she is moved.
- Past 100 ticks of waiting, the crew record says why (`Warp.Waiting.DESTINATION_LOADING`, crew record version 6).
- A join called off at its tear names the host's real state: `HOST_LEFT_WARP`, `HOST_RECOVERING` or `OWN_WARP_ENDED`.
- A ship still where she stood (journal `CORRIDOR_INTENT`, record `ENGAGING`) stands down after 3,600 ticks with no
  ground. She is let go, her tickets are released, her journal goes back to no move and gives up its slot, and her
  crew are told why.
- A ship already in the corridor waits on, however long it takes.
- She never moves without ground.
- On the client a held tear ends with the trip (picture review F4). `HELD`'s ending is told to her crews by ship, so a
  player who left the crew during the hold (dead and respawned, stepped or beamed off) never hears it. What
  `WarpBreachCues` holds is let go on the tick this crew's record leaves `TRANSIT` (`WarpBreachCues.crew`, from a
  client tick in `WarpChaseClient`). Only that edge does it, so a cue told a tick before the record says `TRANSIT` is
  kept, and she got away is kept for its 6 s. Under that, a held tear is let go 7,200 ticks past its due tick
  (`HELD_TEAR_TICKS`), twice the stand-down above. A join in the corridor that waits longer still loses its film and
  its warning there. Her `TEAR`, if it comes, starts the film at the tear.

`HELD` and `FREE` are appended to `BreachStage` and written as breach version 3. Every older stage is still written
as version 2, and a version 2 cue naming either is refused. `HelmStandingTest` puts `chase-fly`'s player in front of
the Helm on every hull it casts (`Standing.atHelm`).

### D20. A catch the lane allows is a catch (2026-12-30)

The owner flew `chase-fly` on 30 December at warp 9 after the Kestrel at warp 2: "it said chase over, i get out first
then the ship gets out 10 sec later". In `play-1230-1814/both-late.log` (18:23:35 to 18:24:00, and the same at 18:22 and
18:25:45) his whole trip was 218 ticks and the solve caught her at 12860, but the tear was staged at 13100, 340 ticks
on (the Movie's 17 s, D4), after his own arrival at about 12961. The scenario's speed-up then set her to factor 2, the
solve said `CATCH_TOO_LATE` (judged against that tear and 10 s inside, not against her lane), she got away, "she
reaches Alpha Centauri first", and she came out 14 s after him. Four root causes, each fixed where it was:

- **A chaser flew to the far end, not to her.** Under SLIPSTREAM she now flies to the ship she chases
  (`SlipstreamSolve.keep`, `WarpMachine.keep`, run by `ChasePacer` in P8 every tick): the tick before she would pass
  her she is put level with her (her whole permille, never ahead) and timed to come out with her, and she holds station
  there, following her pace as far as her own drive can, until the tear. One whose drive cannot hold her pace falls back
  to her own. One already ahead of her is not slowed to her (`AHEAD_OF_HER` stands). When the pursuit ends without a
  tear she goes back to her own pace. She never passes her and never comes out before her while the chase lives.
- **The approach was a fixed 340 ticks.** It is now as long as there is time for (`ChaseBerths.approach`): the full
  340 when her lane has it, less when it has not, never under `APPROACH_FLOOR_TICKS` = 120 (6 s). The floor is read
  from the films: closing astern at 11 s and touching at 13 (`ChaseRoad`), the lean on the wall from 4 s before plus
  half the last of five beats (`BreachFilm`), Riptide's reach of 1.7 s, and longer than the 5 s lock (`NOTICE_TICKS`),
  so a CLOSING told 6 s out starts the film at -6 and loses nothing that is drawn.
- **Too late was judged against the film, not the lane.** A catch is now `CATCH_TOO_LATE` only when it would come at
  or after her own arrival, and every pursuit is solved by each ship's own drive's pace (`SlipstreamPace.natural`),
  whatever the chase has her flying at, so a chaser holding station, or a host held for her, is solved as the lane
  really stands. `NOT_FASTER` and `SHE_IS_FASTER` are unchanged.
- **No room after a late catch.** When even the floor, the tear's beats and the 10 s inside (`JOIN_MIN_TICKS`) do not
  fit before she arrives, **her arrival waits** for them, as the owner suggested and as a held tear already may (D19):
  `WarpChases.holds` gives the first tick she may come out on (her last tear plus 200 ticks), and `ChasePacer.holdHosts`
  retimes her (`SlipstreamPace.hostEnd`) to come out no sooner, then lets her go to her own pace when nothing needs her.
  The longest she can be held is the floor, the last beat and the 200 ticks: about 18 s past her own arrival. Those
  beside her follow her new end. The log says `WARP-CHASE host=... waits for the break-in into her: out at ...` and
  `WARP-CHASE ship=... level with her at ... permille: she holds station beside her`.

Several chasers of one tear are all staged (none is left out for want of room any more), and her arrival waits for the
last. EMERGENCY warp is the same transit at its factor. A host who speeds up or slows down in the approach is followed
while the chaser's drive can follow her; when she speeds up so that a staged tear no longer fits before she arrives, the
tear comes sooner, to what fits, but never under the floor from when CLOSING was first told nor inside the 5 s lock,
and her arrival waits for the rest. A staged tear still never moves later for room. The station keeping and the holds are kept in memory, as the pursuits are: a
restart ends both, and a ship that was held flies on at the pace she was last given. `ChasePropertyTest` flies the real
book, solve and pacer over every pair of factors 1 to 9, Warp, Transwarp and Riptide, start gaps and lane lengths:
faster by the chase rule and in reach of her before her lane ends means the tear is made while both are in transit and
her bubble stays shut 200 ticks after it; out of reach means no tear; and in every case the chaser never passes her
and never comes out before her while her chase lives. It also flies three chasers in one tear, the owner's own case,
and her speeding up or slowing down in the approach. On its first run it found a ratchet: a host the chase had never written was
retimed to an end reckoned again from her whole permille, which for a slow ship (a quarter of a permille a tick) was a
tick or two later than her own, and each retime started her again from the whole permille, so a warp 1 Kestrel came out
540 ticks late with no break-in needing it. An unwritten ship's own end is now her run's, a written one's is reckoned
from where she is exactly, and a host is held only while a break-in holds her (`SlipstreamPaceTest`). The first live
run (2026-12-31, a windowless dedicated server) found that a crew taking a `chase-fly` chase never ordered SLIPSTREAM:
the scenario's crews asked her scanner for her forming field only, and by the time his crew takes the chase she is in
warp and only her departed wake is read. A crew now orders on her field while it forms, else on her departed wake,
never on a wake whose number a field's row also shows (`WarpScanService.chaseHandle`, `WarpScanServiceTest`).
The second run found what every bubble flight since D14 had done (it is in runs of 30 Dec too): a guest drops a beat
after her host (`WarpGroups.dropBeatTicks`). In that beat he had gone out of the corridor, so her edge check found
him 10,537 km off and dropped her "alone" at about 993 permille, where she was in the lane, and told her crew so. Her
edge is now judged only while he still holds his bubble: in transit, in the corridor, with no move of his in hand
(`BubbleFlight.hostHoldsHisBubble`); after him she rides out at her place beside him. `WarpRuntime.fly` asks one
step, `BubbleFlight.edge`, which takes her host from her own record and his state, move and distance from his, so
`BubbleFlightTest` turns red when the check is taken out or reads her record for his. That is not a new rule: it is
what recovery already did for a restart in that beat (`WarpRecovery.guest` says ARRIVE once he is out, and
`SlipstreamJoin.ending` acts only on a drop-out), and her own transit, timed at the join to his end plus her beat,
brings her out as an ordinary arrival, as it does every formation mate (`GuestArrivalTest`, by each drive, for three
guests and two formation mates). A host who drops out, aborts, loses his coils or is gone is unchanged: `endRides`,
which runs before `flyGuests` each tick, drops every guest `HOST_DROPPED` where he got to. The same run had the coach
say the player gave an order of his own at the break-in: in warp the drive reports the factor it is kept at, or the
host's, so a factor change is now an order only while he is out of warp.

`chase-fly` (D11) was fixed with it:

- Her scripted speed-up is made only when, after it, he is still the faster in a chase and still reaches her with the
  floor and the 10 s inside to spare; otherwise she keeps her factor, logged. "She pulls away" is said only for
  `NOT_FASTER` and `SHE_IS_FASTER`, "She is too far ahead" for `CATCH_TOO_LATE`.
- The pace check for `chase-fly` (`ChaseScenario.flyTripTicks`) leaves a slow player time: 1 s to the Helm, up to 15 s
  to give the order, 20 s to charge a normal drive (the owner's own 14 to 21 s and 20 s; a Riptide drive charges
  twice as long and a Transwarp one four times, by `WarpDriveRatings`' charge time, `Fly.chargeTicks`), the spin-up, then the catch at warp 9, the
  floor and the 10 s inside. At 5 s a light-year that fits by Warp; by Riptide it needs 6.1 s a light-year, and by
  Transwarp (1.5 times as fast on Alpha Centauri's 4.37 ly, and the longest charge) her whole warp is 49 s against the
  135 s a slow player needs: 13.9 s a light-year. The coach's last moment for the order (`orderBy`) takes the same
  charge. Until 2026-12-31 every drive was reckoned at the normal 20 s: the last live flight, `transwarp-chase-fly` at
  8, was lost because her crew's Transwarp drive charged 769 ticks (38 s), and she was at Alpha Centauri 22 s
  before he could reach her. Since 2026-12-31 (the owner: a scenario runs when it is typed without numbers) each fly version flies
  its two ships at a pace of its own, the number typed after its name, seconds a light-year (1 to 600): with no
  number 16 by Transwarp (13.9 and room), 7 by Riptide (6.1 and room) and 5 by Warp, whatever the server's `seconds_per_light_year`.
  The pace is set on both ships on the chase's first tick, before the Kestrel is armed (`WarpRuntime.flyAt`, log
  `WARP-PACE`), reckons only their warps, is not saved, and is put back to the server's when the run ends. A number
  typed too fast is refused with the least that fits (`transwarp-chase-fly 6` says to type 14 or none). The chases you
  watch keep the server's pace; their number is still their chasers (`ChaseScenarioTest`,
  `everyChaseNameTypedPlainlyIsAccepted`). Bringing him to the Helm while she charges, so that his order and charge
  overlap hers, would make room at 5 s; it is not done, because a player who engaged before she went would be ahead
  of her in her own lane.
- **The coach.** While the chase is his to fly, its one next step stands on his screen as a scenario caption, with the
  seconds left before it is too late when the server's pace says so: "Right-click the Helm.", "Press NAV, then
  WARP, then CHASE." (then "Pick her and press SLIPSTREAM."), "Set warp factor N or more on the WARP panel.", "Your
  drive is charging.", "Press ENGAGE on the WARP panel." It is told again when the step changes and every 5 s; his
  client counts down only "Contact in N s", so the seconds are a server count. Whether he is at the Helm is read from
  his console session (`Orders.helmAttended`, `StationGateway.sessionsOn`); which page the Helm shows is the client's,
  so the SLIPSTREAM step names every press from the Helm's first page: WARP is a key of its NAV page, the factor keys
  and ENGAGE are on the WARP panel that opens, and the panel's CHASE page holds only the ships, the sides and
  SLIPSTREAM (2027-01-01).
  When he has given no chase order 15 s after he is at the Helm (sooner, half of what the lane leaves, when that is
  less), his crew takes the chase by `chase`'s own orders (full factor, SLIPSTREAM behind, confirm, ENGAGE) and says
  "You gave no order, so your crew is taking the chase." One half way through (a factor set, a drive armed, a chase
  ordered) is not overridden but told "One step is missing." and the step. Any order of his wins: once his factor or
  his chase is not what the crew set, the crew keeps its hands off (`CHASE-COACH` log lines). His factor is the one
  set on his drive (`Orders.setFactor`, the drive record's), never the one it reports: that is 0 until his drive has
  its facts and then her top, so a player who gave no order read as one half way through and lost her (2027-01-01).
  A chase he ordered himself whose drive is ready and signed off (or under the emergency override) and not engaged
  is engaged by his crew 3 s after READY, never later than 1 s before the last tick that still catches her, and says
  "Your drive is ready and the chase cannot wait, so your crew engages it." (2027-01-01: his presses never reached
  the drive). Each arming of his drive is its own: an abort of his, or a factor he sets once it is ready, is hands
  off for that drive only, and the next he arms may be engaged again; each READY (after a hold, a lost sign-off or
  the chase ordered again) gives him a whole 3 s again, and its factor is the one he set for it. It engages only
  while a player is aboard her: with none aboard his crew waits, and engages once one is back (`CHASE-ENGAGE`).
- The end says why: no chase order given, his drive never engaged, his factor too low (and which would have done), or
  too late (and by how much, when the pace is known). One who came out at the end first is told so, never that she
  arrived first.
- "Contact in 17 s" was the whole line, so it was the caption's title and stood still; it is now "Closing in on her.
  Contact in N s.", and his client counts the second line down.
- The scenario list says `chase`, `chase-quarry` and their Transwarp and Riptide forms run by themselves ("it chases by
  itself") and `chase-fly` that you fly it ("you fly it yourself").

The coach is a scenario's, not a console's: it adds no station command, console page or status, so there is no Lumen
tool to add for it. Its crew gives the Helm's own station commands, as `chase`'s crew does.

### D7. Cues: CLOSING, BREAKING_IN, TEAR, JOINED, FAILED, GOT_AWAY

`voidcraft:warp_breach` (`Warp.Breach`, `WarpCodec` breach version 2, and 3 for D18's `HELD` and `FREE`) carries a
stage, a role, both ships' engine ids, the side, the ticks to the tear, a shake (a strength and a length only) and the staging: her berth, her order in the
tear, how many go together and the longest beat, so the client stages the Movie's shots from the cue alone
(`WarpBreachCues.View`). `CLOSING` is told per chaser from the moment the tear is staged, at least 340 ticks before it,
with the ticks to that ship's own tear, and told again whenever that changes by more than 2 ticks
(`WarpChases.RETELL_TICKS`); the crews of every chaser of a tear are told of every chaser of it, and the host's and his
mates' while their own scanner reads. The stand-in hulls (`FarHullBreachStream`) are sent from `CLOSING` to all who are
told. She gets away: a chaser told `CLOSING` whose solve says she is outrun (`NOT_FASTER`, `SHE_IS_FASTER`,
`CATCH_TOO_LATE`) for 100 ticks (`AWAY_TICKS`) ends `GOT_AWAY`, told to everyone the chase was told to, and the client
holds it as `View.away()` for its last moments. It has no sound yet. The role stays `CHASER` for the ship breaking in.
The strain before the tear is 450 permille for the lead, the tear one knock of 1,000 for 88 ticks. Roles: `CHASER` (the
ship breaking in), `HOST` (the bubble's owner) and `MATE`, appended, for every other ship already in the bubble
(formation mates and earlier guests), at 40% of the shake for as long (`Breach.toldTo`, `WarpChaseRules.breachCrews`).
`CLOSING` goes to the chased crew alone, and only when their own warp scanner reads; it is marked told only once it was
sent, so a pass on which it did not read asks again on the next tick. Every way a pursuit ends goes through
`WarpChases.cancel`, which keeps what it still owes (`WarpChases.ended`): a break-in told and never made is told
`FAILED` to everyone it was told to, and a `CLOSING` whose chaser never broke in is told `FAILED` to the chased crew,
which ends their warning (`WarpBreachCues`) and her far hull (`WarpBreakIns`). That covers a cancel, a failed solve or
join, a new order replacing the old, and the chaser's warp ending (`cleanUp`); the chased ship arriving or leaving her
warp fails the next solve. A server stop ends every pursuit and disconnects every client, which forgets every cue. Both
ships go to red alert at `BREAKING_IN` through their own alert book (`ShipAlertKind.SLIPSTREAM_BREACH`, critical, 200
ticks, lapsing by itself); mates are not raised (`WarpChaseRules.alarmed`). What stealth does to the cues is D13.

### D8. The Helm chase page: `voidcraft:warp_chase`

Once a second, right after the scan, each crew in space is sent `WarpChaseProjection` (`WarpChaseCodec` version 1, at
most 8 rows): the one they chase first, from the server's own reckoning, then the forming fields and departed wakes
their scanner's latest picture shows, by the handles SLIPSTREAM takes, the wakes youngest first (the live run of
`chase-fly` found the Kestrel's tenth of sixteen behind old wakes of earlier chases, and off the page). A wake under a
field's number is left out, because SLIPSTREAM names the field first. A field whose lane is not read says
`LANE_NOT_READ`. Nothing is reckoned for a field still forming or a wake until both ships are in the lane. A reckoning's
why is its `Refusal`'s ordinal, and the client takes its `text()` and `fix()`. It is sent only when it changes, and the
empty page once to anyone who leaves the crew. The client keeps it as `WarpChaseView` (`WarpChaseClient.chase()`). Lumen
reads it as `ship_system_status` `chase`, and its manual has a `slipstream` topic.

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

### D11. The chase scenarios

The owner's flight of `chase 5` (2026-12-29) was a group warp, and his words were that a chase is a ship already in
warp, caught by a faster one. `ChaseScenario` now tells the Movie, by each drive (`chase`, `transwarp-chase`,
`riptide-chase`), in three forms:

- `chase` (and the other two): the Kestrel goes at factor 1 and is in warp for 8 s (160 ticks), seen going, before 1
  to 5 chasers (default 2) go together at a higher factor. Their sides are behind, above, below, behind, behind, so five
  take berths 0 to 4. Each carries a capital warp scanner in place of her own and orders SLIPSTREAM on the Kestrel's
  field; a chaser whose scanner never read it stays behind and says so. 45 s (900 ticks) after the last is in, the
  Kestrel drops out and all come out beside her; the scenario is over then and does not start over.
- `chase-quarry`: the same, told from the Kestrel's bridge.
- `chase-fly`: the Kestrel is in warp already and the player has the Endeavour's Helm, whose ship carries a
  supercapital scanner so she reads the Kestrel's wake. He gives every order himself (factor, SLIPSTREAM, side) on the
  chase page; the scenario does nothing for him but the crew's readiness (the drive's way and the confirm), and, since
  D20, the coach. When he is half way to her she goes one factor faster, once, as the Movie's `flyStep` does, but only
  when he is still the faster after it and can still catch her. He can lose her: outrun, she gets away (`GOT_AWAY`),
  and the scenario says why and is over.

Each is told in the Movie's words (`wordsInv`), short, and its title says CHASE; the group warp (`warp [1-7]`) is
unchanged and says GROUP WARP. All are in the cast picker (ADR-0138) by the roles `quarry` and `chaser_1` to
`chaser_5` (`chaser` for `chase-fly`), each an Endeavour or one of the Resolution's five versions.

#### D11, as amended on 2026-12-30: set up before he is aboard

The owner played `chase` and said: "2 ships launch, I'm in, then 2 behind me. It needs to make sense to me, and like in
the movie." He was brought aboard first and then watched the setup happen round him. Now everything that takes time
happens before he is aboard, while he waits where he stood and is told it is being set up (`ChaseStaging`):

- A step `stage` after the builds ticks the same chase until, in `chase`, the Kestrel has been in warp at least 3 s and
  every chaser still in it waits only to be sent (READY, confirmed, settled: charged, signed off and turned), or the
  first has waited half a minute for the rest. Then he is brought aboard, and his ship goes 5 s later
  (`GO_AFTER_BOARD_TICKS`): the chasers go at the later of her transit + 8 s and boarding + 5 s, so her lead, and with it
  the CLOSING beat 17 s before the tear, is never earlier than before. After two minutes he is brought aboard as it
  stands.
- In `chase-quarry` the Kestrel waits charged for him; he is brought aboard when she and the chasers wait only to be
  sent, and she goes 5 s later. In `chase-fly` he is brought to the Helm 1 s after she is in warp; he still arms his
  own ship (SLIPSTREAM is his order), so his first 5 s are his.
- He is told, in order: "Setting up: building ...", "Setting up: the drives are charging ...", "Setting up: the Kestrel
  is in warp. Taking you aboard.", then aboard who he is, whom he chases and what comes ("You are on the Endeavour. The
  Kestrel is already in warp, ahead of you. You go after her in 5 s. Press = to watch it like the Movie."), then the
  Movie's words at its beats. With `chase 2` to `chase 5` the others are named aboard and as each is in.
- One chaser by default (it was two). The Kestrel is a Resolution unless another is cast: another class from her
  Endeavour chasers, the Endeavour's two-deck sister with a warp drive, a bridge, air and gravity, and under 4,096 blocks,
  so the Kestrel and five chasers still keep the six-ship and 6 x 4,096-block bubble rules
  (`theKestrelIsAnotherClassAndTheWholeCastFitsOneBubble`).
- Every line he is told also goes to his client on `voidcraft:scenario_caption` (`ScenarioCaption`: title, second line,
  warning, ticks shown), replaced by the next and gone after its time, for the picture to draw.
- The run logs `CHASE-STAGE herTransit|boarded|go|closing tick=...` (run ticks) whether or not a player is aboard, so a
  windowless server shows the timing.

#### D11, as amended again on 2026-12-30: a chase nobody breaks into fails, and says why

A live test of 2026-12-30 (01:59:21 to 02:00:09) never broke in. That run's `config/voidcraft-warp.properties`
held `seconds_per_light_year=1.5`, written at 01:57:23 in `scripts/warp-poc.py`'s film format; the game's default is
30. At 1.5 the Kestrel's warp to Alpha Centauri at factor 1 lasts 22 s (15 s by Transwarp), while a break-in needs about
42 s of it: her 8 s lead, the chasers' spin-up, the 17 s of CLOSING counted from their first solve (D9) and the 10 s
they must be inside before she is out (`JOIN_MIN_TICKS`). Every solve said `CATCH_TOO_LATE`; that does not end a
pursuit, so the chasers flew on, overtook her and came out first, and the scenario said only that nobody came out
beside her and COMPLETED. No charted lane is long enough at that pace (the longest, Alpha Centauri to Barnard's Star,
gives Transwarp 25 s), and no start of the chasers can fit 27 s into 22, so the warp's rules being kept, the scenario
cannot be flown there. Now:

- The chase's first step (`pace`) reads the server's pace and the lane's length and, when her warp would be shorter than
  the chase needs (`ChaseScenario.chaseTripTicks`), fails at once and says so with the numbers and the
  `seconds_per_light_year` that would do: 2.9 for Warp and Riptide, 4.3 for Transwarp. The log has
  `CHASE-STAGE pace secondsPerLightYear=... herTripTicks=... neededTicks=...`.
- A pursuit whose last solve said she was outrun (`CATCH_TOO_LATE`, `SHE_IS_FASTER`, `NOT_FASTER`) is failed with that
  reason when her own warp ends or the warp she chased does (`WarpChaseRules.outrunAtEnd`): her crew is told
  "Slipstream chase ended: she reaches the end of her lane before you could reach her." (D20; it said she arrives
  before you could break into her bubble) and the log has `WARP-CHASE ... failed:`.
  Before, the ship that came out first was told nothing and the other that the field was no longer read.
- A chase in which nobody breaks in tells each chaser not yet told why, the player's own ship first ("Endeavour's chase
  came to nothing: ..."), then "Nobody broke into the Kestrel's bubble: ...", and the run ends FAILED with each reason,
  not COMPLETED. One the player flies and loses (`chase-fly`) fails the same way.
- "You come out beside her" is said, and the run is COMPLETED, only when both ships are out of warp and within
  `ChaseScenario.BESIDE_METRES` (2,000 m) of each other, read from the server's own places (`WarpScenario.Orders.where`,
  `WarpRuntime.whereIs`). A chaser who got in but came out farther off is named with the distance ("Endeavour B came
  out of warp 50 km from her"), or as at a place not known, and the run ends FAILED; one who flew out of her bubble
  ("dropped out of warp alone") fails too. Before, a break-in with both ships out of warp was COMPLETED wherever they
  were, and the fly version said "you come out beside her" when she dropped out, before he had (the owner, 2026-12-31).
- A cast that names `chaser_2` (as a live test's `cast chaser_1=endeavour chaser_2=resolution` from the console did) flies
  two chasers though one is the default: a chaser named is a chaser flown.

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

- Formation mates are not let go inside a bubble, and the host never is (D6). A crewless guest flown far from her
  berth may reach chunks the corridor's tickets around her berth do not hold.
- The client's warp camera (`WarpInputGate`) still takes the keys while the warp view is open: to fly inside, the
  pilot closes it. That is the look's file.
- Sensors between bubble mates are proven by the hold's rule (SENSORS is never held), not by a picture test.
- Surveying the destination during warp is not built (the plan's "not now").
- A follow through warp (D18) is not saved: a restart mid-follow ends ENGAGE ALL as any restart does, and the ship's
  own warp is recovered as every warp is. No bridge console draws its words yet; that is the look's part.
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

- `Warp.DropCause.LEFT_BUBBLE` is appended last (D14); the warp codec sends it by ordinal and the save by name.
- `Warp.ChaseJoin`, `Warp.BreachStage` and `Warp.BreachRole` (`MATE` appended) and the refusals `NOT_FASTER`,
  `CATCH_TOO_LATE`, `SHE_IS_FASTER` and `AHEAD_OF_HER` are wire order: new values go last.
- A fifth far-hull channel, `voidcraft:far_hull_breach`, server to client, in the motion message's bytes. An older
  client does not listen and is sent nothing on it.
- Save schema 5 (`WarpSaveCodec`): `record.bubble` and the journal's `joining`. Schemas 1 to 4 read as no bubble. A
  newer file is refused and kept byte for byte, as before. No new file or directory.
- D18 adds two `AutomationSwitch` constants, by name in the automation file; `TACTICAL_STATUS_SIZE` grows by five
  words (`WarpFollowWords`), after the automatic Nullstar word, still inside the Helm's share. `WarpFollowStage`,
  `WarpFollowMode` and `WarpFollowWhy` ride those words by ordinal: new values go last.
- Crew codec pin `dbaebb77...` (the slipstream payloads); `obfuscation/compatibility-inventory.pro` keeps both
  payload records.
