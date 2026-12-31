# Artificial gravity and inertial dampers

An **Artificial Gravity Generator** (`voidcraft:gravity_generator`) keeps a ship's crew standing
on her deck whatever she does:
- **Roll or pitch:** the deck stays "down", and the horizon tilts past you instead.
- **Turns and hard acceleration:** you are not thrown about.

Design and authority rules are in
[ADR-0079](decisions/0079-artificial-gravity-and-inertial-dampers.md).

## Fitting one

- Place the generator inside the hull and wire it to the power network like any other load. It
  draws **10 W**.
- Its field reaches **48 blocks** in every direction from the block.
- A capital hull fits the **Capital Artificial Gravity Generator**
  (`voidcraft:gravity_generator_capital`, ADR-0070's class rule): its field reaches **96 blocks**
  for **40 W**. The USS Cosco carries sixty, two in each pressure zone.
- Fit two or more on a long ship, on different power buses. If one is destroyed or browns out,
  another still covers the deck.
- A player is held only while their collision footprint overlaps the ship's own deck, within the
  three-cell downward search, inside a served generator's field. Slabs and stairs use their real
  collision shapes. The field lets go once the whole footprint leaves an edge; torches, signs
  and fluids do not count as deck.

## What you will see

| Event | What happens |
|---|---|
| Stepping aboard | "Artificial gravity: you are standing on the deck" appears. The deck becomes down; walk, jump, sprint, climb stairs and ladders, or fly in Creative, all relative to the ship. |
| The ship banks, pitches or turns | Your view tilts with her. You stay standing on the deck. |
| The ship accelerates | You feel nothing; the dampers absorb it. |
| F5 rear or front view | Your camera and your own avatar stand along the ship's up. The front view reverses your look within the deck frame. Nearby hull or world blocks shorten the normal four-block camera boom. |
| A generator is destroyed or unpowered and no other covers you | "Artificial gravity lost" appears. You are back under the world's gravity, with the velocity you had, and slide on a tilted deck. |
| Rock, another ship or a boat in your way | You are stopped by it and slide along it, whichever way she is turned (ADR-0079 Amendment 8). Where a tilted rock and the deck stop your fall you stand, and can jump out. |
| Honey, soul sand, slime, cobwebs and other blocks that act on whoever touches them | They act on you as they do anywhere, also when she is upside down: magma, fire, berry bushes and wither roses hurt. |
| Something hurts you | You stay where you stand on her deck, whichever way she is turned. |
| A small ship without a generator lies beside you | It changes nothing: the ship whose field reaches you takes you up. |
| Walking out an airlock onto open hull | While there is hull under your feet and a field reaches you, you stay on it, like magnetic boots. Step off and you fall normally. |
| Flying in close over her outside | You are caught only within about a block of her hull (it was three). Under her own ceiling, as in an airlock, you are caught within three blocks, as before. |
| Jumping, or stepping down onto a lower part of her | You stay held over any of her deck up to 16 blocks below, even if the jump carries your feet out of the field, so long as where you will land is in it. Flying away on purpose still lets you go past three blocks. |

## Under way

The field holds you at any speed she flies. Your client tells the server where your feet are on her deck every
tick. The server judges the field from that, not from your world position, which your client works out from its
own slightly old picture of where she is. Before this fix (Issue #513), walking the deck at speed got you released
and flung, from about 40 m/s on the Endeavour. See ADR-0079 Amendment 1.

What you drop, throw or shoot, and what you leave behind when you die, starts with her speed at your feet, so it stays
aboard. An arrow shot aboard hits the walls it reaches, also at speed. If you log out standing on her deck you come back
to the same place on it, wherever she has flown to, also when she is under way: until your client has loaded her deck
the server keeps you at your place, for up to half a minute, and you fly with her. A sprint costs the hunger of the
distance you ran along her deck, not of the distance she flew.

The field still lets you go when you walk off her, when her floor under you is destroyed, when no served generator
reaches you, and when she is unloaded. A deck or frame that cannot be read for a moment is waited out for about a
second.

## Inertial dampers (Issue #682)

The same generator carries the ship's inertial damper ([ADR-0079](decisions/0079-artificial-gravity-and-inertial-dampers.md)
Amendment 4). Ordinary flight never gets through it: every class is rated above the hardest acceleration any hull's
Helm can give. A crash is different. A damper takes up to its rated acceleration off its crew and absorbs a pulse up to
its headroom (by default 15 m/s of velocity change for a standard generator, 25 m/s capital), and the rest reaches the
crew. Headroom comes back at a tenth of the capacity a second while the generator is fed, so a second hit straight
after the first is damped less.

Capacity scales with the share of its power the generator is served and with its health: a half-fed or half-wrecked
generator damps half as hard, and an unpowered or destroyed one, which already holds nobody, damps nothing. The damper
that serves a crew member is the one whose field holds them; two fields overlapping do not add up. Headroom is not
saved: after a restart every damper is full.

`/voidcraftdev dampers` prints every generator's damper on every loaded ship.

## Crew effects of a crash (Issue #681)

With `gate.crewEffects` on in [`collisions.md`](collisions.md) (the default), what a hull's dampers cannot absorb of a
crash reaches the players aboard her (ADR-0079 Amendment 5). Seated crew feel about a third of it, crew standing in a
field feel the part across the deck in full and the part into the deck at 0.6, and crew aboard with no field feel
half as much again. The felt change picks a tier: a jolt from 0.5 m/s (nothing yet; E2 adds the shake), a stagger from
3 m/s (Slowness II), a knockdown from 8 m/s (Slowness IV, Weakness and Nausea) and an injury from 15 m/s (a knockdown
and up to 12 health). Nobody is moved or teleported. Each player is assessed once a pulse; `collision stats` prints the
tier counts on its `crew effects #681` line, and the server log has one `crew ...` line on `voidcraft/collision` for
each assessment. Mobs she carries are assessed the same way: one on her deck as standing, one riding something or in a
seat as seated.

## Diagnostics

- Every release is logged on `voidcraft/gravity` with its cause: `NO_DECK`, `NO_FIELD`, `NOT_ABOARD`, `SHIP_GONE`,
  `PLAYER_STATE`, `UNREADABLE` or `OTHER_SHIP`. The line includes your feet in her frame, whether they came from
  your client's report or your world position, your world position, and her speed. A placement that lets go (a
  warp move, a turbolift) is logged the same way, from `placement`. The client logs its own releases on the same
  logger, and a placement it gave up waiting for her transform to board
  (`a placement on ship ... waited ... ticks for her transform and was dropped`).
