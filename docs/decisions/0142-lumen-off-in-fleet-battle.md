# ADR-0142: Lumen is off in Fleet Battle

- **Status:** **Accepted**, 2026-10-26, by the owner.
- **Decision date:** 2026-10-26
- **Owner's choice (2026-10-26):** "I don't want Lumen in the battle mode. I don't mind for survival, but I don't
  want it enabled or allowed in battle mode."
- **Issue:** [#314](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/314), whose crew-gated consoles this
  completes for the ship computer.
- **Amends:** [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) D3, as `ServerLumenCallers` read it:
  a match ship's computer no longer serves her crew with every console LOCKED; it serves nobody.
  [ADR-0136](0136-lumen-ship-computer.md) D2 gains one availability, `MATCH`.
  [ADR-0141](0141-every-ship-its-own-computer.md) D1 to D3 open no computer seat on a match ship.
- **Keeps:** everything about Lumen outside a match. Survival, creative and every ship no match owns are unchanged.

## Context

ADR-0123 gated a match ship's consoles to her crew. Lumen (ADR-0136, ADR-0141) was then let through for that crew
only, and in a match it took no console's controls. It still answered, read the ship's sensors and systems for the
crew, and acted through the speaker's own seat. Its model runs on the player's machine, or on a cloud service the
player picks.

Fleet Battle is a contest between crews. A model that reads the picture, plans, and presses a seat's keys for one
side is an advantage that the other side may not have, and one that the server cannot see or equalise. The owner
does not want it in battle mode at all.

## Decision

### D1. Who is held

A player is **held by a match** while either is true:

- the ship that carries them (or, carried by nothing, their own console's ship) is one a match owns
  (`MatchSides.sideOf`);
- they crew a match ship (`MatchSides.crewShipOf`), wherever they stand.

The second case covers a participant who has stepped off or not yet boarded. The match's own assignment is the only
input (ADR-0123 D1). No client input names it.

### D2. The server refuses, and says why

`ServerLumenCallers.resolve` answers a held player with `LumenCaller.inMatch`: computer status `MATCH`, no seat, no
own seat, nothing reachable. `prepare` never opens a computer seat for them, so a match ship never has one.
`LumenService` checks for `MATCH` before anything else about the caller, including "not aboard". Every tool call,
read or action, is answered `COMPUTER_OFFLINE` with availability `MATCH` and "Lumen is off in Fleet Battle". No tool
runs, and nothing reaches the station pipeline.

The status a subscribed client is sent carries `MATCH`, aboard or not (`ComputerView` admits `MATCH` off ship as it
admits `DISABLED`). `LumenCodec.VERSION` is 3, because an older peer reads the new ordinal as out of range.

This is the authority. A modified client can run any model it likes. It still gets nothing from the ship.

### D3. The client asks nothing

`LumenController.submit` sees `MATCH` in the server's latest view and answers "Lumen is off in Fleet Battle" in the
log. It starts no turn, sends no typed tool command and sends no request to a local or cloud model. This covers
the overlay, the Computer Station screen, push-to-talk and the wake word, because they all submit through it. The
wake word already needs an operational computer. The header reads "Lumen is off in Fleet Battle".

The client gate exists so that a cloud provider is not sent the player's battle orders at all. It is not the
authority (D2).

### D4. What stays

- Every console, the Captain's chair and ENGAGE ALL work as ADR-0123 says. Lumen was never needed to fly or fight.
- When the match resets, its registry is cleared (ADR-0123 D1). The next status the player is sent is their
  computer's ordinary availability. Nothing else is reset or remembered.
- Lumen's settings, history and models on the player's machine are untouched.

## Consequences

- `ComputerAvailability` gains `MATCH`; `LumenExplanations`, the Lumen status header and the language file name it.
- The `LOCKED` console state and the "in a match the computer takes no console" reason are gone from
  `ServerLumenCallers` and `computer_control_status`. Nothing can reach them.
- An operator who wants Lumen in a match would need a new record. There is no switch for it.

## Verification

- `LumenServiceTest.offInAFleetBattle`: aboard a match ship and off one, a read and an action both answer
  `COMPUTER_OFFLINE` with `MATCH`, no tool runs, and the subscribed status carries `MATCH`.
- `LumenControllerTest.offInAFleetBattle`: in typed-console and cloud mode, aboard and off ship, no tool call is
  sent, no turn starts, and the log says why.
- `LumenCodecTest` round-trips the new availability at wire version 3.
- `ServerLumenCallers` needs a live server. It is covered by the build and by the two tests above through the
  caller it returns, not by a test of its own.

## Alternatives considered

- **Keep Lumen for the crew with every console LOCKED (the previous behaviour).** It still read the picture and
  pressed the speaker's own keys, and that is the advantage the owner rejected.
- **A server property to allow it.** Nobody asked for one, and a switch is one more thing a match could differ by.
- **Client-side only.** It would be trivially bypassed. The server's refusal is what makes it a rule.
