# Turbolifts

A **Turbolift Pad** (`voidcraft:turbolift`, in the Voidcraft and Functional Blocks creative tabs)
is a floor block you stand on and ride to any other pad of the same ship. It is the Cosco's fast
deck transit. It works on any hand-built ship too. Design and authority rules are in
[ADR-0075](decisions/0075-turbolifts.md).

## Using one

1. Place two or more pads on a ship. Leave two clear cells above each; that is where the rider
   arrives.
2. Optional: rename the pad's item in an anvil before placing it ("Main Bridge", "Shuttle Bay").
   The stop keeps that name.
3. Stand on (or next to) a pad and use it. The car's panel lists every stop, deck 1 at the top,
   with the stop you are at highlighted and disabled.
4. Press a stop. You arrive on top of that pad, wherever the ship is now, even if she has turned
   or rolled since you opened the panel.

## How stops are labelled

- **Deck:** every distinct height holding a pad is a deck, counted from the top.
- **Name:** a pad's anvil name, if it has one: `Deck 1 · Main Bridge`.
- **Position:** an unnamed pad that shares its deck with others is told apart by where it sits
  among them: `Deck 2 · Fore` (+Z, towards the bow), `Aft`, `Port` (+X), `Starboard` or `Midships`.
- A panel shows up to 64 stops on two pages. On a larger ship, it keeps the pads nearest its own
  deck.

## When a ride is refused

The message above the hotbar says why:

| Message | Meaning |
|---|---|
| Stand on the turbolift pad to ride it | You are more than 4.5 m from the pad you used. |
| That turbolift pad is damaged and out of service | The destination was destroyed. It also drops off every panel. |
| Something is blocking that turbolift pad | A solid block is in the two cells above the destination. |
| The turbolift is still cycling | You rode less than two seconds ago. |
| This turbolift pad is out of service | The pad you used is damaged. |
| This turbolift pad is not part of an active ship | The pad is in the ordinary world, or on a ship that is not loaded. |

Pads draw no power (ADR-0075 D4). Damage is what takes one out of service.
