# ADR-0149: Handheld phasers, personal combat and unified energy-weapon damage

- **Status:** **Proposed**, 2026-11-03, for the owner's review in the pull request that implements it.
- **Decision date:** 2026-11-03
- **Owner's requirements (2026-11-03):**
  - a phaser pistol and a phaser rifle with 3D models, first- and third-person animation, layered beam effects,
    original sounds, adjustable settings, rechargeable cells and capacitors, and heat;
  - a physical armory rack that stores and charges them from the ship's own power;
  - handheld fire that meets ships through the existing shield, polarization, breach-field, block and component rules;
  - ship-mounted energy weapons that harm the players and mobs on their real line of fire;
  - **every mode physical, stun included:** a stun beam meets shields, hull fields, blocks and bodies like any shot,
    and whether it damages a material is that material's own resistance, never a special case;
  - the rifle's maximum reconsidered against Minecraft PvP balance;
  - the animation approach kept open until compatibility and look are verified.
- **Amends:**
  - [ADR-0064](0064-generalized-shield-damage-boundary.md) and [ADR-0148](0148-hull-polarization-breach-fields-and-cloaking.md)
    D3: `EnergyAccount` gains `personnelAbsorbed`, so `residual = armour + toughness + leftover + stopped +
    personnel`; a hull field skips a ray fired from inside one of her rooms (D5).
  - [ADR-0067](0067-fire-result-channel.md): `FireOutcome.HIT_PERSONNEL` (appended; earlier ordinals unchanged) for a
    ship's shot stopped by the bodies on its line.
- **Keeps:** every ship weapon's energy, cycle, heat and reach (`WeaponTuning`), every material profile, the damage
  queue's persisted schema, and every shot that meets no body resolving exactly as before.

## Context

