# Tractor beam game logic: proposed design (Dec 30)

A new design for how tractor emitters work in Voidcraft, written so a build agent can implement it. It starts from today's voidcraft-prime code (TractorSystem, TractorTuning.STANDARD, TractorSpringMath) and says what changes. Every number marked **default** is my suggestion for Robert to confirm.

## The short version

Each emitter is its own machine with one state at a time. A cold emitter has to **boot** (open up and build its field) and then **charge** before it can fire. Once it has held a ship, it stays **warm** for a few seconds after the link ends, so it can grab the same ship again instantly. That is what the Tow line film shows: emitter 1's beam snaps from strain, it is still warm, so it re-latches straight away with no boot or charge, and emitter 2, which was cold, joins on a 1 second quick start because the ship had just been holding that target.

## The states

| State | What it means | Draw (standard, 240 W full) | Heat |
|---|---|---|---|
| OFFLINE | No power reaching it, destroyed, disabled, or switched off by the crew. Can't do anything. | 0 | cools -3 a tick |
| COLD | Powered and closed. Lens dark, nothing ready. Needs a full boot and charge to fire. | 5% (12 W) **default** | cools -3 a tick |
| BOOTING | Opening up: the housing deploys (on Graviton the four arms swing up and the field bubble forms). No beam yet. | 50% **default** | cools -3 a tick |
| READY | Booted and armed with no target. Can fire on a short charge. Optional: only if the crew arms it ahead of time. | 25% **default** | holds level |
| CHARGING | Building the shot at a target. The target must stay in the 45° cone and in range the whole time. | 100% | +5 a tick |
| LATCHING | The beam has fired and reached the hull. Force ramps in over 1 s (20 ticks), as today. | 100% | as holding |
| HOLDING | Linked, in one mode: HOLD, PULL, PUSH, TOW or DOCK. Strain and heat build here. | 100% | +10 a tick at full force, scaled by force used |
| WARM | Its own link just ended. Still open, field still shaped on that hull, ready to re-latch that same ship with no charge. 5 s (100 ticks). | 25% | holds level |
| CLOSING | Folding back up. 1.2 s **default**. An engage during closing reverses it into BOOTING from where it is. | 25% | cools -3 a tick |
| TRIPPED | Overheated (heat 900). The link ends, it vents, and it is locked out until it cools. | 0 | cools -3 a tick |
| NO POWER | Power fault: under 25% served for 20 ticks (today's POWER_LOST rule). The link ends with no warm window. | 0 | cools -3 a tick |

## Every state in plain words

Think of an emitter like a car engine with a clutch. Cold is the engine off. Booting is starting it. Charging is revving before you let the clutch out. Holding is driving. Warm is idling at the lights: you can pull away instantly. Tripped is the engine overheating and shutting itself off.

- **OFFLINE: switched off or can't work.** You get here when the emitter is destroyed, disabled by damage, has no power line, or the crew switches it off. You leave when it is repaired, powered or switched on, and it goes to COLD. Why it exists: so damage and power cuts actually take tractors out of a fight.
- **COLD: on, but closed and asleep.** Every emitter starts here, and goes back here after it closes. It sips power. You leave when the crew engages a target or presses Arm: it starts BOOTING. Why: a beam this strong shouldn't fire instantly from nothing, so there is a short wind-up the enemy can see coming.
- **BOOTING: opening up.** The emitter's shell deploys and its field forms (on Graviton, the arms swing up and the bubble grows). No beam yet. You leave when the boot time is done: to CHARGING if there is a target, or READY if the crew only armed it. Why: it gives a cold start its visible, readable wind-up, and gives the crew a reason to arm emitters ahead of a fight.
- **READY: open and armed, no target.** The crew armed it ahead of time, or it finished holding and Stay armed is on. It costs a quarter of its power and doesn't cool, so you can't leave everything armed for free. You leave by engaging a target (only the short charge, 1.2 s on a standard) or by disarming (CLOSING). Why: crews who plan ahead react faster in a fight.
- **CHARGING: building the shot at one target.** The target must stay in the 45° cone, in range and in sight. You leave by firing (LATCHING), or the charge is lost if the target slips out or the crew cancels. Why: it's the moment of tension in the film, and it gives the target a chance to dodge.
- **LATCHING: the beam has fired and caught the hull.** The force builds up over 1 s, as it does today, so a grab doesn't jerk ships. You leave to HOLDING after the second.
- **HOLDING: linked and working.** It does its mode: HOLD, PULL, PUSH, TOW or DOCK. Strain builds if the target pulls harder than this beam can take, and heat builds the whole time. You leave when the link ends: to WARM after a normal break or release, TRIPPED if heat hits 900, or NO POWER after a power fault.
- **WARM: just let go, still hot and aimed.** For 5 s after its own link ends, the field is still shaped on that ship, so it can grab the same ship again instantly with no boot or charge. This is the film's instant re-latch. You leave by re-latching, by engaging a different target (a quick 1 s charge), or when the 5 s run out (READY or CLOSING). Why: a snapped beam should be able to grab straight back, which is what makes the snap feel like a fight and not a failure.
- **CLOSING: folding back up.** About 1.2 s back to COLD. If the crew engages during closing, it reopens from where it is instead of starting over.
- **TRIPPED: overheated and locked out.** At 900 heat the link ends, the emitter vents and it is locked until it cools back to 300, about 10 s. Why: so you can't hold a ship forever with one emitter; you need more emitters or breaks.
- **NO POWER: the power fault.** Under 25% power for 20 ticks, as today. The link ends with no warm window, so it has to boot again once power is back. Why: so cutting a ship's power is a real way to break her grip.

## How it moves between states

| From | To | Trigger | Time |
|---|---|---|---|
| OFFLINE | COLD | power restored, repaired or switched on | 1 tick |
| COLD | BOOTING | crew engages a target, or presses Arm | at once |
| BOOTING | CHARGING | boot finished and there is a target | boot time by grade |
| BOOTING | READY | boot finished, armed with no target | boot time by grade |
| READY | CHARGING | crew engages a target | at once |
| CHARGING | LATCHING | charge finished, target still in cone, range and line of sight | charge time |
| CHARGING | READY (or COLD if it was never armed) | target leaves cone or range (OUT_OF_ARC, OUT_OF_RANGE), line blocked, crew cancels; the charge is lost | at once |
| LATCHING | HOLDING | 20 tick force ramp done | 1 s |
| HOLDING | HOLDING | crew changes mode (HOLD, PULL, TOW, DOCK): no new charge | at once |
| HOLDING | WARM | link ends as OVERSTRAINED, OUT_OF_ARC, OUT_OF_RANGE, LINE_OCCLUDED, ATTACHMENT_LOST, PUSHED_CLEAR, or crew release | at once |
| HOLDING | TRIPPED | heat reaches 900 (EMITTER_OVERHEATED) | at once |
| HOLDING | NO POWER | under 25% power for 20 ticks (POWER_LOST) | 20 ticks |
| WARM | LATCHING | same target engaged again inside the window (by the crew or by auto re-latch): no boot, no charge | at once |
| WARM | CHARGING (quick) | a different target is engaged: skips the boot, charges 1 s | at once |
| WARM | READY or CLOSING | window runs out: READY if Stay armed is on, otherwise CLOSING | 5 s |
| CLOSING | COLD | fully closed | 1.2 s |
| TRIPPED | COLD | heat back down to 300 **default** (about 10 s from 900) | cooling |
| NO POWER | COLD | power back above 25% for 20 ticks | 1 s |
| any | OFFLINE | destroyed, disabled or switched off | at once |

## Timings by emitter grade (defaults)

Cold start is boot plus charge. The standard total stays at the 3 s already planned.

| Grade | Boot | Charge | Cold total | Quick start | Warm window |
|---|---|---|---|---|---|
| Light | 1.2 s | 0.8 s | 2 s | 0.7 s | 5 s |
| Standard | 1.8 s | 1.2 s | 3 s | 1 s | 5 s |
| Capital | 2.4 s | 1.6 s | 4 s | 1.3 s | 5 s |
| Supercapital | 3 s | 2 s | 5 s | 1.6 s | 5 s |
| Strategic | 3.6 s | 2.4 s | 6 s | 2 s | 5 s |

From READY, firing takes only the charge part (1.2 s on a standard).

## The quick start

A cold emitter skips most of the wait when its ship already has the target: the ship is holding it with another emitter, or the target broke free from any of this ship's emitters in the last 5 s. It boots at double speed and charges in one go: 1 s on a standard. This is emitter 2 in the Tow line film.

## Warm re-latch and auto re-latch

- **Warm re-latch:** inside the 5 s warm window, engaging the same target again latches with no boot and no charge, then the normal 1 s force ramp. Strain starts again from 0. Heat carries over, so a hot emitter that keeps re-grabbing will trip.
- **Limit:** one warm re-latch per emitter per 10 s. A second one inside 10 s is a quick start instead.
- **No warm window after:** NO POWER, TRIPPED, OFFLINE, or a different target.
- **Auto re-latch (switch per emitter on the Tractor console):** on by default for HOLD, PULL, TOW and DOCK, off for PUSH. When the emitter's own link ends as OVERSTRAINED, OUT_OF_ARC, OUT_OF_RANGE, LINE_OCCLUDED or ATTACHMENT_LOST, and the same target comes back into its cone and range inside the warm window, it re-engages in the mode it had, by itself.
- **Auto assist:** when an auto re-latch fires, one other emitter on the same ship that is COLD, READY or WARM and has the target in its cone and range joins on a quick start, so the ship comes back with two beams. The console names which emitter came in.
- **Can't hold her:** if the same link strains out again inside 10 s, auto re-latch turns off for that target until the crew engages by hand, and the console says "Can't hold her".

## What happens in the Tow line film, step by step

1. Both emitters start COLD. The crew engages emitter 1: BOOTING 1.8 s, CHARGING 1.2 s, fire, LATCHING, HOLDING (TOW).
2. The Strake's engine relights at 2.5 MN. One standard beam gives 1.5 MN, so strain climbs (today's rule: each tick ask over cap adds ask/cap - 1) and at 20 the link ends as OVERSTRAINED. Only that link ends.
3. Emitter 1 goes WARM. Auto re-latch is on and the Strake is still in its cone and range, so it latches again with no boot or charge.
4. Auto assist brings in emitter 2, which was COLD. The ship just lost that target, so emitter 2 takes the quick start: 1 s, then fires.
5. Two beams give 3 MN, more than her engine, and they haul her back. Heat climbs on both; it stays under 900, so neither trips.
6. The crew releases. Both go WARM for 5 s, then CLOSING, then COLD.

