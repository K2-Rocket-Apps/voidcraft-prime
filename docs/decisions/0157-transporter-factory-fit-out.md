# ADR-0157: Factory transporter fit-out of the Endeavour, Strake and Bastion

- **Status:** **Accepted**, 2026-11-05 (the owner approved the plan in the session that built this record; D-02 and
  D-20 take their recommended defaults).
- **Plan:** section 18. Phase T0 ([#570](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/570)); implemented in T3
  ([#573](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/573)). Placeholder: ADR-T6.

## Decision

Only these three ships are fitted in this scope. Every block coordinate below was read from the generators' output;
the Strake's and Bastion's conduit cells are chosen by their deterministic routers and are recorded here by T3.

| Ship | Where | Installation |
|---|---|---|
| Endeavour | Midships, forward port quarter | LIGHT core `(6, 2, 6)` W, pattern buffer `(6, 2, 7)` W, pad `(4, 1, 6)` in the deck, emitter `(4, 4, 6)` DOWN, console `(4, 2, 7)` S (integrated projector), conduits `(6, 1, 6)` and `(6, 1, 7)` into the existing life-support conduit `(6, 1, 5)` |
| Strake | Main hall, port side between the ribs at `z = 6` and `z = 12` | STANDARD core `(6, 2, 9)` W, buffer `(6, 2, 11)` W, pads `(5, 1, 8)` and `(5, 1, 10)`, emitters `(5, 7, 8)` and `(5, 7, 10)` DOWN, console `(3, 2, 9)` W (integrated projector); fed by `StrakePower` |
| Bastion | Reserved D4 room `(-5, 15, -30)`–`(5, 18, -20)` | CAPITAL core `(-5, 15, -28)` E, buffers `(-5, 15, -26)` and `(-5, 15, -24)` E, pads `(3|5, 14, -28|-26)`, emitters `(3|5, 18, -28|-26)` DOWN, console `(4, 15, -21)` S, projector table `(4, 15, -23)`, twelve accent light strips in the side walls; fed by `BastionPower` |

- **Bastion generator change.** `transporterRoom()` stops marking the whole room as a walkway: only the corridor lane
  `x = -2..1` and both doorways stay `keepClear`; after the fit-out, every remaining air cell of the room and its
  floor and deckhead lights are marked `walk()` so `BastionPower` (which may route through air, light strips and
  wall panels) cannot enter the room; the accent strips are placed with `fit()`.
- **Endeavour proof.** With one pad she cannot transport pad-to-pad on herself; she is proven by discovery, power and
  a READY state in T3 and by ship-to-ship transports in T4.
- **Saved ships.** Nothing is rewritten on load. `/voidcraftdev transporter refit <ship> <class>` places the fit-out
  only when every target cell still holds what the pre-change generator placed, otherwise it lists the conflicts.
- **Redundancy.** The Bastion gets one installation with two buffers; a second transporter room is a later change.
- **Endeavour power.** T3 shows with `inspect power` that her idle transporter loads are served at rest and records what
  a pre-charge takes from her other loads; if idle is not served at rest, a fifth reactor core is added and recorded
  here.
- **Crafting.** Ship transporter blocks are creative-only, like nearly every ship component.

## Verification

Fit-out tests assert every cell and facing, the power reachability of every load, walkability, the Strake's emitter
distance (≤ 6), and that no other ship's blueprint changed; the existing hull suites stay green.