A ship's beam walked hulls, shield fields and world blocks (`WeaponSystem.resolveFire`) and never asked about
entities: a capital array fired through a player standing on a hull and left them untouched, and a beam that broke
into a hull walked through the crew in its rooms (`DamagePipeline`'s ray walk skips air cells). There were no personal
weapons. The units were already one: a mount's capacitor gains one unit a watt-tick served
(`WeaponPowerHeatMath.chargeTick`) and that unit is the `DamageRequest`'s energy.

## Decision

### D1. One unit, one ledger

A handheld shot carries **energy units (EU)**, the unit a ship mount's shot carries. Watts remain a rate and EU a
quantity: a charger converts watt-ticks to EU at a stated efficiency (D7), and nothing converts the other way.
Every interception keeps the ledger exact: `incoming = shield + field + residual`, and `residual = armour + toughness +
leftover + stopped + personnel`.

### D2. A body is a penetrable interceptor

A living body on a shot's line stops at most what it can: for a lethal shot, the least energy that kills it through
its own armour, protection, Resistance and absorption (computed with vanilla's public `CombatRules` and
`EnchantmentHelper`, never with the entity's own armour methods, which wear armour); for a stun shot, what is left of
its stun threshold. What it does not stop goes on, in path order (`BodyInterception`). A pistol shot stops in the
first person it meets; a light phaser array kills an exposed crewman and still strikes the hull behind him.

Bodies are met in two places, with no double count:

- **Outside a hull** (`WeaponSystem.resolveFire`, `PersonalWeaponSystem`): bodies whose entry precedes whatever stops
  the shot (a field, a hull cell, a block) take their share before it does.
- **Inside a hull it breaks into** (`DamageEngine`, `DamagePipeline`): bodies sampled at resolve time along the walk,
  past the struck cell's first half metre, take their share between the cells, in path order; the engine strikes them
  only after the plan commits.

Health lost is `EU × HP_PER_EU` before armour, through the `voidcraft:phaser` or `voidcraft:ship_beam` damage type
(armour applies, no difficulty scaling), with the hurt cooldown reset so a second discharge is not swallowed.

### D3. Who may be struck

A spectator, a creative or invulnerable player, an invulnerable entity and a marker armour stand are not bodies. A
player struck by a player is struck only when `ServerPlayer.canHarmPlayer` allows it (the server's PvP setting, team
friendly fire). A player struck by a ship with nobody at the trigger (automation) is struck only when the server allows
PvP. In a Fleet Battle a side cannot harm its own crew. **A body that may not be struck is passed**, so a protected
player cannot be used as a shield. Handheld provenance names the person and **no source ship**, so a boarder is judged
by the claims and the match as a person, not as the ship they stand in.

### D4. Handheld fire

The client sends intent only (which key, and its view rotation). The server re-reads the weapon from the holder's own
stack, advances it, pays for the shot (`PersonalEnergyMath.fire`) and queues it; the aim is used only within 30° of the
rotation the server already holds. In P7, beside the ship weapons and before the damage queue resolves,
`PersonalWeaponSystem` meets the first charged shield face, ship cell, world block and the bodies before them, by the
sweeps a ship's beam uses. What reaches a ship is an ordinary `DamageRequest` (ray, primary, origin at the shooter's
eye, a fixed personal frequency no player can tune). A shot fired from inside her bubble bypasses her shield by the
existing origin rule, and from inside one of her rooms bypasses her hull fields (D5). Terrain is decided as a ship
beam's is: one shot defeats a fresh block of its material or stops, after the world's own protection.

**Stun is physical.** It is resolved exactly as above with its own energy (pistol 4, rifle 8); a shield absorbs it,
polarization and a breach field are drained by it, glass breaks under it and hull plate does not. Only a living body
treats its energy as a dose. Its cause reference (`personal:stun:...`) carries that through a deferred resolve and a
restart without a new field in the persisted damage schema.

### D5. Hull fields are outside only, for rays too

`HullFieldSystem.planImpact` already let a blast in one of her rooms pass her exterior layers. A ray whose origin lies
in her enclosed air now does the same: a crewman's shot at the inside of a one-plate wall meets the plate, not the
polarization drawn on its outside (ADR-0148 Amendment 1).

### D6. Tuning

| | Cell | Capacitor | Cell to capacitor | Cooling | Trip / recover |
|---|---|---|---|---|---|
| Pistol | 120 EU | 24 EU | 2 EU/s | 1 a tick | 80 / 30 |
| Rifle | 300 EU | 60 EU | 5 EU/s | 1 a tick | 100 / 40 |

| Setting | EU | HP before armour | Cycle | Heat | Range |
|---|---|---|---|---|---|
| Pistol stun | 4 (dose) | 0 | 10 t | 4 | 32 m |
| Pistol low / standard / maximum | 3 / 6 / 12 | 1.8 / 3.6 / 7.2 | 8 / 8 / 12 t | 4 / 8 / 18 | 48 m |
| Rifle stun | 8 (dose) | 0 | 14 t | 6 | 48 m |
| Rifle low / standard / maximum | 8 / 15 / 22 | 4.8 / 9.0 / 13.2 | 12 / 14 / 24 t | 6 / 12 / 30 | 96 m |
| Rifle cutting | 18 a pulse | 10.8 | 10 t | 16 | 4 m |

`HP_PER_EU` is **0.6**. Against vanilla 1.20.1 (a netherite sword is 8 HP every 0.625 s, 12.8 a second): the pistol's
standard shot sustains 9 HP/s, its maximum 12; the rifle's standard 12.9 and its maximum 11, all only for the few shots
the capacitor holds, then at the cell's recharge rate (2 or 5 EU a second). The rifle's maximum (22 EU, not the 30
suggested) is two shots on an unarmoured player, survives full iron at 8.8 HP and full diamond at 4.4; 30 EU would
one-shot an iron-armoured player and one-shot every `ship_system` cell (destroy cost 28), where 22 takes two. Ship fire
stays lethal: a light array's 120 EU is 72 HP before armour.

Against materials, by `PenetrationMath` and nothing else: hull plate (armour class 12) stops every pistol setting and
the rifle's standard; the rifle's maximum removes 2 of its 12 integrity a shot, the cutting beam 1 a pulse (a cell in
about six seconds); capital hull plate (20), belt armour (40) and capital armour (64) stop every handheld setting.
Glass, interior trim and wood fall to any setting, stun included, because their armour class is 0.

### D7. The armory rack

`voidcraft:phaser_armory` is a ship component (`voidcraft:armory/rack`) like a computer core. In P3 each operational
rack asks for 1 W a slot holding a weapon or cell that is not full and reserves it on the ship's network as a LOW
priority transient load (it sheds first); in P6 what the allocator actually served is stored at **0.5 EU a watt-tick**
(1 W charges 10 EU a second). A rack on no ship, or one the network does not serve, charges nothing and keeps what it
holds. Its six slots take only phasers and cells; contents are saved with the chunk and drawn on its face.

### D8. Presentation

Beams are drawn by the same layered geometry a ship's beam uses (`WeaponTracerGeometry`), smaller, per setting: stun
cyan, low and standard gold, maximum red-orange round a white core, cutting a short orange torch. The far end is the
server's; the near end follows the shooter's muzzle each frame. Impacts follow the server's answer (body, shield, hull,
terrain with the struck block's own particles). Fourteen original synthesised cues
(`scripts/render-personal-weapon-sounds.py`) go through the same rate limiter and accessibility volume as the ship
cues. Shots fired aboard a hidden ship are not sent to anyone she is hidden from.

**Models.** The pistol and rifle are hard-surface meshes modelled in Blender by `scripts/blender/build_phasers.py`
(bevelled extruded profiles, 24-sided round parts, boolean vents and grooves), with a 1024x1024 texture baked from
each material's colour, ambient occlusion and edge wear. They ship as `models/mesh/*.vmesh` with two levels of detail
and are drawn by `PhaserMeshRenderer` through Fabric's built-in item renderer: the full mesh (about 19,000 and 30,000
triangles) only in the holder's own first-person view, the reduced one (about 6,000 and 9,000) everywhere else, and
the emissive parts at full brightness. The baked textures live in `textures/phaser/`, outside the block atlas. The
cells and the rack stay block models from `scripts/render-personal-weapons.py`.

