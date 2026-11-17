# Flak Cannon weapon family: design and implementation plan

Owner request: "VOIDCRAFT PRIME — FULL FLAK CANNON IMPLEMENTATION" (2026-11-16). Implementation issue: #716.
Base: `develop` at `5ea030090`. Target: `develop`. The PR is not merged by the implementer.

## 1. What a flak cannon is here

An unguided, graded (LIGHT / STANDARD / CAPITAL) turreted cannon that fires a physical, server-authoritative
shell. The shell flies straight along the committed firing direction and bursts on the first of:

1. **Contact**: it meets a holding shield face, a hull cell or a loaded world block (the existing swept fuse).
2. **Proximity**: a foreign hull cell lies within the class's proximity radius of the shell (bounded search,
   only when a ship's bounds are near the shell).
3. **Timed / range fuse**: the shell has flown its *fuse distance*. The fuse distance is set at fire time by
   the server: the range to the firing seat's designated target's lead point when there is one, otherwise
   the class's maximum range. `FuseKind.TIMED` stops being an enum-only value: flak is its first real user.

A burst is one authoritative event. It resolves a **bounded multi-target blast**: up to
`FlakTuning.MAX_BURST_TARGETS` ships whose bounds meet the burst sphere are considered; for each, the nearest
solid cell inside the burst radius (a bounded cube search, at most (2r+1)^3 samples, r <= 5) is the anchor of
one `DamageKind.BLAST` `DamageRequest` submitted to the existing `DamageEngine` with the burst point as the
approach origin, so shields, polarization, armour, crew and protection rules decide the outcome exactly as
they do for a torpedo. Nothing else applies damage.

**Energy accounting (explicit decision).** A burst never multiplies its budget. Each target gets a weight
`w = 1 - 0.6 * d / r` (d = distance to its anchor, so a direct hit has w = 1 and the rim 0.4). Shares are
`E * w_i / max(1, sum w)`. One target at the centre receives the whole shell energy; three targets in the
cloud share it. The total submitted is always <= the shell's energy, which is the energy the capacitor paid.

**No duplicate damage.** One shell produces exactly one burst (the shell is removed from the registry before
any request is submitted), each ship at most one request per burst, each request carries the shell's cause
reference, and fragment visuals are client-side presentation only.

## 2. Architecture (where it fits)

| Concern | Existing system | Flak change |
|---|---|---|
| Family identity | `WeaponKind` (wire ordinal) | append `FLAK` |
| Round identity | `MunitionKind` (wire ordinal) | append `FLAK` |
| Mount balance | `WeaponTuning.forKind(kind, grade)` | `lightFlak / flakDefaults / capitalFlak` |
| Shell balance | `ProjectileTuning` | `flak(grade, fuseMetres)` + `flakGrade(tuning)` probe (as Nullstar) |
| Flak-only constants | new `FlakTuning` (model) | radius, proximity, fragments, barrage, falloff |
| Component type | `WeaponTypes` / `WeaponExtensionCodec` / `WeaponDiscoveryRules` | `weapon/flak_mount`, `flak_cannon[_light/_capital]` |
| Fire command | `WeaponSystem.requestFire` (station pipeline) | flak branch, Barrage as a mode of the same command |
| Shell spawn | `ProjectileRegistry` via a `FlakLaunch` (as `NullstarLaunch`) | muzzle = barrel tip, world velocity = full muzzle speed, no ship velocity inheritance |
| Fuse + burst | `ProjectileSystem.tryDetonate` | flak path: proximity + timed fuse, `FlakBurst` resolver |
| Damage | `DamageEngine` | unchanged; flak submits ordinary BLAST requests |
| Presentation events | `ProjectileEffectHook` / `ProjectileBroadcast` | new `FlakBurstEvent` + `FlakBurstPacket` (seeded) |
| Shield/hull feedback | shield impact broadcast, hull spark budgets | unchanged authority; flak-styled pepper/sparks driven by the committed impacts |
| Audio | `CombatCue` registry, `CombatAudio`, `sounds.json` | `FLAK_FIRE_*`, `FLAK_BURST_*`, `FLAK_PASS` cues |
| Graphics budgets | `GraphicsSettingsHolder` | flak fragment/aftermath budgets per preset |
| Loadouts | `EndeavourHull`, `EndeavourTwoHull.capitalTable` | light cannon on the Endeavour; capital twin through the refit table |

Valkyrien Skies stays behind the existing ports (`ShipLocatorPort`, `ShipStatePort`, `ShipBlockPort`); flak adds
no VS call.

## 3. Class tuning (starting values, balanced against existing weapons)