## Strain, heat and power

- **Strain (keep today's rule):** per link, per tick, when the force asked is above the emitter's cap, strain rises by ask/cap - 1. At 20 the link ends as OVERSTRAINED. It falls back when the ask is under the cap (today's decay). It resets to 0 on any new latch.
- **Heat (keep today's numbers):** +10 a tick at full force while holding (scaled by the force used), +5 a tick while charging, -3 a tick cooling. Warns at 600, takes damage past 800, trips at 900.
- **New:** READY and WARM hold heat level (no cooling), so staying ready has a cost. TRIPPED locks the emitter until heat is down to 300.
- **Power (keep today's rule):** under 25% served for 20 ticks ends the link as POWER_LOST. New: it goes to NO POWER with no warm window, and must boot again once power is back.
- **Draw:** each state's draw is in the table above, so engineers see emitters standing by on the power grid.

## What the players see and control

- **Tractor console, per emitter:** its state word and a progress bar (COLD, BOOTING 62%, READY, CHARGING 0.8 s, QUICK START, LATCHING, HOLDING · TOW, STRAIN 14/20, WARM 3.4 s, TRIPPED · cooling, NO POWER, OFFLINE), plus heat.
- **Buttons:** Engage (picks the mode), Release, Arm and Disarm (the READY state), a Stay armed switch, an Auto re-latch switch, and Release all.
- **Mode changes while holding** happen at once, with no new charge. PUSH lets go by itself at 0.9 of range (86.4 m on a standard), as today (PUSHED_CLEAR).
- **The emitter model** shows each state: closed when COLD, deploying while BOOTING, field glowing low when READY or WARM, charging effects, the beam, amber under strain, venting when TRIPPED, sagging shut on NO POWER.
- **Network:** send each emitter's state and progress with the beam state, so everyone nearby sees the same thing. Today only 4 beams per ship are sent (MAX_BEAMS_PER_SHIP); emitter states should be sent for all emitters, not only the 4 with beams.

## What changes from today's code

- Today an engage latches on the same tick (or the next, if the 8 line checks a tick are used up), with only the 1 s force ramp. New: COLD, BOOTING, READY, CHARGING, WARM and CLOSING states, and the boot and charge times.
- Today a broken link just ends; nothing engages again until the crew orders it. New: the warm window, warm re-latch, auto re-latch, auto assist and "Can't hold her".
- Today there is no lockout after a heat trip beyond the fault display. New: TRIPPED holds until heat is down to 300.
- New per-state power draw and heat behaviour (READY and WARM hold heat).
- New client state: emitter state plus progress, synced like the beam.
- Kept as they are: force tiers, range and the falloff past half range, the 45° cone, strain rule, heat numbers, POWER_LOST rule, modes, 12 m standoff, 2 m/s reel, PUSHED_CLEAR at 0.9 range.

## Auto engage: how emitters act on their own

The crew gives the order once: a target and a mode. The ship's tractor computer does the rest. Three levels, set on the Tractor console (my defaults in brackets):

1. **Manual:** the crew picks each emitter and engages it by hand. Nothing happens on its own except auto re-latch, if that switch is on. (Off; for experts.)
2. **Auto group (the default):** the crew picks a target and a mode. The ship picks which emitters to use, boots them, decides how many it needs, brings more in if the target fights back, swaps out hot ones and re-latches after a break. This is how the film plays.
3. **Auto catch (off by default):** the crew marks ships that may be grabbed without a new order: their own shuttles lining up to dock, escape pods, or a ship they have just towed. When one comes into range and the cone, the ship engages it in the mode set for it (DOCK for shuttles, PULL for pods). It never grabs a ship that isn't on that list, a shielded or protected ship, or another player's ship without that crew's consent.

**How the ship picks emitters for a target:**
- It only uses emitters that are working (not OFFLINE, TRIPPED or NO POWER), have the target in their 45° cone, in range and in sight, and aren't already in another group.
- It ranks them: warm on this target first, then READY, then COLD; then closest to the target; then coolest.
- The best one is the **lead**. The next ones are **standbys**.

## Any number of emitters, 1 to 10 and more

Every target the ship holds gets one **tractor group**: the lead, the emitters linked to it, and standbys. An emitter is in one group at a time. The group works out how much force the job needs and how many emitters that takes, every tick.

**How many it uses (defaults):**
- **Need:** the force the mode asks for, from the target's mass and her own engine thrust (the same ask the game already works out for strain).
- **Linked count:** enough emitters that the ask is no more than 80% of their combined cap, so there is room before strain. At least 1, at most the emitters that can see her.
- **Standbys:** 1 extra emitter per group sits in READY whenever one is free, so help is always close.

**Sharing the load:** the group splits the ask across its links by each emitter's cap times its range falloff, so a far emitter takes less. Each link's strain uses its own share, with today's rule. When one link breaks, its share moves to the others on the next tick.

**How it plays like the film (one starts, breaks, then all lock at once):**
1. **The lead goes first.** If one emitter can carry the job, only the lead boots, charges and fires. The standbys boot quietly in the background, staggered 0.15 s apart so you see a ripple along the hull, and wait in READY.
2. **Strain warning calls in help.** When the lead's strain reaches 10 of 20, or her thrust rises past what it can carry, the group calls in as many standbys as the new ask needs. They start a quick charge together.
3. **If the lead snaps first,** it goes WARM. It does not grab back on its own; it waits for the others.
4. **Sync latch:** everyone the group called fires on the same tick: the warm lead with no charge, the rest at the end of their quick charge. The lead waits up to 1 s for them (inside its 5 s warm window). This is the moment in the film where both beams come back together.
5. **The new links share the load,** so strain drops and they haul her back.

**Staying good with many emitters:**
- **Heat rotation:** when a linked emitter passes 600 heat and a standby is ready, the standby charges and latches, both hold for 1 s, then the hot one lets go and cools. With enough emitters a ship can hold a target for as long as it likes without tripping anything.
- **No cascades:** when a link breaks, the others get 0.5 s where strain rises at half rate, while the group brings help in. This stops one snap from tearing every beam off in a row.
- **Limits that keep it fair:** a single target can take at most 6 linked emitters by default, so a big ship can't pin a small one forever with 10 beams. Several targets can be held at once, each in its own group.
- **Server cost:** one group update per target per tick, simple sums over its emitters. The line-of-sight checks (today 8 a tick per server) are spread over ticks in turn; a standby's cone and range check is cached for 5 ticks.
- **Network:** each emitter sends 2 bytes (state and progress) when it changes, for every emitter, not just the ones with beams. Today only 4 beams per ship are sent (MAX_BEAMS_PER_SHIP); raise that to 12, and draw beams far from the camera as one merged beam per group.
- **What players see:** the Tractor console shows each group as a row: its target, its mode, how many emitters are linked, total force against what's needed, the group's strain and heat, and each emitter's state as a small icon. Three or more beams on one target from nearby emitters braid together on screen, like the braid shot in the film.

## The in-game tractor movie (plan)

The game plays short cinematic shots of tractor moments, made from the real game state, the way the films look. Plan for the build agent:

- **Where it shows:** a picture in picture on the Main Viewer and the Tractor console, full screen for anyone who turns it on, and a replay afterwards (like the planned sensor replays). Client side only: it never slows the server or changes what happens.
- **What starts a shot:** group events from the server: BOOT_START, CHARGE_START, LATCH, STRAIN_WARNING, SNAP, SYNC_LATCH, HANDOVER, TRIP, RELEASE.
- **The shots:** close up on the lead emitter while it boots and charges; a wide shot as the beam reaches and lands; the strain shot with the beam going amber; the snap from outside, slowed down for the viewer only; the sync latch from behind the emitters as they all fire together; the braid shot along the beams; a wide tow shot to finish.
- **Effects and sound:** the films' look: the beam volume, motes, the grip glowing on the hull, the shock ring at fire, the Graviton emitter model, and the tractor sounds, kept at moderate volume.
- **Rules:** never takes over the pilot's or gunner's view unless they choose it; any key skips; a settings switch turns it off; one shot at a time per player; nothing plays for a tractor fight the player's ship can't see.

## Decisions for Robert (my defaults in brackets)

1. Keep a separate READY (armed, no target) state that players can switch on ahead of a fight? (yes)
2. Boot and charge split of the cold start (60% boot, 40% charge; standard 1.8 s + 1.2 s).
3. Warm window length (5 s) and one warm re-latch per 10 s.
4. Auto re-latch on by default for HOLD, PULL, TOW and DOCK, off for PUSH? (yes)
5. Heat lockout after a trip until 300? (yes)
6. Draw while COLD, READY and WARM (5%, 25%, 25%).

## Tests for the build agent (red first, then green, in game)

- A cold emitter takes boot plus charge before it latches, by grade.
- Leaving the cone or range while charging cancels and loses the charge.
- A link that breaks from strain leaves the emitter WARM; the same target re-latches in 1 tick with no charge; a different target needs a 1 s quick start.
- No warm window after POWER_LOST or a trip.
- Auto re-latch fires only for the listed reasons and only once per 10 s; the second strain-out shows "Can't hold her".
- Auto assist brings in exactly one other emitter, on a quick start.
- A trip locks the emitter until heat is at 300.
- Each state draws its power, and READY and WARM hold heat level.
- State and progress reach a second client.

## Master prompt

The ready-to-paste master prompt for Claude Code is in voidcraft/"Voidcraft tractor master prompt - Dec 30.md", and inside voidcraft-tractor-handoff.zip as MASTER_PROMPT.md, with both pages' source, the Blender models and this design as TRACTOR_LOGIC.md.