**Animation.** Native: `HumanoidModel` and `ItemInHandRenderer` posed procedurally (`PersonalWeaponPose`, pure and
tested) from clocks the client already has (vanilla's use action for aiming, the shots it was told of, the holder's
movement), with no network traffic of its own. This is the first implementation, not a closed choice: whether a
keyframe library would look better is decided only after a real-client comparison on every supported renderer.

## Consequences

- A capital beam is now lethal to an exposed player in its path, and to crew in a room it breaks into.
- A boarder with a rifle can cut a one-plate bulkhead in seconds and kill a console in two shots; armour stops them.
- A player who may not be harmed (PvP off, a team mate, an ally) is invisible to every beam, as everyone was before.
- Many Voidcraft blocks without a material profile (`blast_door`, `pressure_door`, `bulkhead_plating`, `viewport`,
  consoles, chairs, life support) take the default structural profile (destroy cost 15), which every handheld setting
  above standard can defeat. Not changed here; owner question 1.

## Open questions for the owner

1. Give doors, bulkheads, viewports and interior trim real material profiles? (It changes ship weapons against them
   too, and the torpedo-cascade evidence.)
2. Should handheld fire break ordinary terrain (as ship beams do), or only ships?
3. Should automation fire harm players on a server with PvP off? (Today: no.)
4. A shot fired out of a camouflaged or cloaked ship: should it expose her as a mount's shot exposes a camouflaged
   ship? (Today: hidden with her, and it does not decloak her.)
5. Keep the native animation, or compare a keyframe library?

## Amendment 1 (review fixes, before the first live run)

Two independent code reviews of the first merge found the following; each is now as stated here.

- **Bodies only where the shot is.** The in-hull walk asks for bodies only between the cell a shot entered and the
  last cell it visited, bounded by the hull's own extent, and never at the entry face itself (a crew member flush
  against the inside of a wall the shot has not yet crossed is behind it). A body's capacity is reduced by what
  earlier shots of the same tick already drew from it, so one body cannot stop the full energy of every shot that
  tick.
- **Interior origin.** `HullFieldSystem.planImpact` takes the shot's ship-local origin; a ray that starts inside the
  field (a handheld fired aboard) passes no hull field, as D5 already said for explosions.