| | Light | Standard | Capital |
|---|---|---|---|
| Fire interval | 20 t (1 s) | 40 t (2 s) | 60 t (3 s) |
| Shell energy (EU) | 150 | 300 | 600 |
| Burst radius (cells) | 2 | 3 | 5 |
| Max range (m) | 150 | 200 | 300 |
| Proximity radius (cells) | 1.5 | 2 | 3 |
| Muzzle speed (m/tick) | 12 | 10 | 8 |
| Visual fragments (Medium) | 6 | 10 | 18 |
| Durability | 60 HP | 100 HP | 250 HP (ComponentGrade) |
| Arc half-angle | 70 deg | 60 deg | 55 deg |
| Turret slew (visual) | 360 deg/s | 180 deg/s | 70 deg/s |

Capital **Barrage** = three real shells over 8 ticks (0 / 4 / 8) with deterministic +-1.2 deg offsets and fuse
distances `d-6, d, d+6`. It pays 3x shot energy (the capacitor holds three capital shots), 4x heat, and
sets a 2.5x cooldown. Refusals are the normal ones (power, heat, cooldown, arc, interlock, permissions).

## 4. Stages (one commit series, one PR)

1. Investigation, this document, implementation issue, branch.
2. Mechanics: kinds, tunings, fire, shell creation, fuses, bounded burst, unit tests.
3. Blocks, assets, discovery, Endeavour LIGHT + Endeavour 2 CAPITAL, power/arc tests.
4. Turret block entity + renderer: tracking, elevation, idle servo, charge glow, recoil per class.
5. VFX: muzzle flash, shell body + tracer, layered starburst, sub-bursts, shock ring, aftermath.
6. Shield pepper, hull sparks, audio, camera kick, tactical integration, Barrage control.
7. Quality presets/LOD, live-combat scenario, dedicated-server + real-client evidence, ADR, docs.

## 5. Stage 4: the animated turret (as built)

- **Block and block entity.** `FlakCannonBlock` extends `WeaponMountBlock` (now non-final with a protected
  constructor), so every rule that reads a weapon mount (orientation meaning, discovery, arc) still applies.
  It adds a `FlakCannonBlockEntity` that holds, saves and syncs nothing. The block model is now only the fixed
  base and traverse ring. The item models keep the full static turret so inventory icons are unchanged.
- **Server, presentation only** (`bootstrap/weapon/FlakTurretPresentation`):
  - `voidcraft:flak_shot` is sent from the same `FlakShotEvent` the shell was registered from (via
    `HookFanout`). It carries the VS ship id, the mount's shipyard cell, the class, the Barrage index and the
    shell's heading turned into the ship's frame. Interest is the weapon-fire radius (192 m).
  - `voidcraft:flak_turret` is each ship's turret lay toward its guiding lock (the same lock the fuse is cut
    from), a tracking flag and the capacitor as a byte. It is checked every 4 server ticks, sent only on change
    (quantised to 1/64 and 1/255) or every 40 ticks, capped at 32 turrets, over a 128 m interest radius.
- **Client** (`FlakTurretClientState`, `FlakCannonRenderer`, `voidcraft-client` `FlakTurretMotion`):
  - Per-class servo traverse and elevation rates (light 12/10, standard 8/7, capital 5/4 °/tick).
  - Elevation is clamped to `90° − arc tolerance` (20°, 30° and 35°).
  - Per-turret seeded idle scan, which holds still under reduced motion.
  - Class recoil (2, 2.75 and 3.75 px; the capital housing also rocks). A Barrage shell recoils its own
    barrel, and single shots walk across the barrels.
  - Muzzle heat glow fades over 30 ticks. The capacitor glow strips turn amber while tracking.
  - A shot packet snaps the turret onto the shell's real heading, so recoil and aim agree with the server.
- **Moving and rotating ships.** Every direction on the wire is ship-local and VS draws a ship's block
  entities in the ship's own frame, so a laid turret stays on target however the hull moves or turns.
- **No nested-viewscreen duplicates.** State is advanced only on `END_CLIENT_TICK`, and rendering is a
  pure read with the partial tick. A viewscreen's nested pass draws the same turret pose again and never
  advances or creates a second one (tested).
- **Evidence.** `verification/issue-716-flak-cannon/capture.sh` photographs the three classes in a real client.
  It injects turret state into the same client table the packets fill.

## 6. Stage 5: the cinematic effects (as built)

**Who draws what.** A flak shell has its own look, so the generic projectile path stands aside for
`MunitionKind.FLAK`. `ProjectileRenderer` skips the body, `ProjectileClientState` suppresses the generic
launch flash and IMPACT/MISS impact effects, and exhaust trail points are not laid for it. Everything else
comes from four pieces:

- `voidcraft-client` `FlakBurstPlan` (pure, unit tested). A burst plan seeded by the shell's visual id,
  so every client draws the same burst. It holds the core flash, the fireball lumps, the 3D fragment
  starburst (primary and secondary fragments), micro-bursts, shock rings, debris chips, embers and haze
  puffs, with their timing curves.
