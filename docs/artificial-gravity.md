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
| A generator is destroyed or unpowered and no other covers you | "Artificial gravity lost" appears. You are back under the world's gravity, with the velocity you had, and slide on a tilted deck. |
| Walking out an airlock onto open hull | While there is hull under your feet and a field reaches you, you stay on it, like magnetic boots. Step off and you fall normally. |

## Under way

The field holds you at any speed she flies. Your client tells the server where your feet are on her deck every
tick. The server judges the field from that, not from your world position, which your client works out from its
own slightly old picture of where she is. Before this fix (Issue #513), walking the deck at speed got you released
and flung, from about 40 m/s on the Endeavour. See ADR-0079 Amendment 1.

The field still lets you go when you walk off her, when her floor under you is destroyed, when no served generator
reaches you, and when she is unloaded. A deck or frame that cannot be read for a moment is waited out for about a
second.

## Diagnostics

- Every release is logged on `voidcraft/gravity` with its cause: `NO_DECK`, `NO_FIELD`, `NOT_ABOARD`, `SHIP_GONE`,
  `PLAYER_STATE`, `UNREADABLE` or `OTHER_SHIP`. The line includes your feet in her frame, whether they came from
  your client's report or your world position, your world position, and her speed. The client logs its own releases
  on the same logger.
- `/voidcraftdev gravity` (developer commands, permission level 4) prints how many reports were believed, refused and
  ignored, how many holds the grace kept, every release by cause, and each online player's hold and last release.
- `-Dvoidcraft.gravity.pose=off` (forwarded by `runServer`) ignores the reports, as before the fix, for a
  before-and-after run.
- `scripts/crew-speed-smoke.sh` is the live check: a real client walks a fast ship's deck
  ([`verification/issue-513-crew-speed/`](../verification/issue-513-crew-speed/README.md)).

## Limits

- Other players see you standing world-upright at your spot on the deck. Only your own view tilts.
- Water and lava aboard behave as air while the field holds you.
- Third-person view stays world-upright.
- Mobs, dropped items and projectiles are not affected by the field.