- **Vanilla shields.** `voidcraft:phaser` and `voidcraft:ship_beam` are in `minecraft:bypasses_shield`: a held
  vanilla shield is wood, and the energy it would have taken is already decided by the body's capacity.
- **Adventure mode and protected blocks.** A handheld shot breaks a world block only when its shooter could build
  there (`mayBuild`, `blockActionRestricted`); otherwise the block stops the shot unharmed.
- **The ship beam's damage source** names the gunner as the causing entity and no direct entity, so there is no
  knockback toward a bridge hundreds of metres away.
- **PvP off.** Any shot whose shooter is not an online player (a ship's automation, a shooter who logged off while a
  shot was in flight, the developer probe) harms no player on a server without PvP.
- **Faults are contained.** A shot that throws while resolving is counted (`PersonalWeaponSystem.failures()`) and
  skipped; the rest of the tick's shots resolve.
- **A queued shot travels only its remaining range** after entering a hull.
- **Aiming and firing.** Vanilla drains attack presses while an item is in use, so a player aiming a phaser could not
  fire; the client takes those presses as trigger pulls first. Seated at a station, the phaser's keys and trigger do
  nothing; the chair owns them.
- **Crafting a cell makes energy.** A freshly crafted cell is full. That is intended: the cell's recipe (redstone and
  copper) is its charge, the rack is how a crew recharges, and a cell holds 120 or 300 EU against a phaser array's
  thousands.
- **Known residual: concave bays.** A shot that leaves a hull through a concave bay and re-enters the same hull is
  walked as one entry, so a body standing in the open bay between the two faces may be missed. It errs toward missing
  a body, never toward counting one twice.

## Amendment 2 (how the weapon is held, where the beam starts, the scope and the holographic sight)

The owner's first playtest with a second player (2026-11-04) found the weapons held wrongly and the beam leaving from
beside the weapon. The causes, and what replaced them:

- **Held backwards (third person).** Every other player's phaser hung off one hand by the item model's
  `thirdperson_*` display transform, `rotation [-90, 0, 0]`. The mesh's barrel runs along -z with its top +y; in
  vanilla's third-person hand frame that turn pointed the barrel back along the arm, upside down, so the holder
  appeared to grip the barrel. The arms were posed separately (`PersonalWeaponPose.thirdPerson`, fixed angles), so
  neither hand was on a grip either. Now `PhaserHold` (pure, `voidcraft-client`) places the weapon from the look and
  solves each arm onto its grip: the firing hand on the pistol grip, the other on the rifle's foregrip (or cupping an
  aimed pistol's grip), by `ModelPart`'s own rotation order run backwards. A rifle is held in a bladed stance, the
  torso turned 0.5 rad, left shoulder forward: two rigid twelve-pixel arms cannot otherwise reach two grips eight
  pixels apart along a forward barrel. The torso follows 0.8 of the head's turn. The low ready is the same hold pitched
  down about the shoulders (29 degrees for the rifle, 49 for the pistol, more at a sprint), so raising it to aim is
  one continuous motion and the muzzle never points at the holder's feet or off to the side. An arm is stretched
  along itself only when the grip falls outside its hand box, at most 1.3 times and within 1.15 across +-45 degrees
  of pitch and +-40 of yaw (`PhaserHoldTest`). `ItemInHandLayerPersonalMixin` draws the main-hand phaser of every
  humanoid with that placement; a non-humanoid model and an off-hand phaser keep the item transform, now corrected
  to `rotation [90, 0, 0]` with the grip translated into the fist.
- **First person.** The same placement in view space: hip, aimed (the pistol's rear sight under the crosshair, the
  rifle's eyepiece on the view axis) and the motion layer (`PersonalWeaponPose.firstPerson`: bob, sway, sprint,
  recoil, draw, vent, cell swap) about the grip. The arms are the player model's own arm and sleeve parts drawn onto
  the grips (`PlayerRenderer.renderHand` was the previous path; it re-ran the third-person pose on the arm and turned
  it). The weapon is drawn directly, not through the first-person display transform.