- `FlakShellLook` (pure). Per-class values for the shell body, the tracer, the muzzle flash and the
  muzzle smoke.
- adapter `FlakFxState`/`FlakFxRenderer`. The bounded burst, shell and muzzle tables are advanced on
  END_CLIENT_TICK. Drawing happens on `AFTER_TRANSLUCENT`, as a pure read, in three batches: blended haze
  (plus a fire-coloured fireball body by day), untextured debris and shell bodies, and the additive glow.
- `FlakCannonRenderer.muzzle`. A flash at each barrel tip, drawn in the ship frame with the turret so it
  stays on the barrel on a moving hull. It has crossed flame planes with a hot core, a glow disc and a
  star disc, angled petals, side jets on a capital's brake, and a smoke puff. A world-space bloom and
  star are added at the launch point.

**Server side.** The server still decides everything. The `flak_shot` packet now carries the shell id,
so a client knows the shell's class. A new `voidcraft:flak_burst` packet (shell id, point, grade,
trigger, ship hits) goes out from `FlakTurretPresentation.onFlakBurst` to players within 320 m.

**Class identity.**

| Class | Core | Expansion | Life | Lumps | Fragments | Micro | Rings | Embers | Haze | Palette |
|---|---|---|---|---|---|---|---|---|---|---|
| Light | 2 t | 6 t | 34 t | 5 | 28 | 1 | 1 | 12 | 3 | pale gold |
| Standard | 3 t | 9 t | 50 t | 8 | 44 | 3 | 1 | 20 | 5 | orange |
| Capital | 4 t | 13 t | 80 t | 12 | 72 | 6 | 2 | 34 | 8 | deep red-orange |

The drawn scale is the burst radius times 1.6, 1.35 and 1.2. The smallest class is enlarged the most so
that it still reads at range.

**Quality and LOD.**

- Quality follows the preset's `impactSequences` (8/16/24), mapped to LOW/MEDIUM/HIGH. That sets the
  share of fragments and embers (0.35/0.65/1.0) and the most bursts alive at once (8/16/24). LOW also
  drops the debris chips and keeps at most one micro-burst.
- Distance LOD is applied at draw time:
  - NEAR (< 48 m) draws everything.
  - MID (< 160 m) strides fragments and lumps.
  - FAR draws no micro-bursts or embers and fewer puffs, and gives a minimum visible size of 0.03 m
    per metre of distance, plus a hot pip.
- Flash reduction scales the flashes to 0.45. Motion reduction stills the embers.

**Defects found in real client screenshots and fixed.**

1. Vanilla `position_tex_color` discards fragments below 0.1 alpha. That turned every soft glow and
   haze puff into a hard-edged disc, the "grape cluster". The effects now use their own core shaders,
   `voidcraft:flak_fx` (blended) and `flak_fx_add` (additive), which cut only fully clear texels. They
   fall back to vanilla if a driver refuses them.
2. A long, wide stripe ran from the turret along the whole flight. It was the generic exhaust trail,
   whose points were being laid for flak shells too. Flak now draws only its own short tracer.
3. `RenderType.eyes` adds texture colour and ignores alpha. The block-entity flash now uses a
   premultiplied copy of the atlas (`flak_fx_add.png`), puts the fade into the colour, and draws both
   windings, because the render type culls back faces.
4. The haze was fire-tinted under the flash. It is now smoke-grey and gathers after the core. The ring
   is thinner and fainter.
5. By day, additive light saturated to flat white. The glow is held back against a bright sky, and a
   blended fire-coloured body is drawn instead.

**Evidence.** `verification/issue-716-flak-cannon/capture-bursts.sh` runs the real client under xvfb
and takes 28 screenshots:

- each class close at t1, t4, t10 and t24;
- each class at 110 m and at 230 m;
- the capital class at LOW quality;
- each class by day;
- the muzzle flash and the tracer for each class.

The screenshots are in `/workspace/flak-evidence/stage5-*.png`, with contact sheets in `stage5-sheet-*`.
The textures are generated by `scripts/render-flak-fx-texture.py`.

## 7. Stage 6: impacts, audio, camera and tactical (as built)

**Committed impacts only.** `FlakImpactPresentation` (bootstrap) is a `DamageOutcomeObserver`, a
`ShieldFailureEffectHook` and a `ProjectileEffectHook`. It remembers each flak shell's class and seed from its
`FlakShotEvent`. A committed outcome whose cause is a flak shell is matched to the same tick's `ShieldImpactEvent`
(same ship, same face, within 2 ticks) for its server anchor, and sent once a tick as `voidcraft:flak_impact`:

