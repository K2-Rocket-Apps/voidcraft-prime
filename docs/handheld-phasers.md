# Handheld phasers, personal combat and the armory

[ADR-0149](decisions/0149-handheld-phasers-and-unified-energy-weapon-damage.md). The phaser pistol and the phaser
rifle, their energy cells, the armory rack that charges them from ship power, and the rule that every energy weapon,
handheld or ship-mounted, meets the people on its line.

## The equipment

| Item | What it is |
|---|---|
| **Phaser Pistol** (`voidcraft:phaser_pistol`) | One-handed sidearm. Stun, low, standard, maximum. 120 EU cell, 24 EU capacitor. |
| **Phaser Rifle** (`voidcraft:phaser_rifle`) | Two-handed. Stun, low, standard, maximum and a short cutting beam. 300 EU power pack, 60 EU capacitor. |
| **Phaser Energy Cell** (`voidcraft:phaser_cell`) | The pistol's replaceable cell. |
| **Phaser Rifle Power Pack** (`voidcraft:phaser_power_pack`) | The rifle's replaceable cell. |
| **Phaser Armory** (`voidcraft:phaser_armory`) | A ship fitting: six slots for phasers and cells, charged from the ship's power. |

All are craftable (iron, gold, redstone, copper, quartz; the rifle needs a diamond) and in the Combat and Functional
creative tabs.

The pistol and rifle are Blender meshes, not block models. To change them, edit `scripts/blender/build_phasers.py`
and run it with Blender's Python module (`pip install bpy==5.2.3` into a Python 3.13 virtual environment, then
`<venv>/bin/python scripts/blender/build_phasers.py [--preview <dir>]`). It rewrites
`assets/voidcraft/models/mesh/phaser_{pistol,rifle}.vmesh` and `assets/voidcraft/textures/phaser/*.png`, and with
`--preview` renders studio shots. `PhaserMeshTest` checks the shipped meshes read, keep their glowing parts at both
levels of detail, and stay within 32,000 triangles.

The animated receiver assemblies build separately with Blender 5.3. Run
`blender --background --factory-startup --python scripts/blender/phaser_refit.py` from the repository root.
Each phaser has four additional meshes with full and reduced detail. The static housing, reciprocating
slide, six-sector rotor and cooling fins all use the shared `textures/phaser/field_kit.png` coating atlas.
The body, hand anchors, sight and muzzle stay fixed during the mechanism cycle. Shot impulses use the
server's discharge event. The vents open with the shot and the weapon's actual heat. The shared light
pass admits up to four nearby phaser discharges within its existing sixteen-effect budget.
The ordinary pistol and rifle use their existing balance. The [player AX-07](../verification/ax07/README.md)
has a separate burst cost and capacitor recharge rate.

## Using one