- **The beam left from beside the weapon.** `muzzleOf` guessed a point beside the eye with fixed offsets that matched
  no drawn weapon. It is now the mesh's emitter through the hold: in third person through the entity renderer's own
  transform (position, body yaw, `scale(-1, -1, 1)`, the player's 0.9375, the model's offset); in first person through
  the hand pass's sway and then onto the world point that lands on the same pixel at the same depth
  (`PersonalSight.handToWorld`), because the hand pass draws at a fixed 70 degrees while the world uses the player's
  field of view and the scope's zoom.
- **Scope and zoom.** The rifle, raised past 82 % of its aim, is looked through: the weapon is not drawn and a scope
  (dark field, lit lens edge, reticle, mil dots) replaces the crosshair. It magnifies 2x, 4x or 8x (default 4x;
  the mouse wheel steps it while scoped), eased over about a tenth of a second, with the mouse slowed by the same
  factor. An aimed pistol magnifies 1.25x. The magnification is applied in `GameRenderer.getFov`'s world call, before
  `PlayerViewFov` records it, so every overlay projects with it.
- **Holographic sight.** While either weapon is aimed: corner brackets on living things in sight within 64 m (pistol)
  or 160 m (rifle), red for monsters, amber for players, cyan otherwise, with name, distance and health; the one under
  the reticle marked TGT; a compass tape; a rangefinder; the setting, capacitor and heat. A body is marked only when a
  ray through the client's own world reaches its eyes or middle, so it shows nothing a player could not see; never an
  invisible body or a spectator. It is switched from the settings screen (Sneak + Use), whose new Optics row also
  steps the scope; both are this player's preference in `config/voidcraft-phaser-optics.properties`. Client only:
  nothing reaches the server.

`verification/phaser-handling/capture.sh` is the real-client check (see its README): the holder's own view and the
holder seen from outside by the same `PlayerRenderer` that draws every other player. `friend-view.sh` is the
two-client check: a dedicated server, a shooter and a second player who photographs and films them.

**The rifle's carry** (owner request, after the first merge). On the move the rifle swings into a carry about its grip:
the muzzle turns to the holder's left (`PhaserHold.CARRY_YAW`, 0.85 rad at the full carry), and at a sprint it also
comes up across the chest and cants (port arms). `PhaserHold.carry` is 0 standing or aimed, rises with the walk (0.8
of it at a full walk) and reaches 1 at a sprint, so it eases in with the holder's own speed and the sprint blend and is
gone the moment they aim. The bladed stance relaxes by up to 60% as the carry deepens, which keeps both hands on their
grips (`PhaserHoldTest`); first person turns and cants the same way. A pistol is not carried.

An independent review of this amendment found seven defects, fixed before it was finished:

- The holographic sight ranged the blocks of a ship hidden from the viewer (cloaked or camouflaged ships stay in the
  client's world for collision) and marked her crew. It now drops a hit on a hidden ship and a hidden body by
  `VsShipHide`, the renderer's own rule, and shows CONTACT for a name its team hides from name tags.
- A left-handed hold was drawn under a negative scale, which turned the first-person arms inside out and broke the
  mesh's normals. It is now mirrored in the maths (`Vec.mirrored`, `Rot.mirrored` = S R S, still a rotation).
- The one-entity hold cache survived a holder lying down. It is cleared at the start of every pose.
- Only players are posed, and only upright: lying down, swimming, crawling, gliding and a riptide spin keep vanilla's
  held item and the beam starts from the eye. A zombie's or an illager's model rewrites its arms after the hold
  would be applied, so mobs keep the (corrected) item transform. Riding uses the mount's body yaw as the renderer
  does.
- The scope's wheel stepped once per scroll event; it now sums fractions into whole steps as vanilla's hotbar does.
- The first-person beam origin assumed a 70-degree hand pass; the hand pass's own field of view (narrower under water)
  is now recorded from `GameRenderer.getFov` and used.

## Amendment 3 (terrain the guns can break)

The owner reported that the guns no longer broke blocks. A live probe (every handheld setting against nine blocks, in
a survival world) found the rules working as written and the materials wrong: ordinary terrain had no rows, so dirt,
grass, logs and concrete fell to the structural default (cost 15), harder than stone (12). No pistol setting could
break dirt; only the rifle's standard and up could. `ProductionMaterialCatalog` now gives terrain its own materials:
soil, sand, gravel and snow 2, leaves 1, netherrack 4, logs 5, and concrete, terracotta, sandstone and the stone
variants stone's 12. So any shot breaks soft ground, a pistol's standard breaks wood, and a pistol's maximum or a
rifle's standard breaks stone; obsidian (24) and the capital armours still stand every handheld setting. This answers
open question 2 (handheld fire breaks ordinary terrain). Ship beams already defeated all of these; protection is
unchanged (spawn protection for non-operators on a server, Adventure mode, the world border).
`ProductionMaterialCatalogTest.ordinaryTerrainFallsToTheHandheldSettingsTheOwnerExpects` pins the table.

## Amendment 4 (how the weapon moves)

The owner reported that the AX-07 was not smooth, that the other guns moved in jerks, and that a holder seen from
outside looked wild. The poses of Amendment 2 were right and are kept. What moved a weapon between them was not:

- First person read the walk and the turn once a tick, so the weapon was animated at 20 frames a second whatever the
  frame rate. The AX-07's own springs were joined by straight lines between ticks, and its sway read a turn that is
  always zero for the local player.
- A shot restarted the recoil from rest, partway through a tick, so each shot put the weapon somewhere else at once.
- Aim, sprint and the thermal trip were ramps or switches. Seen from outside, the weapon bobbed about three times as
  fast as the legs, and other players' weapons were never raised, only there.
- Vanilla's hand bob and camera lag were added on top of the weapon's own.
- The AX-07's rig went from one clip to the next without regard to where the parts were: vents by 68 degrees and
  rotors by half a turn in one frame.

`WeaponMotion` now moves all three weapons, in first person and in everybody's view of them. Each thing a holder can
do is the goal of a critically damped or lightly underdamped spring, solved exactly, so it can be read at any moment
of a tick and has no corner at the next. A tick only moves goals. A shot adds speed to a spring from where the last
drawn frame left it, and never places it. `WeaponHandling` keeps one for each holder within 96 blocks, by entity id, so
it outlives a respawn. What is in a hand can change between two ticks (the mouse wheel, another player's equipment), so
`HeldWeapon` is told before every frame: a weapon drawn starts below the view in that frame, and one put away goes
down from where it was. The pistol, the
rifle and the AX-07 differ by weight (`WeaponMotion.Feel`) and by pose.

- Steps follow the camera's stride in first person and the legs from outside. They move a braced weapon a little and
  never turn it off the look.
- A shot from the hip brings the muzzle onto the look first and holds it there for 16 ticks.
- A gun is drawn from the hand pass as it was before vanilla's bob and lag, for all three. Anything else in the hands,
  such as a torch beside a pistol, keeps them. The world is still drawn through vanilla's bob, so a beam's origin is
  taken back through it to stay on the muzzle.
- Reduced motion stops the steps, sway and breathing in the holder's own view. The View Bobbing option stops the steps.
- The hold of a left-handed player is a mirror image. Which way they turn and step is not mirrored with it.
- A pistol's other hand comes up to it when aiming, in both views.
- The AX-07 leans the same way from outside as in the holder's own hands; from outside it leaned the other way.
- The AX-07's clips take over from the frame the last one showed: 1.6 ticks into a shot, 5 otherwise.
- The AX-07's camera shake follows the weapon's own blow and recovery in place of a 10.8 Hz roll.

Nothing here is sent, stored or read by the server.

## Verification

- `HeldWeaponTest`: changing weapons between two ticks. `WeaponMotionTest`: ten seconds of everything a holder does, at 240 frames a second, for each weapon in both views:
  no frame turns or moves it further than a hand could. `verification/gun-motion` measures the same in the real client.
- `PersonalEnergyMathTest`, `BodyInterceptionTest` (model); `PersonnelInterceptionTest`, `PersonalWeaponSystemTest`,
  `WeaponSystemFireTest` (domain); `PersonalWeaponPoseTest`, `PhaserHoldTest`, `PersonalSightTest` (client);
  `ClientAssetCompletenessTest` (every item,
  block, lang key and cue).
- Live checks are recorded in [`docs/handheld-phasers.md`](../handheld-phasers.md).
