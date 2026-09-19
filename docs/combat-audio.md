# Combat audio

Issue #168 gives combat its own Voidcraft sounds. This page records what is shipped, what is not and
why, the rules every cue follows, the budgets that keep rapid fire from becoming a wall of samples,
and how to add a cue. The code names the same rules where they are enforced.

## The cues

Eight cues are shipped, each one registered `voidcraft:` sound event, listed in
`dev.voidcraft.model.audio.CombatCue`. Each plays from a packet describing a **committed** outcome,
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
| `THRUSTER_LOOP` | `voidcraft:combat.thruster_loop` | a ship's authoritative exhaust is non-empty | the centre of the burn |

Beam and spinal discharges share `BEAM_DISCHARGE` and are told apart the way `WeaponKind` tells them
apart in the visual: the spinal mount plays the same sample at pitch 0.6 and full weight (a deep, long
cannon), the beam at pitch 1.1 and 0.7 weight (bright and quick). A guided round's launch is pitched
by its munition family (torpedo 0.9, missile 1.2); an unreadable family falls back to
`MunitionVisualStyle.DEFAULT_KIND`, exactly as the renderer does.

A `MISS` — a flight that ended on fuel, range, or self-destruct — is **silent**: the event does not say
whether the round detonated, and a sound must follow a committed outcome, not a guess.

### Not shipped

Issue #168 lists eleven cues in priority order and says to stop where the work runs out of a real
signal. Three have no committed client-side signal to bind to yet, and registering a cue with no
caller would be the placeholder registry `AGENTS.md` prohibits. Each joins `CombatCue` in the change
that gives it a call site.

| Cue | Why not shipped |
|---|---|
| Point-defense burst | Point defense commits outcomes in the domain (`PointDefenseEngagementOutcome`) but nothing broadcasts them to clients: the only visible trace is the `INTERCEPT` guided-weapon event, which already plays `EXPLOSION`. A burst of PD *fire* needs its own presentation channel first. |
| Target lock acquired / lost | Lock state reaches a client only inside a console's science report (`LockProjection`, polled while a screen is open). There is no committed lock-change event to sound, and diffing polled reports would be client inference, not a committed outcome. The target-lock UI issue defines that event. |
| Critical warning (per-severity alert) | The bridge alert level reaches a client only as console-menu data (`BridgeAlertProjection`). There is no ship-wide alert push to bind an audible alarm to. The alert-system issue defines it. |

The shield *recovery* cue the issue also mentions has no recovery event to bind to either.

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
- **`voidcraft-client` names no Minecraft type** for the mapping: `CombatAudio`, `CombatCueProfile`,
  `CueRateLimiter`, and `ThrusterLoopController` are pure and unit-tested with no game running.
  Registration is `voidcraft-adapter-fabric`'s `CombatSounds` (both sides, so the sound-event registry
  agrees); playback and the engine loop's sound instance live in `voidcraft-adapter-fabric-client`.

## Budgets

`CueRateLimiter` spends a per-cue budget from `CombatCueProfile`: a per-tick cap and a cap on voices
still sounding. Budgets are **per cue, never shared**, so a saturated cue cannot silence a shield
collapse. A refused play is dropped, not queued — a delayed sound is a lie about when something
happened.

| Cue | per tick | concurrent | duration budget (ticks, at its lowest pitch) |
|---|---|---|---|
| `BEAM_DISCHARGE` | 2 | 4 | 17 |
| `BEAM_IMPACT` | 2 | 4 | 8 |
| `SHIELD_IMPACT` | 2 | 3 | 14 |
| `SHIELD_COLLAPSE` | 1 | 2 | 36 |
| `TORPEDO_LAUNCH` | 2 | 3 | 32 |
| `PROJECTILE_IMPACT` | 2 | 3 | 12 |
| `EXPLOSION` | 1 | 3 | 48 |

The worst case is therefore the sum of the concurrent column, **22 one-shots**, plus at most
`ThrusterLoopController.MAX_LOOPS` (**6**) engine loops: **28 voices**, however hard the server is
pushing. `CueRateLimiterTest.sustainedFireHoldsConcurrencyAtTheBudget` measures it: sixty plays per
tick of every one-shot at once for 400 ticks demands 168 000 plays, admits 575, and peaks at
**22 concurrent one-shots** (equal to the budget).

The duration column is only true if it is at least as long as the file plays.
`ClientAssetCompletenessTest` reads each `.ogg`'s real length from the Ogg framing and fails when a
file outruns its profile, so this table cannot quietly drift from the assets.

### The engine loop

`ThrusterLoopController` is the one stateful sound. Each client tick it is given one **level per ship**
(`levelOf` combines a hull's plumes as independent light sources), so twelve actuators are one loop.
It starts a loop at level 0.04, stops winding one down below 0.02 (separate thresholds, so a level on
the edge does not flap), slews the followed level by at most 0.15 per tick so a step to full thrust
fades in rather than clicking in, and cuts a loop only on the update *after* it reached silence.
Volume and pitch follow the followed level; the viewer's volume setting scales it. The sound instance
(`ThrusterLoopSoundInstance`) is a puppet with no decisions of its own, and a loop the sound engine
ended itself (a resource reload, `F3+S`) is started again rather than left as a silent ghost.

## Assets

Everything lives under `modules/voidcraft-client/src/main/resources/assets/voidcraft/`, the same
directory as every other client asset:

- `sounds.json` — one entry per cue, keyed by the event path (`combat.beam_discharge`), each with a
  `subtitle` (lang key `subtitles.voidcraft.combat.*`, so every cue is captioned) and its samples;
- `sounds/combat/*.ogg` — **mono, 44.1 kHz Ogg Vorbis.** Mono is required: Minecraft attenuates and
  pans only mono samples in 3D. Three high-rate cues have two variants so sustained fire does not
  machine-gun.

Total added: **111 690 bytes** of samples (109 KiB) and 1 372 bytes of `sounds.json`. The gate caps
the samples at 256 KiB.

### Provenance

There was no human sound designer for this pass. The samples are **synthesised by
`scripts/render-combat-sounds.py`** (numpy, encoded with ffmpeg's libvorbis; `--verify` re-checks
the committed files). The script's docstring documents every recipe. The encoded bytes are
reproducible on a given machine because the script rewrites the Ogg stream serial and page checksums
to constants; the underlying FFT results could differ in the last bit on another machine.

**Nobody has listened to them.** Their durations, spectra, levels, mono-ness, and the loop's seam were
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