| Control | Default | What it does |
|---|---|---|
| Fire | Attack (left click) | Fires the selected setting. Held on the rifle's cutting beam, fires a pulse every half second. |
| Aim | Use (right click), held | Raises the weapon to the eye: the pistol's reflex sight onto the crosshair (1.25x), the rifle's scope to the eye and then looked through. Every other player sees it raised. |
| Scope zoom | Mouse wheel, while the rifle is scoped | Steps the scope 2x, 4x, 8x (default 4x). The mouse slows with the magnification. |
| Settings | Sneak + Use, or the rebindable **Phaser Settings** key | The settings screen: click a setting or press 1 to 5. Its **Optics** row switches the holographic sight and steps the scope. |
| Next / previous setting | `'` / `;` | Steps through the settings. |
| Replace energy cell | `` ` `` (grave, beside 1) | Puts the installed cell in your inventory and installs the fullest one you carry, if it holds more. |

All keys are rebindable under **Voidcraft: Personal Weapons**. The defaults are keys no vanilla or other Voidcraft
binding uses (`VoidcraftKeyDefaultsTest`); a player who wants the familiar `R` for the cell can rebind it, since `R`
is otherwise only a seated key.

The readout beside the hotbar shows the setting, the capacitor, the cell and the heat. Each shot spends its energy from
the capacitor; the capacitor refills from the cell (2 EU a second for the pistol, 5 for the rifle); the cell is refilled
only in a powered armory rack. Firing heats the weapon; at its trip line it refuses to fire until it has cooled.
Messages: **CAPACITOR CHARGING** (the cell can still pay, wait), **CELL DEPLETED** (replace or recharge it), **NO
ENERGY CELL**, **THERMAL TRIP - COOLING**.

| Setting | Pistol | Rifle |
|---|---|---|
| Stun | 4 EU, stuns | 8 EU, stuns |
| Low | 3 EU, 1.8 HP | 8 EU, 4.8 HP |
| Standard | 6 EU, 3.6 HP | 15 EU, 9 HP |
| Maximum | 12 EU, 7.2 HP | 22 EU, 13.2 HP |
| Cutting | — | 18 EU a pulse, 4 m |

HP is before armour; vanilla armour, protection enchantments and Resistance apply.

## How it is held, and the sight

Every player holding a phaser is drawn holding it, in every client's view: the firing hand on the pistol grip and,
on the rifle, the other hand on the foregrip, the rifle in a bladed stance (shoulders turned). At rest the weapon is
carried at a low ready, muzzle forward and down; aiming raises it up the look line in one motion, and it follows the
look up and down. On the move the rifle swings into a carry, muzzle to your left, and at a sprint up across your chest;
aiming brings it straight back to the look line. An aimed pistol is held in both hands. The beam leaves the emitter you see, in first person and on
every other player.

Aimed, the rifle comes to the eye and is then looked through: a scope with a reticle and mil dots, magnified 4x by
default. While either weapon is aimed the **holographic sight** marks the living things you can see within 64 m
(pistol) or 160 m (rifle): red for monsters, amber for players, cyan for the rest, with name, distance and health, and
**TGT** on the one under the reticle. A compass tape, a rangefinder, the setting, the capacitor and the heat sit beside
the reticle. It marks only what you could see yourself: nothing behind a wall or a hull, nobody invisible. Switch it
off in the settings screen's Optics row; the switch and the scope's zoom are kept in
`config/voidcraft-phaser-optics.properties` on your own machine.

The weapon has weight. It trails a turn and catches up, dips when you land, leans into a sidestep and steps in time
with your feet; a pistol is quick, the AX-07 slow. Firing from the hip brings the muzzle up onto the look and keeps it
there for a moment, and fast shots build on each other. **View Bobbing** off stops the steps, and the mod's reduced
motion setting stops the steps, the sway and the breathing in your own view.

## Every shot is physical

A shot, stun included, is stopped by the first thing on its line: a charged shield face, a polarized hull section, a
breach field, a ship's block, an ordinary block or a living body. Whether it damages what it hits is decided by that
thing's own rules:

- **Shields, polarization and breach fields** take its energy as they take a ship's beam.
- **A ship's blocks** resist by their material's armour class: hull plate stops every pistol setting and the rifle's
  standard; the rifle's maximum takes 2 of its 12 integrity a shot and the cutting beam 1 a pulse; capital plate, belt
  armour and capital armour resist every handheld setting. Glass, interior trim and wood fall to any shot, stun included.
  Destroyed components, conduits and plating have their usual consequences: power, atmosphere, breach fields.
- **Ordinary blocks** break if one shot defeats their material and the world's protection (spawn, world border, the
  shooter's own building rights) allows it. Soil, sand, gravel, snow and leaves fall to any shot; planks, logs and
  netherrack to a pistol's standard; stone, concrete, terracotta and sandstone to a pistol's maximum or a rifle's
  standard; obsidian to nothing handheld. On a server, a non-operator breaks nothing inside spawn protection, and an
  Adventure-mode player breaks nothing (ADR-0149 Amendment 3).
- **A living body** stops at most what would kill it (stun: what would incapacitate it); the rest goes on.

Fired from inside a ship's shield bubble and rooms, a shot meets the wall it is aimed at, not the shield or the
polarization outside it.

**Stun** builds a dose; at 60% of the body's maximum health it is incapacitated for 3 seconds (it cannot move, attack,
use or break anything; a mob forgets its target), then groggy for 2, then immune to a new stun for 4. Bosses (the
Wither, the Ender Dragon, the Warden, an Elder Guardian) take the energy and are not stunned.

## Ship weapons and people

Every ship-mounted energy weapon (phaser arrays, beam turrets, spinal mounts, every class) now meets the people on its
line. A body stops at most what would kill it, so a light array is lethal to an unarmoured player and still strikes
what is behind them. A beam that breaks into a hull meets the crew in the rooms it crosses. A shot entirely stopped by
bodies reports **HIT PERSONNEL** at the Tactical seat.

Who may be harmed: a player only when the server allows PvP and the attacker's team allows it; with nobody at the
trigger (automation) only when the server allows PvP; never a match ally; never a creative or spectating player. A
body that may not be harmed is passed by the beam.

## The armory rack

Place it inside a ship. Right-click with a phaser or cell in hand to dock it; sneak and right-click with an empty hand
to take the fullest weapon; right-click otherwise to open it. It asks the ship's network for 1 W for each item that is
not full and stores half of what it is served (10 EU a second each). It sheds first in a brown-out. Off a ship, or
unpowered, it stores only, and what it holds keeps its charge. Its screen says which.

## Multiplayer and authority

The client sends only which key was pressed and where it is looking. The server reads the weapon's own state from the
stack, decides whether it fires, resolves the shot in its tick, and tells clients within 96 m what happened; nobody
can claim a hit, a target or an energy. A shot fired aboard a cloaked or camouflaged ship is not shown to anyone she is
hidden from.

## What is verified, and what is not

- Unit and in-process: `PersonalEnergyMathTest`, `BodyInterceptionTest`, `PersonnelInterceptionTest`,
  `PersonalWeaponSystemTest`, `WeaponSystemFireTest`, `PersonalWeaponPoseTest`, `ClientAssetCompletenessTest`.
- Unit: `PhaserHoldTest` (barrels along the look, both hands on the grips across +-45 degrees of pitch, the sight on
  the view axis, the beam's origin on the drawn emitter), `PersonalSightTest` (zoom, field of view, the hand-to-world
  mapping of the emitter).
- Unit: `WeaponMotionTest` (nothing jumps between two frames at 240 frames a second, for each weapon and both views;
  the frame rate does not change where it goes; shots add up and stay in the hands), `HeldWeaponTest` (drawing, putting
  away and swapping between two ticks).
- Real client: `verification/gun-motion/film.py` (ADR-0149 Amendment 4) plays one script with each weapon in each view,
  measures how far the weapon turns between two frames, and films it.
- Real client: `verification/phaser-handling/capture.sh` (ADR-0149 Amendment 2): first person at the hip, aimed,
  firing, scoped at 4x and 8x, holographic sight on and off, walking and left-handed, and the holder seen from outside
  by the renderer that draws every other player. Its README records the last run.
- **Not yet judged by the owner:** the look of the models and animations, and the sounds (synthesised, measured,
  nobody has listened).
- Renderers: drawn with the vanilla pipeline only (no shader), so vanilla, Sodium and Sodium with Iris (shaders off)
  draw it the same way; not yet photographed on each.
