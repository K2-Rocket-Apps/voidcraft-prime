# Combat audio

Issue #168 gives combat its own Voidcraft sounds. This page records what is shipped, what is not and
why, the rules every cue follows, the budgets that keep rapid fire from becoming a wall of samples,
and how to add a cue. The code names the same rules where they are enforced.

## The cues

**This page's first sections describe Issue #168's pass and the cue families added after it. The recorded sound set
of November 2026, the cues it added and the "use old sounds" setting are in
[The recorded sound set](#the-recorded-sound-set), which also corrects what the older sections say is not shipped.**
`CombatCue` is the full list of cues; the counts in the older sections below are of their own passes, not of the
whole enum.

Eleven cues are registered, each one `voidcraft:` sound event, listed in
`dev.voidcraft.model.audio.CombatCue`: the eight below, and the tractor beam's three
([below](#the-tractor-beams-cues)). Each plays from a packet describing a **committed** outcome,
at the authoritative world position that packet carries, through `playLocalSound` — there is no
sound system beside it.

| Cue (`CombatCue`) | Event | Played when | Where |
|---|---|---|---|
| `BEAM_DISCHARGE` | `voidcraft:combat.beam_discharge` | a resolved fire attempt, hit or miss | the muzzle |
| `BEAM_IMPACT` | `voidcraft:combat.beam_impact` | the same attempt, if the server said it hit | the struck cell |
| `SHIELD_IMPACT` | `voidcraft:combat.shield_impact` | a committed shield impact that did not collapse the region | the impact anchor |
| `SHIELD_COLLAPSE` | `voidcraft:combat.shield_collapse` | a committed shield impact that collapsed the region | the impact anchor |
| `TORPEDO_LAUNCH` | `voidcraft:combat.torpedo_launch` | a committed guided-weapon `LAUNCH` | the launch point |
| `PROJECTILE_IMPACT` | `voidcraft:combat.projectile_impact` | a committed `IMPACT` | the impact point |
| `EXPLOSION` | `voidcraft:combat.explosion` | a committed `IMPACT` (after the strike) or `INTERCEPT` | the event point |
| `EXPLOSION` (punch-through) | `voidcraft:combat.explosion` | a `voidcraft:punch_through` packet: a torpedo or missile that collapsed a face and went off at the hull behind it ([ADR-0108](decisions/0108-shield-contact-and-world-block-impacts.md) Amendment 2). Weight 0.35 to 1.0 by the share of the round left at the hull (`CombatAudio.punchThrough`), heard once, one to four ticks after the packet at normal speed, as the jet reaches the hull on the picture's own clock and from the picture's own start, so it agrees with the picture under `/voidcraftdev timescale` too (`PunchThroughSounds`, `PunchThroughSoundClockTest`), so the cue's one-a-tick budget is not spent by the round's own explosion on the bubble. The hull impact's own at-impact sound within six blocks of it on the same ship gives way to it only if it really plays: held on the waiting explosion, it plays in its place when the explosion is refused by its budget, out of earshot or silenced, and after one that played it is not played for two ticks (`ImpactSoundGate`); its sounds to a viewer aboard always are | the hull point, through the ship's transform |
| `ENGINE_*_LOOP` (main, maneuver, lift, thruster) | `voidcraft:combat.engine_<sort>_loop` | a sort of engine burns in a ship's authoritative exhaust ([ADR-0189](decisions/0189-engine-sounds-by-sort.md)) | the thrust-weighted middle of that sort's engines |
| `ENGINE_*_IGNITE`, `ENGINE_*_CUT` (main, maneuver, lift) | `voidcraft:combat.engine_<sort>_ignite` / `_cut` | a sort of engine on a ship lights / goes out | the middle of its engines |
| `ENGINE_MAIN_SURGE` | `voidcraft:combat.engine_main_surge` | a main bank's burn jumps by 0.25 or more within a few ticks | the middle of the bank |
| `ENGINE_THRUSTER_PUFF_1..3` | `voidcraft:combat.engine_thruster_puff_<n>` | a new attitude-thruster firing | the thruster |
| `ENGINE_COUGH_1..2` | `voidcraft:combat.engine_cough_<n>` | a damaged (impaired) engine burns, at random every 0.6 to 1.8 s | the damaged engine |
| `PHASER_FIRE` | `voidcraft:combat.phaser_fire` | a resolved phaser array fire attempt, hit or miss ([ADR-0071](decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md)) | the muzzle |

### The tractor beam's cues

Fifteen cues, rendered with the approved page's own sound code by `tools/tractor/render_sounds.py`, in place of the
three of ADR-0072. All of them carry 48 blocks. The five that hold are loops cut so that they end where they begin.

| Cue (`CombatCue`) | Played when |
|---|---|
| `TRACTOR_BOOT` | an emitter begins to open |
| `TRACTOR_CHARGE`, `TRACTOR_CHARGE_QUICK` | it begins to charge; the first is slowed or hurried so that it ends as the beam fires (`CombatAudio.tractorCharge`) |
| `TRACTOR_FIRE` | its beam leaves it |
| `TRACTOR_LATCH` | a beam lands on a hull (`CombatAudio.tractorEngage`) |
| `TRACTOR_HUM` (loop) | a beam holds: at most `TractorLoopController.MAX_LOOPS` (**4**), pitch 0.9 + 0.1 per strain band |
| `TRACTOR_PUSH`, `TRACTOR_REEL` (loops) | a beam pushes, or reels a hull in |
| `TRACTOR_STRAIN` | a beam passes half of what it can bear |
| `TRACTOR_SNAP`, `TRACTOR_RELEASE` | a beam breaks, or its crew lets go (`CombatAudio.tractorEnd`) |
| `TRACTOR_TRIP`, `TRACTOR_POWER_DOWN`, `TRACTOR_CLOSE` | an emitter overheats, loses its power, or folds shut |
| `TRACTOR_DOCK_CLAMP` | dock clamps close on a hull |
| `TRACTOR_SEEK`, `TRACTOR_LOCK` | a crew marks a hull for the beam, and it is locked on |
| `TRACTOR_HOT` | an emitter is close to tripping |
| `TRACTOR_ALARM` | after a snap |
| `TRACTOR_COUGH`, `TRACTOR_SURGE` | a held ship's engine catches, and pulls against the beam |
| `TRACTOR_LAMPS` | her lamps come back on |
| `TRACTOR_HUM_SECOND`, `TRACTOR_TOW` (loops) | a second beam holds the same hull, or a ship tows |

One limitation, recorded in ADR-0073 D3: a watcher who comes within range of a tow already in
progress hears the latch once, when the keep-alive first reaches it, because to that client the beam
is new.

*(Classic sound set only since the recorded set gave the spinal mount its own cue.)* Beam and spinal discharges
share `BEAM_DISCHARGE` and are told apart the way `WeaponKind` tells them
apart in the visual: the spinal mount plays the same sample at pitch 0.6 and full weight (a deep, long
cannon), the beam at pitch 1.1 and 0.7 weight (bright and quick). A guided round's launch is pitched
by its munition family (torpedo 0.9, missile 1.2); an unreadable family falls back to
`MunitionVisualStyle.DEFAULT_KIND`, exactly as the renderer does.

A `MISS` — a flight that ended on fuel, range, or self-destruct — is **silent**: the event does not say
whether the round detonated, and a sound must follow a committed outcome, not a guess.

### The transporter's cues

ADR-0152 Amendment 5 adds nine, synthesised by `scripts/render-transporter-sounds.py`. The pad cues play from
`TransportEffects` at a leg's source or destination, only at moments a `voidcraft:transporter_cycle` event reported
(materialize and complete need the server's COMMIT); the console's three play to its seat from
`TransportConsoleCues`. They are not counted in the budget total below.

| Cue (`CombatCue`) | Played when | Where | per tick | concurrent |
|---|---|---|---|---|
| `TRANSPORTER_CONSOLE_ACTIVATE` | a Transporter Operations console opens | the seat | 1 | 2 |
| `TRANSPORTER_TARGET_SELECT` | the view's source, destination or target changed | the seat | 1 | 2 |
| `TRANSPORTER_LOCK_ACQUIRED` | the view's stage became LOCKED | the seat | 1 | 2 |
| `TRANSPORTER_ENERGIZE` | START (sequence tick 0 to 5) | the source pad | 4 | 4 |
| `TRANSPORTER_DEMATERIALIZE` | sequence tick 16 | the source pad | 4 | 4 |
| `TRANSPORTER_TRANSFER` | COMMIT | the source pad | 4 | 4 |
| `TRANSPORTER_MATERIALIZE` | sequence tick 33, after COMMIT | the destination pad | 4 | 4 |
| `TRANSPORTER_COMPLETE` | sequence tick 50, after COMMIT | the destination pad | 4 | 4 |
| `TRANSPORTER_ABORT` | ABORT before COMMIT, or a cancel before ENERGIZE (the seat) | the source pad | 4 | 4 |

### The power cues

ADR-0016 Amendment 1 adds four, synthesised by `scripts/render-power-sounds.py` (numpy and ffmpeg's libvorbis;
`--verify` decodes the committed files and prints their length and level). They are mono files under
`sounds/power/`, with no third-party samples. The breaker cues are Vorbis quality 4 and the lock cues quality 2,
which kept the bank within its original 1.5 MiB budget. The server sends them as `voidcraft:ship_cue` kinds from
`PowerCueProjection`, only for a breaker or lock change the power systems committed. Each plays at the breaker's
block or at the Engineering console, through `ShipPoints`. The panel's own keys play nothing: a switch is heard
when the server has thrown it.

| Cue (`CombatCue`) | Played when | Where | Length | per tick | concurrent |
|---|---|---|---|---|---|
| `POWER_BREAKER_OPEN` | a breaker opened: by the crew, Auto or a trip | the breaker | 1.15 s | 4 | 8 |
| `POWER_BREAKER_CLOSE` | a breaker closed | the breaker | 1.30 s | 4 | 8 |
| `LIFE_SUPPORT_LOCK_ON` | the life support lock went on | up to four Engineering consoles | 2.50 s | 1 | 2 |
| `LIFE_SUPPORT_LOCK_OFF` | it was ordered off, or power returned and it released | up to four Engineering consoles | 2.20 s | 1 | 2 |

### The collision cues

Issue #684 (E2) adds twelve, synthesised by `scripts/render-collision-sounds.py` (`--only <names>`, `--verify`;
about 112 KiB at libvorbis quality 0). They play from `CollisionAudioClient`, which E1's `voidcraft:collision_event`
receiver hands every event to after its particles (and even with `-Dvoidcraft.collisionVfx=off`), so each follows a
**committed** slice; a rolled-back, refused or protected plan sends no event and so makes no sound. A breach hands off
to `DECOMPRESSION` rather than adding a second rush.

| Event (`CollisionCue.Kind`, band) | Cues (`CollisionSoundPlan`) |
|---|---|
| `STRUCTURAL_LOAD` | `STRUCTURAL_GROAN` |
| `GEAR_FAILURE` | `COLLISION_GEAR_FAILURE` |
| `CONTACT_CUE` | `COLLISION_BUMP` at half weight |
| `CRUSH` LIGHT | `COLLISION_BUMP`; against the ground `COLLISION_LANDING_THUD` instead |
| `CRUSH` MODERATE | `COLLISION_IMPACT_MODERATE` (+ the thud against the ground) |
| `CRUSH` HEAVY | `COLLISION_IMPACT_HEAVY` and `COLLISION_CRUSH` (+ the thud) |
| `CRUSH` SEVERE | `COLLISION_IMPACT_SEVERE` and `COLLISION_CRUSH` (+ the thud); aboard, `STRUCTURAL_GROAN` too |
| `SCRAPE` | `COLLISION_SCRAPE_START`, then the `COLLISION_SCRAPE_LOOP` grind, then `COLLISION_SCRAPE_END` |
| `SHIELD_CONTACT` | `COLLISION_SHIELD_CRACKLE` |
| `FIELD_ABSORB` | `COLLISION_FIELD_THRUM` |
| `BREACH` | `DECOMPRESSION` |

The struck cell's block bends the metal cues' pitch: glass 1.3, plating 1.0, armour (explosion resistance 20 or more)
0.8; energy cues keep 1.0. Where it is heard is the hull impact's convention (`CombatAudio.HullVantage`), not a second
one: outside the struck ship at the anchor through the air; aboard within 16 blocks at the anchor at 0.8 of the pitch
(structure-borne); aboard further off at the listener, at 0.75 of the pitch and 0.7 of the weight. Every play is
floored at the pitch its budget was sized for (0.6 for the collision cues). The wire's version 2 carries whether the
hull met the ground or a ship (`CollisionCue.Against`).

A positioned one-shot follows its local point until the sample ends or its hull leaves the client.
The existing aboard mix also applies in a sealed room. The client does not infer pressure from block state.
Gear failure and kinetic interception require their own authoritative event kinds (#665 and #672).

`CollisionVoiceGate` keeps one voice per episode for 8 ticks (a harder band of the same episode still sounds)
and up to four clusters a tick. It reserves the last slot for HEAVY or SEVERE. Muted and inaudible one-shots
spend no slots. Each layer also passes its own `CueRateLimiter` budget. At most two grinds play
(`CollisionScrapeLoops.MAX_LOOPS`), each stopped when no scrape event kept it alive for 20 ticks, after 200 ticks
whatever happens, when its ship leaves the client, or on disconnect, so a lost packet can never leave one playing.

The bridge shake (`CollisionShake`) is driven only by `voidcraft:crew_jolt` (`CrewJoltWire`), which the server sends a
player when D5 judged a crash reached them at a tier above none: the felt pulse after the dampers, 0.12 degrees per m/s
up to 4 degrees. Not damage, not distance, not the band: a pulse the dampers absorbed whole sends nothing. Reduced
motion turns it off and reduced shake keeps a quarter (as every camera effect), and the accessibility page's **Crash
shake** slider (0 is off) and **Collision volume** slider (`config/voidcraft-collision-client.json`) scale what is left.
The client logs its first 96 decisions on `voidcraft/collision` as `collision audio ...`, `collision scrape ...` and
`collision jolt ...` lines. Cue lists contain only plays admitted to the sound manager.
See the [client run and burst measurements](../verification/collision-audio/README.md).

## The recorded sound set

The owner listened to the synthesised cues and judged several of them wrong for what they represent: a sound has
to be good and also sound like the thing it is. At the owner's direction the flak, phaser, beam, spinal, Nullstar,
hull-impact and alert sounds are now layered from CC0 recordings by `scripts/render-recorded-sounds.py`
([`docs/audio-sources.md`](audio-sources.md) records every source). **Shield cues are deliberately unchanged**: the
owner is still choosing their sound.

| Cue (`CombatCue`) | Played when | Where | What changed |
|---|---|---|---|
| `FLAK_FIRE_*`, `FLAK_BURST_*` (six) | as before (Issue #716) | as before | new samples from gun and cannon recordings |
| `PHASER_FIRE`, `BEAM_DISCHARGE` | as before | the muzzle | new samples; the beam is now one file |
| `SPINAL_DISCHARGE` | a resolved spinal-mount fire attempt | the muzzle | new cue; it was the beam sample at pitch 0.6 |
| `NULLSTAR_LAUNCH` | a committed Nullstar `LAUNCH` projectile event. `CombatAudio.discharge` also maps a Nullstar fire packet to it, but the server sends none today (`WeaponSystem` hands a Nullstar to its launcher before any fire notification); if one is ever added, the two would need deduplicating | the launch point | new cue; it borrowed `TORPEDO_LAUNCH` |
| `NULLSTAR_DETONATION` | a `voidcraft:nullstar_detonate` packet; weight 0.6, 0.8 or 1.0 by warhead class | the detonation | new cue; it played two vanilla sounds. **Its reach changed:** the vanilla sounds carried 96, 192 or 384 blocks by class; the cue carries 256 for every class and is not played past that, so a capital detonation is heard less far and a light one further |
| `NULLSTAR_WAVE` | a wave-progress packet that reports blocks broken, at most one every ten ticks | the first sampled cell | new cue; it played a vanilla explosion |
| `HULL_IMPACT_LIGHT`, `HULL_IMPACT_HEAVY` | a `voidcraft:hull_impact` packet the effect store kept; heavy from intensity 96 of 255 | the centre of the struck cell, where the burst is drawn, through the ship's transform | new cues; hull impacts were silent |
| `ALERT_CAUTION`, `ALERT_WARNING`, `ALERT_CRITICAL` | `AlertCueTracker` raises Issue #161's cue for the ship the viewer is aboard | with the viewer: listener-relative, no attenuation, on the master category (`CombatAudioClient.playToViewer`), so a moving ship does not leave it behind | new cues: the samples Issue #168 owed. Volume is `AlertCue.baseVolume()` |

`ShipAlertClientState` now has two sinks raised on the same edge: Lumen's words (`setCueSink`) and the sound
(`setSoundSink`).

### Use old sounds

The Voidcraft menu's Accessibility page has a **Use old sounds** switch (`SoundSet`, kept by `SoundSetHolder` in
`config/voidcraft-sound-set.txt`). In the classic set:

- the nine replaced samples (the eight weapon samples and the explosion) play their old files, kept under `sounds/classic/` and declared in `sounds.json` as
  `classic.<the cue's own key>`. Those events are not in the sound-event registry: they are only ever played
  locally, so a client-side event for the key is enough and the server's registry is unchanged;
- a spinal mount is the beam sample at pitch 0.6 and a Nullstar launch is the torpedo launch, as before;
- a Nullstar detonation and wave play the vanilla sounds they played before;
- hull impacts, alerts and everything in "The rest of the ship" below are silent, as they were, and the three
  loop mixers hold no loops.

A classic sample is shorter than the recorded one that replaced it, and the limiter counts a voice as sounding
for its profile's duration, so the classic set keeps the durations its samples shipped with
(`CombatCueProfile.oneShot(cue, set)`): turning the switch on restores the old voice budgets as well as the old
files. `ClientAssetCompletenessTest` holds a classic entry to everything it holds a cue's own entry to, against
the classic profile, and requires its files to be under `sounds/classic/`.

The classic files are still the output of `scripts/render-combat-sounds.py` (beam, phaser) and
`scripts/render-flak-sounds.py` (flak). Both scripts write into `sounds/combat/` under the old names, so a re-run
of either must be followed by moving those files into `sounds/classic/`; left where they land they would overwrite
recorded samples or fail the gate as unreferenced. For the same reason `render-combat-sounds.py --verify` no longer
describes the committed `beam_discharge` and `phaser_fire`: it looks for the old names in `sounds/combat/`.

### Budgets of the recorded set

| Cue | per tick | concurrent | duration budget (ticks) | audible (blocks) |
|---|---|---|---|---|
| `FLAK_FIRE_LIGHT` / `STANDARD` / `CAPITAL` | 3 / 2 / 2 | 6 / 5 / 3 | 14 / 23 / 45 | 48 / 64 / 96 |
| `FLAK_BURST_LIGHT` / `STANDARD` / `CAPITAL` | 3 / 2 / 2 | 6 / 5 / 4 | 16 / 25 / 43 | 64 / 80 / 112 |
| `BEAM_DISCHARGE` | 2 | 4 | 15 (classic 17) | 48 |
| `SPINAL_DISCHARGE` | 1 | 2 | 50 | 96 |
| `NULLSTAR_LAUNCH` | 1 | 2 | 60 | 96 |
| `NULLSTAR_DETONATION` | 1 | 2 | 120 | 256 |
| `NULLSTAR_WAVE` | 1 | 2 | 25 | 128 |
| `HULL_IMPACT_LIGHT` / `HEAVY` | 2 / 2 | 4 / 3 | 10 / 20 | 32 / 64 |
| `ALERT_CAUTION` / `WARNING` / `CRITICAL` | 1 | 1 | 24 / 28 / 40 | 16 |

These are the recorded set's durations; the classic set's are the ones in the older tables on this page. The
longer recorded flak samples mean a voice is counted as sounding for longer, so in the recorded set the same
concurrent caps refuse sooner under sustained fire. The first seventeen recorded cues raised the cap from
448 KiB to 768 KiB. The twenty-eight in "The rest of the ship" raised it to 1536 KiB. See [Assets](#assets)
for the current limits.

### What has and has not been judged

The owner listened to previews of this set in a browser and asked for it to be implemented. Those previews were
stereo with more room on them; the game files are mono and shorter. **Nobody has heard the game files in a running
game**, and the build environment has no sound device. The sources were chosen and mixed by file name and by
measurement. The owner's in-game listening is the acceptance, and the "use old sounds" switch is the way back.

### The rest of the ship

The second half of the recorded set gives a sound to things that had none. Each follows something the client
already holds from the server; where that needed a new signal it is named.

| Cue (`CombatCue`) | Played when | Where |
|---|---|---|
| `TURRET_TRAVERSE_LIGHT` / `STANDARD` / `CAPITAL` (loops) | a flak turret the server reports tracking a target is turning; volume and pitch follow its turn rate against its class's fastest traverse (`FlakTurretClientState.forEachTurret`, `TurretSounds`). An idle mount's scan is decoration and is silent | the mount |
| `TURRET_LOCK` | that mount comes to rest after at least six ticks of turning; pitched by class | the mount |
| `WEAPON_CHARGE`, `WEAPON_CHARGE_CAPITAL` | the capacitor charge the server reports for a flak turret begins to rise after falling below 30%. One shot leaves a powered turret at 50% or more and it refills in a few ticks, so this is heard after a Barrage or on a ship short of power, not after every shot | the mount |
| `WEAPON_READY` | that charge reaches full after having been drained | the mount |
| `WEAPON_VENT` | a standard or capital flak shot, or a spinal mount's resolved fire attempt | the mount, the muzzle |
| `PHASER_FIRE_LIGHT`, `PHASER_FIRE_CAPITAL`, `BEAM_DISCHARGE_CAPITAL` | a resolved fire attempt by a mount of that class. The fire packet carries no class, so the client reads it from the mount block it holds at the shot's origin (`WeaponFireClientNetworking.gradeOfMount`); a mount it cannot find sounds as standard | the muzzle |
| `NULLSTAR_FLIGHT` (loop) | a Nullstar projectile track is live | the warhead, each tick |
| `EXPLOSION` | as before (a committed `IMPACT` or `INTERCEPT`) | the event point; new sample |
| `HULL_PENETRATION` | a hull impact of intensity 200 of 255 or more, heard from outside the struck ship | the struck cell |
| `INTERNAL_EXPLOSION` | a heavy hull impact on the ship the viewer is aboard, within 16 blocks | the struck cell |
| `INTERNAL_EXPLOSION_MUFFLED` | the same, further off aboard | with the viewer |
| `STRUCTURAL_GROAN` | a hull impact of intensity 200 or more on the ship the viewer is aboard | with the viewer |
| `DECOMPRESSION` | a `voidcraft:decompression_state` report lists a connection to vacuum the client had not been told of (`DecompressionCues`); weight from its severity. **That report goes only to a player seated at a console with the Damage Control domain**, as its venting visuals do, so only they hear it | the opening's cell |
| `REACTOR_HUM`, `MACHINERY_LOOP`, `VENT_LOOP`, `CONSOLE_LOOP` (loops) | a reactor core, life-support unit, gravity generator, power generator, atmosphere vent or console block has had a display tick near the viewer in the last 1,200 ticks, is still that block, and is within its range (`ShipAmbience`, `AmbientSources`) | the block |
| `SYSTEM_STARTUP`, `SYSTEM_SHUTDOWN` | a reactor core's `heat` block state was seen to rise from 0, or fall to 0, between two display ticks, at most once in 200 ticks a core | the core |
| `DOOR_OPEN`, `DOOR_CLOSE` | the server's door projection changed a pressure or blast door's `OPEN` state (**new signal**, `voidcraft:ship_cue`) | the door |
| `AIRLOCK_PUMP` | an airlock controller's committed phase becomes `EQUALISING`, read when its own component event says it changed: the start of a cycle and the turn-round to the other side (**new signal**, `voidcraft:ship_cue`) | the controller |
| `CONSOLE_OPEN` | a Voidcraft `...ConsoleScreen` opens (not on a resize) | with the viewer |

**Inside and outside.** A hull impact is the first sound that depends on where the viewer is
(`CombatAudio.HullVantage`): outside the struck ship it is heard through the air as before; aboard her and close it
is a blast; aboard her and further off it arrives as low end through the structure, at the viewer and not at a
point. "Aboard" is the same test the shield shake uses (`ShieldImpactClientState.aboard`).

**`voidcraft:ship_cue`** (`ShipCuePacket`, 13 bytes) says what the server committed at a block and where, never
which sound: the client plans it through `CombatAudio`, its limits and the viewer's settings. It goes to the players
tracking the block's chunk. `AtmosphereDoorStateProjection` is its one sender.

**Loops.** `LoopMixer` is the engine loop's method (first `ThrusterLoopController`'s, now `EngineSoundController`'s) made reusable: a fixed cap per group (six machines,
four turret motors, two Nullstars), nearest audible sources first, a bounded step a tick, and a stop only after a
tick of silence. `ShipSoundscapeClient` owns the three mixers. The whole system adds at most **12 loops** to the
47 voices counted above, and one-shot budgets for the new cues are in `CombatCueProfile`.

**Where a sound on a ship is heard from.** A block on a ship is stored in shipyard cells. `ShipPoints` converts a
block or a ship-local point through the ship's render transform, and every new positional sound uses it. Doing so
found that **the flak cannon's firing report had never been audible from a ship-mounted cannon**: it was played at
the mount's shipyard coordinates, which are out of everyone's earshot. It now sounds at the mount. (The flak camera
kick measures its distance the same way and is not changed here.)

**The machine sightings** come from the game's client display tick, which Valkyrien Skies also runs over ship
blocks (ADR-0085). How often it returns to one block depends on distance and on the hull: every few seconds for a
machine within 16 blocks on a small or level ship, and by the sampling arithmetic (not measured) up to about twenty
seconds beyond 16 blocks or inside a capital hull flown off-axis. A sighting therefore stands for a minute. The
consequences: a hum can take that long to begin after the viewer arrives; it stops at once when the viewer leaves
its range or the block is no longer that machine; and reactor start and stop are heard when the next display tick
sees the heat band has crossed zero, which can lag the event by the same interval.

**When more machines are in range than the six loops**, the ones the viewer is deepest inside the range of sound,
so a reactor ten blocks off outranks a console six blocks off, and a loop outside the first six winds down when one
of the first six is waiting.

**The classic set and the flak report.** The position fix above is not part of the sound set: with "use old
sounds" on, a ship-mounted flak cannon's old report is now audible too, where before it was silent by accident.

### What is still not there

- **A charge-up before a spinal mount fires.** The simulation has none: a mount's capacitor refills after a shot
  and the shot is instant. The preview's charge-then-discharge is therefore a discharge and a vent.
- **Turret motors, charge and ready for mounts other than flak.** Only the flak cannon has an animated mount and a
  reported charge on the client. Beam turrets, phaser arrays and launchers have neither.
- **The length of a held beam.** A beam's fire attempt is one instant, so its sound is under a second.
- **A sound for a door or airlock in the classic set**, or any of this section: the classic set is what existed
  before, and none of it did.
- Lock acquired and lost cues (Issue #163's trigger) are still owed.

### Not shipped

*(As Issue #168 left it. Since then the point-defense presentation channel exists, and the per-severity alert cues
are shipped by the recorded set above. The lock cues are still owed.)*

Issue #168 lists eleven cues in priority order, says to "stop where quality runs out", and says of its
dependencies that it "can start on the six that already have call sites and pick up the rest as they
land". Three cues are not shipped. For the point-defense burst the *trigger* is still defined by an
issue that is open — which is what that issue says of itself ("define the cue here, let the combat
audio pass supply the sample"); for the lock cues (#163) and the per-severity alert cues (#161) the
trigger has since been defined and only the sample is outstanding. Registering a cue with no caller would be the placeholder registry `AGENTS.md`
prohibits, so each joins `CombatCue` in the change that gives it a call site.

| Cue | Owner | Why not shipped |
|---|---|---|
| Point-defense burst | #156 | The engagement outcome (`PointDefenseEngagementOutcome`) is returned to the server tick and never broadcast; point defense notifies the projectile effect hook only on a hit, as the `INTERCEPT` event, which already plays `EXPLOSION`. A burst of point-defense *fire* has no wire signal until #156 adds its presentation channel. |
| Target lock acquired / lost | #163 (trigger defined), #168 (sample) | **The trigger now exists; the sample does not, and #168 still owes it.** Issue #163 defined what "acquired" and "lost" mean and raises them as `LockCue.LOCK_ACQUIRED` / `LOCK_LOST` through a `LockCueSink` ([`docs/target-lock-ui.md`](target-lock-ui.md#the-audio-hook)). Neither is a `CombatCue` yet, because a `CombatCue` needs a registered sound event, a subtitle, and a real `.ogg`, and the asset gate fails until all three exist. To ship them: add the two `CombatCue` members and their samples per [Adding a cue](#adding-a-cue), then call `ScienceClientState.setLockCueSink` with a sink that plays them through `CombatAudio`, so the volume goes through `AccessibilityConfig.scaleVolume` like every other cue. Issue #182 resolved the one caveat this pass flagged: the server now reports a deliberate release (a crew clearing or switching a designation) with its own cause, `UNDESIGNATED`, and `LockCue.LOCK_LOST` is no longer raised for it, so an alarm bound to it fires only for a real loss. |
| Critical warning (per-severity alert) | #161 (trigger defined), #168 (sample) | **The trigger now exists; the samples do not.** Issue #161 added the ship alert stream ([`docs/ship-alerts.md`](ship-alerts.md), [ADR-0056](decisions/0056-ship-alerts-aggregation-relevance-and-combat-hud.md)) and defines one cue per severity as `AlertCue` (`CAUTION_CHIME` → `voidcraft:alert.caution`, `WARNING_TONE` → `alert.warning`, `CRITICAL_KLAXON` → `alert.critical`), raised on the edge by `AlertCueTracker` through an `AlertCueSink`, as `LockCue` is. None is a `CombatCue` yet, for the same reason the lock cues are not: a registered cue needs a real, captioned `.ogg`. To ship them, add the samples per [Adding a cue](#adding-a-cue) and call `ShipAlertClientState.setCueSink` with a sink that plays through `CombatAudio`, so the volume goes through `AccessibilityConfig.scaleVolume`. |

The shield *recovery* cue the issue also mentions has no recovery event to bind to either (#151).

## Rules every cue follows

- **Only committed outcomes.** Each cue is planned from a value the server already committed: a
  resolved fire attempt, a shield severity, an accepted guided-weapon event, an authoritative plume
  set. `CombatAudio` has no method for a trajectory snapshot or a prediction. A payload the presentation
  refuses (an unknown event kind, a non-finite position) makes no sound either:
  `ProjectileClientState.acceptEvent` returns whether it stored the moment and the sound follows that.
- **One volume path.** Every cue's volume goes through `AccessibilityConfig.scaleVolume`, which is also
  how the shield cue's severity volume is damped. A viewer at volume 0 gets no play at all rather than
  a zero-volume sound the engine would still schedule.
- **Authoritative positions.** Sounds play at world positions computed from the packet through the
  same ship transform the visuals use, so distance and direction are right.
- **Audible range.** How far a cue is heard is its sample's `attenuation_distance` in `sounds.json`, not
  the `SoundEvent`'s range: the engine reaches `max(volume, 1) * attenuation_distance` and every cue
  plays at volume 1 or less. Left unset, every cue would carry vanilla's 16 blocks, which a fight
  between ships tens of blocks long outruns. `CombatCueProfile.audibleBlocks` is the one table
  (beam 48, shield impact 32, shield collapse / launch / strike 64, explosion 96, engine 48; tractor
  latch and hum 48, tractor break 64) and the
  completeness gate fails when `sounds.json` disagrees. The client also drops a play whose source is
  past that range *before* it spends any budget. **These distances are design tunables that nobody
  has heard.**
- **`voidcraft-client` names no Minecraft type** for the mapping: `CombatAudio`, `CombatCueProfile`,
  `CueRateLimiter`, `EngineSort`, `EngineSoundController` and `TractorLoopController` are pure and unit-tested with
  no game running.
  Registration is `voidcraft-adapter-fabric`'s `CombatSounds` (both sides, so the sound-event registry
  agrees); playback and the engine loops' sound instances live in `voidcraft-adapter-fabric-client`.

## Budgets

`CueRateLimiter` spends a per-cue budget from `CombatCueProfile`: a per-tick cap and a cap on voices
still sounding. Budgets are **per cue, never shared**, so a saturated cue cannot silence a shield
collapse. A refused play is dropped, not queued — a delayed sound is a lie about when something
happened. Only *audible* plays count against a budget (see above), so a fleet's worth of distant
collapses cannot take a viewer's own. There is deliberately no priority class: when a budget is full
it is full of the same cue already sounding at the viewer, where one more voice would be masked, and a
torpedo that hits during a point-defense barrage and is refused its `EXPLOSION` is still heard as its
`PROJECTILE_IMPACT`, which has a separate budget.

| Cue | per tick | concurrent | duration budget (ticks, at its lowest pitch) |
|---|---|---|---|
| `BEAM_DISCHARGE` | 2 | 4 | 17 |
| `BEAM_IMPACT` | 2 | 4 | 8 |
| `SHIELD_IMPACT` | 2 | 3 | 14 |
| `SHIELD_COLLAPSE` | 1 | 2 | 36 |
| `TORPEDO_LAUNCH` | 2 | 3 | 32 |
| `PROJECTILE_IMPACT` | 2 | 3 | 12 |
| `EXPLOSION` | 1 | 3 | 48 |
| `PHASER_FIRE` | 3 | 5 | 14 |
| `TRACTOR_BOOT` / `_CHARGE` / `_CHARGE_QUICK` / `_FIRE` / `_LATCH` | 1 | 2 | 68 / 145 / 33 / 49 / 45 |
| `TRACTOR_SNAP` / `_TRIP` / `_POWER_DOWN` / `_CLOSE` / `_RELEASE` | 1 | 2 | 61 / 73 / 81 / 41 / 61 |
| `TRACTOR_STRAIN`, `TRACTOR_DOCK_CLAMP` | 1 | 1 | 69, 61 |

The worst case for the cues in this table is therefore the sum of the concurrent column, **49 one-shots**,
plus at most `EngineSoundController.MAX_LOOPS` (**12**, [ADR-0189](decisions/0189-engine-sounds-by-sort.md); it
was six engine loops before) engine loops and `TractorLoopController.MAX_LOOPS` (**4**) tractor hums: **65
voices**, however hard the server is pushing. The engine one-shots' own budgets are in `CombatCueProfile`. The Issue #168 cues alone were 22
one-shots and 28 voices. `CueRateLimiterTest.sustainedFireHoldsConcurrencyAtTheBudget` exercises it:
sixty plays per tick of every one-shot at once for 400 ticks, and the peak is held at the budget
(the eight Issue #168 cues measured 168 000 plays demanded, 575 admitted, and a peak of
**22 concurrent one-shots**; the test sums the budget from the table, so the phaser and tractor rows
are in it). Read that for what it is: a **synthetic flood** of every cue, not point-defense
fire (that cue is not shipped), and the peak equals the budget because the limiter enforces the budget
— it shows the limiter's bookkeeping is right and how hard it refuses, not an independently observed
sound count. The ceiling is in client ticks, so a lagging client can briefly overlap by about a voice.

The duration column is only true if it is at least as long as the file plays.
`ClientAssetCompletenessTest` reads each `.ogg`'s real length from the Ogg framing and fails when a
file outruns its profile, so this table cannot quietly drift from the assets.

### The engine sounds

[ADR-0189](decisions/0189-engine-sounds-by-sort.md) replaced the one loop a ship had. `EngineSoundController` is
given, each client tick, every engine the authoritative plume set says burns: its sort (`EngineSort`, from its block
by the rule `EngineLook.of` draws its fire with, by the actuator class while the block is unknown), its thrust,
whether it is impaired, and where it is. From that alone, never from velocity or a key:

- **Up to four loops a ship**, one for each sort that burns (thruster, maneuvering, main, lift), each at the
  thrust-weighted middle of its own engines. A sort's burn is its engines combined as independent sources
  (`1 - prod(1 - thrust)`), so a bank of twelve is one sound. Loudness and pitch (about 0.85 at idle to 1.12 at
  full) follow that burn eased and slewed (at most 3.0 a second). A loop starts at 0.04 and is stopped only once it
  has wound below 0.02. All ships together hold at most **12** loops, the loudest at the ear first (burn times the
  sort's volume times the distance falloff); one displaced winds down, and the louder one starts in the slot that
  frees, so the cap is never exceeded.
- **Ignite** when a sort goes from no engine to burning on a ship, **surge** when a main bank's burn jumps by 0.25 or
  more within 0.2 s and it did not light in the last 0.5 s, **cut** when a sort goes out. Volume follows the burn.
  The same ship and sort never plays the same one again within 0.4 s, and an engine off for under 0.15 s neither
  cuts nor ignites.
- **Attitude thrusters** puff for each new firing, at most once every three ticks a ship and never the same sample
  twice in a row; their hiss loop starts only once they have burned for longer than half a second.
- **A damaged engine** that burns coughs at random every 0.6 to 1.8 s, one cough going at a time a ship.
- **Arrivals are not ignitions.** A ship first heard within 1.25 s of joining, a dimension change, a resume from
  pause or the listener moving more than 64 m in a tick, one that was hidden (ADR-0148) or could not be placed, and
  one whose publication origin was replaced start their loops with no ignite and no puff. A hidden or vanished ship
  goes quiet without a cut. The plume interest radius (192 m) is twice the furthest an engine is heard, so a ship
  that first enters interest does so out of earshot.
- **A pause cuts nothing.** On resume every loop runs on as it was until its ship is heard burning again, or for 3 s
  at most; one not heard by then winds down with no cut.
- Main and lift engines are heard to **96 m**, maneuvering engines, thrusters, puffs and coughs to **48 m**.

`EngineSoundClient` (the Fabric client) only reads the plume store, names each engine's block, places it, and
applies the answers: a loop through `ThrusterLoopSoundInstance` on the Blocks category, a one-shot through
`CombatAudioClient.onShip` so it follows the ship and spends its cue's budget. The sound instance is a puppet with
no decisions of its own. The sound engine can drop a loop without telling the instance — a resource reload or
`F3+S` clears its channel maps without calling `stop()`, and it discards a loop when the Blocks slider is at zero
or skips a play at zero master volume — so each tick `EngineSoundClient` asks the engine
(`SoundManager.isActive`) and plays the same instance again if it is gone, which is a retry each tick while audio
stays off.

The sixteen files are under `sounds/engine/`, rendered by `scripts/render-engine-sounds.py` (synthesised, no
third-party samples; `--verify` prints each file's length, level and, for a loop, how it joins).

## Assets

`ClientAssetCompletenessTest` keeps the recorded and classic `CombatCue` samples together under their
unchanged **4480 KiB** cap. The AX-07 has a separate **160 KiB** cap for its 20 mono Ogg Vorbis files
under `sounds/ax07/`. They total **157,432 bytes**. Neither set can borrow space from the other.

`PersonalCombatRegistrations` registers charge, fire, impact, switch and cool for each of the four AX-07 modes.
`AxEffects` plays them at unit pitch. The asset check verifies each `ax07.<mode>.<cue>` entry in `sounds.json`
names exactly `voidcraft:ax07/<mode>_<cue>` and checks each sound lasts at most 2.5 seconds.
`./gradlew registryTest` compares the AX-07 events in the live Minecraft registry with the JSON keys in both
directions.

The `CombatCue` assets live under `modules/voidcraft-client/src/main/resources/assets/voidcraft/`:

- `sounds.json` — one entry per cue, keyed by the event path (`combat.beam_discharge`), each with a
  `subtitle` (lang key `subtitles.voidcraft.combat.*`, so every cue is captioned) and its samples, each
  an object carrying `name` and `attenuation_distance` (the cue's audible range);
- `sounds/combat/*.ogg` — **mono, 44.1 kHz Ogg Vorbis.** Mono is required: Minecraft attenuates and
  pans only mono samples in 3D. Three high-rate cues have two variants so sustained fire does not
  machine-gun.

Total added: **111 690 bytes** of samples (109 KiB) and 1 372 bytes of `sounds.json`. The tractor's
fifteen add about 365 KiB. The gate caps the samples; its comment says what raised it and when.

### Provenance

There was no human sound designer for this pass. The samples are **synthesised by
`scripts/render-combat-sounds.py`** (numpy, encoded with ffmpeg's libvorbis; `--verify` re-checks
the committed files). The script's docstring documents every recipe. The encoded bytes are
reproducible on a given machine because the script rewrites the Ogg stream serial and page checksums
to constants; the underlying FFT results could differ in the last bit on another machine.

**Not verified in a running game:** the engine sounds' client half (`EngineSoundClient` and its sound
instance, which need a live sound engine) and the weapon, shield and projectile receivers' playback
calls have not been exercised in a live engagement; their logic is covered by the pure tests above and
the loop's sound-engine behaviour was checked against the 1.20.1 bytecode, not by running it.

**The owner has since listened to these in the game** and judged some of them, the shield cues in particular,
to sound like electronic noise rather than what they represent; that judgement is what started the recorded set.
The rest of this paragraph is the state of Issue #168's own pass. Their durations, spectra, levels, mono-ness, and the loop's seam were
measured, and the cues are spectrally distinct from each other by measurement. Whether they *sound*
good is a human judgement this environment cannot make — it has no sound card, so
`scripts/client-smoke.sh` runs with the sound engine disabled. The issue asks for a clip with audio of
a full engagement to judge quality from; that clip has not been made and is the outstanding manual
check. Swapping a sample for a better one is a file replacement: keep it mono and inside its
`maxDurationTicks`, and the gate will tell you if it is not.

## Adding a cue

1. Add the member to `CombatCue` (`eventPath` starts `combat.`; `looping` only for a sustained loop).
2. Add its `CombatCueProfile.oneShot` row (volume, lowest pitch, duration budget in ticks, per-tick and
   concurrent caps) — or, for a loop, its own controller.
3. Add its `sounds.json` entry, its `subtitles.voidcraft.combat.*` lang key, and its `.ogg` files.
4. Add the planner method to `CombatAudio` (or the wire mapping, as `ProjectileEventAudio` does) and
   its call site in a receiver that plays only in response to a committed outcome.
5. `./gradlew test` — `ClientAssetCompletenessTest` fails until steps 2 and 3 are complete.