- `POWER_UNKNOWN` in `/voidcraftdev gravity`'s last judgement is her power not known yet after a warp move or a reload
  (ADR-0079 Amendment 7): a held player is kept through it for about a second. Kept past that and let go, the release
  is followed by `gravity released <player> from ship <id>: her power was still not known after 10 evaluations (P4:
  ...)`, which names what P4 was doing for her.
- `/voidcraftdev gravity` (developer commands, permission level 4) prints how many reports were believed, refused and
  ignored, how many holds the grace kept, every release by cause, and each online player's hold and last release.
- `-Dvoidcraft.gravity.pose=off` (forwarded by `runServer`) ignores the reports, as before the fix, for a
  before-and-after run.
- `scripts/crew-speed-smoke.sh` is the live check: a real client walks a fast ship's deck
  ([`verification/issue-513-crew-speed/`](../verification/issue-513-crew-speed/README.md)).

## Limits

- Other players see you standing world-upright at your spot on the deck. Only your own view tilts.
- Water and lava aboard behave as air while the field holds you.
- Your own F5 avatar follows the deck; other clients still see a world-upright avatar. Torso yaw follows the held
  look directly, without vanilla's world-space torso lag. Vanilla shadows, fire and debug hitbox drawing retain
  their world-space behavior; the simulation hitbox is unchanged.
- Mobs, dropped items and projectiles are not held by the field: they fall as the world they are in makes them.
- The experience a crew member drops when they die starts without her speed.
- The push of a blow is worked out in the directions of the world, not of her deck.
- What stands within a few blocks of you on the world's side of a turned ship can still act on you: the server's copy of
  you stands upright in the world, and a movement packet asks the blocks around it as well.
- An arrow aboard a fast ship is asked about her walls all along its way, but about people only where they are at that
  moment, so it can miss somebody.

## Third-person rendering

Issue [#742](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/742) extends the first-person render frame to
both F5 views. The camera and avatar use interpolated ship-local feet through the ship's render transform. The
simulated entity's base is deliberately one world eye-height below the held eye and cannot serve as the avatar's
deck origin. Only the local avatar's model stack and angle inputs are changed, including its armor and held-item
layers. Inventory previews and secondary hull cameras keep their own rendering paths.

The Helm and seated chase views retain priority. A server release disables the gravity render pose immediately,
including between the release packet and the next movement tick. No physics, membership or hitbox rule changes.
See [verification and remaining evidence](../verification/gravity-f5/README.md).
