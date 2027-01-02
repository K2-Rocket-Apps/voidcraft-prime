# ADR-0189: Engine sounds by sort: four loops a ship, lighting, surging, cutting and a damaged engine

- Status: Proposed (owner's 2026-12-28 request to redo the thrusters: "animations, sounds, look, feel, reactions,
  all").
- Date: 2026-12-28.
- Supersedes the engine loop of Issue #168 ([`docs/combat-audio.md`](../combat-audio.md), "The engine loop": one
  `THRUSTER_LOOP` a ship, `ThrusterLoopController`, six loops at most). Issue #168 had no ADR of its own, so this
  records the replacement. [ADR-0073](0073-tractor-beam-presentation.md) D5 still describes the tractor hum as the
  old engine loop's shape; the tractor hum is unchanged.
- Keeps every rule the old loop kept: the client never decides that an engine burns, a ship hidden from the player
  ([ADR-0148](0148-hull-polarization-breach-fields-and-cloaking.md)) goes quiet, and the viewer's volume setting and
  the Blocks category hold.

## Context

The picture of an engine was redone (`EngineFireRenderer`, `EngineFires`, `EngineLook`): four sorts of engine, each
with its own fire, lighting, surging and dying. The sound was still one loop a ship, the same for an attitude
thruster as for a main engine, with nothing when an engine lit, jumped, went out or was damaged.

## Decision

D1. **The sort of an engine is the sort its fire is drawn as.** `EngineSort.of` names it from the engine's block by
`EngineLook.of`'s rule (the path without its class suffix: `thruster`, `maneuvering_engine`, `main_engine`,
`lift_engine`), by the actuator class while the block's chunk is not loaded. `EngineSortMatchesLookTest` holds the
two rules together.

D2. **Up to four loops a ship, one per sort that burns**, each at the thrust-weighted middle of that sort's engines.
A sort's burn is its engines combined as independent sources, `1 - prod(1 - thrust)`, so a bank of twelve is one
sound. Loudness and pitch (0.85 at idle to 1.12 at full) follow the burn eased (rise 0.08 s, fall 0.18 s) and slewed
(at most 3.0 a second). A loop starts at 0.04 and stops only once it has wound below 0.02.

D3. **A hard cap of 12 loops for all ships together**, loudest at the ear first (burn x the sort's loop volume x
`1 - distance / range`). A loop displaced winds down; the louder one starts in the slot that frees. The running
count never exceeds the cap, winding loops included. (The old cap was six, and could be exceeded while a displaced
loop faded.)

D4. **One-shots, from the authoritative set alone.** *Ignite* when a sort goes from no engine to burning on a ship;
*surge* when a main bank's burn rises by 0.25 or more within 0.2 s and it did not light in the last 0.5 s; *cut* when
a sort goes out. One sound a bank. Volume follows the burn (`0.35 + 0.65 x burn` of the cue's volume). The same ship
and sort never plays *the same one-shot* again within 0.4 s (an ignite does not hold back a cut). An engine off for
under 0.15 s never went out: no cut, no ignite, no puff. The cut therefore sounds 0.15 s after the fire is seen to
die.

D5. **Attitude thrusters puff and hiss.** A puff (three samples) for each new thruster firing, at most one every
three ticks a ship, never the same sample twice in a row; the hiss loop only once they have burned for longer than
0.5 s. They have no ignite and no cut.

D6. **A damaged engine coughs.** While an impaired engine burns, a cough (two samples) at random every 0.6 to 1.8 s,
at the strongest impaired engine, one going at a time a ship.

D7. **Arrivals are not ignitions.** A ship first heard within 1.25 s of joining, a dimension change, a resume from
pause or the listener moving more than 64 m between two ticks (a teleport), a ship that was hidden or could not be
placed, and one whose publication origin was replaced, start their loops with no ignite and no puff. 1.25 s covers
the plume channel's one-second heartbeat, by which a newly interested client is told a burn already under way. A ship
that first comes into plume interest (192 m) does so outside the furthest an engine is heard (96 m). A ship hidden,
gone or replaced goes quiet: its loops wind down, with no cut.

A resume from pause does not cut what was sounding. The plume store's clock runs on while the game is paused, so
every ship's word from the server is stale for up to a heartbeat afterwards; the controller holds each ship's loops as
they were until she is heard burning again, or for 3 s at most (the client's own stale limit, 60 ticks), after which
one still not heard goes quiet without a cut.

D8. **Ranges.** Main and lift engines, with their ignites, surge and cuts, are heard to 96 m; maneuvering engines,
thrusters, puffs and coughs to 48 m.

D9. **Where the logic lives.** `EngineSort` and `EngineSoundController` are pure (`voidcraft-client`, fake time and
an injected random source, unit-tested). `EngineSoundClient` (`voidcraft-adapter-fabric-client`) reads the plume
store, names each engine's block, places it in the world and applies the answers: loops through
`ThrusterLoopSoundInstance`, one-shots through `CombatAudioClient.onShip`, which follows the ship and spends the cue's
`CombatCueProfile` budget.

D10. **Assets.** Sixteen cues (`ENGINE_*`, `combat.engine_*`) and files under `sounds/engine/`, rendered by
`scripts/render-engine-sounds.py`: four seamless 4-second loops, three ignites, a surge, three cuts, three puffs and
two coughs, about 296 KiB. Rendered anew on 2027-01-01 at the owner's word ("own sounds that fit it"): the four
loops had been much the same shaped noise and the three ignites one recipe. Each sort now has a voice of its own and
beats in the time of its flame (`EngineLook.Act`): a main engine a low chord that opens twice a second, lit by a
climbing needle; a maneuvering engine eleven blows a second, lit by a crack; a lift engine a turbine that is taken up
to speed and winds down; an attitude thruster little bursts of gas. Levels, ranges and rules are unchanged. `THRUSTER_LOOP` and `sounds/combat/thruster_loop.ogg` are removed;
`render-combat-sounds.py` no longer makes it. The sound budget is raised to 4480 KiB.

## Consequences

- An engine sound is still only ever the plume set's: nothing reads velocity, a key or a physics result.
- Up to 12 engine loops can sound where there were six, and the engine one-shots have their own budgets; the worst
  case in `docs/combat-audio.md` is updated.
- Not shown here: how any of it sounds. The owner judges sound by ear; no measurement in this record says the sounds
  are right. No running game has played them yet.