- a shield hit (`absorbed > 0`) at the anchor, with the face's cap and half extents and the bubble colour;
- a hull hit (`residual > 0` or integrity changed) at the request's impact point, with the direction back along
  the fragments. It is heavy armour when `armorSpent > 0 && armorSpent >= toughnessSpent`, light plating
  otherwise.

The intensity is the hit's share of a full shell of its class. A refused request, or a cause no flak shell
fired, sends nothing. The ship-local point is sent as doubles: it lives in the shipyard, millions of blocks out,
where a float steps by metres (found in the first real-client capture). Every store is bounded.

**Shield pepper.** `FlakImpactPlan.shield` scatters 4/6/9 flashes (scaled by quality and strength) over the struck
face's tangent plane, with the first flash at the anchor on the hit's tick, and the rest 1 to 3/4/6 ticks later.
Each later flash arcs to its nearest earlier one (every other one for LOW or reduced flash).
`ShieldImpactEffects.acceptPepper` turns each flash into the shield renderer's own `ShieldBubbleSpec` IMPACT and
`ShieldRippleSpec`, so the lattice lights in local patches through the existing ripple renderer. The pepper is
bounded at 24, sits beside the face's own impact effect, and never evicts it. `FlakFxRenderer` draws the flash
stars and the jagged arcs, re-read every frame from the ship's transform so they ride the ship.

**Hull impacts.** `FlakImpactPlan.hull` gives:

- heavy armour: hard white sparks skidding low along the plate, long blue-white ricochets, and a few dark chips;
- light plating: a warm cone of orange sparks out of the hole, more and browner chips, and smoke.

Sparks and chips fall under gravity and slow with drag. Past 160 m only the flash is drawn.

**Audio.** Seven new cues, appended to `CombatCue`: `FLAK_FIRE_LIGHT/STANDARD/CAPITAL`, `FLAK_FLIGHT` and
`FLAK_BURST_LIGHT/STANDARD/CAPITAL`. They are synthesised by `scripts/render-flak-sounds.py` (original, mono
Vorbis, about 58 KiB) and each has a subtitle.

- Fire plays on the shot packet, with a per-shell pitch of 0.92 to 1.08.
- The burst plays on the burst packet. The guided-round impact and explosion are skipped for a flak shell, and
  the generic launch is silent for flak.
- The flight whistle plays once at a shell's closest pass within 14 m of the listener (`FlakFlyby`). An outgoing
  shell never closes on the listener, so it is never heard.
- Voice limits are per cue in `CombatCueProfile`: 3/2/2 per tick and 6/5/3 concurrent for fire, fewer for
  flight. Reach is 48 to 112 blocks by class.
- The asset budget was raised from 384 KiB to 448 KiB for the seven cues.

**Camera.** `FlakCameraKick` (pure) kicks the view on a nearby muzzle and shakes it on a nearby burst or hit,
both scaled by class and distance, and harder when the hit is on the viewer's own ship. Kick is capped at 2.5°
and shake at 3°. Reduced motion gives none of it; reduced shake gives a quarter. It is applied at
`GameRenderer.bobHurt` TAIL, so it moves the world view and never the HUD.

**Tactical.**

- A flak mount's weapons row reads "flak" and its class glyph, beside its status (ready, cycling with seconds,
  charging, unpowered, overheated), its capacitor and feed, and its heat.
- Fire results now settle for flak. The ledger publishes LAUNCHED from the shot and settles from the burst's
  committed outcome: shield hit, hull hit, world block, or expired.
- **BARRAGE** (button 50, beside the windows key) is its own command, `voidcraft:weapon.request_barrage`. It
  goes through the same station bus and permission check as Fire, to `WeaponSystem.requestFlakBarrage`, for
  every capital flak cannon only. It is disabled with a reason when none is ready. Fire All and Engage All fire a
  flak cannon's single shot, never a Barrage, at the designation or a tracked contact its arc holds: a cannon is in
  no bank (a beam-bank or face-bank fire never launches a shell), so `WeaponBankIndex.flakMountsOf` names it for
  Fire All and Engage All presses it by its own mount slot. Its mount-list key fires it the same way.

**Evidence.** `verification/issue-716-flak-cannon/capture-impacts.sh` runs the real client under xvfb on the
sandbox Endeavour. It hands the exact `flak_impact` payload the server builds to the client's real receiver:
shield anchors come from the shipped `ShieldImpactSurface`, and hull points from the outer faces of real hull
blocks. It takes 34 screenshots:

- shield, heavy hull and light hull for each class, at three ages each;
- a capital close-up;
- a capital hit on the dorsal face;
- the same capital hit with reduced flash;
- one shield hit and both hull kinds by day.

They are in `/workspace/flak-evidence/stage6-*.png`, with contact sheets in `stage6-sheet-*`. Live
server-driven hits from the guns themselves are Stage 7's combat scenario.
