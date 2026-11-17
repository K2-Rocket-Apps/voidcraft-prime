# ADR-0161: Collision epic owner decisions

- **Status:** Accepted, 2026-11-14 (the repository owner's answers). Nothing in this record is built.
- **Issue:** [#658](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/658) (A5) of epic
  [#643](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/643).
- **Register:** [`docs/design/collision-owner-decisions.md`](../design/collision-owner-decisions.md) holds every row
  (D-01 to D-19), with the owner's words, the evidence each waits on, and the issues it blocks.
- **Plan:** [`docs/design/collision-destruction-master-plan.md`](../design/collision-destruction-master-plan.md) §18.
- **Verification:** None of its own. Each decision is proved by the issue that builds it.

## Context

The collision master plan (#642) ended with sixteen decisions, several of them `[OPEN]`, and the epic added three
more (D-17 to D-19). #658 asks the owner to answer each one once, and asks for an ADR wherever an answer changes an
architectural contract. This record is that ADR. It records only the answers that change a contract or an
invariant the epic had stated. Every other row is in the register.

## Decisions

### D1. Shield bubbles are physical barriers to ship bodies, until overload (register D-04)

An energized shield face resists a ship body that touches the bubble. It repels the body locally and drains the
face. When the face overloads or collapses, the hull passes. This holds at every speed. It is new kinetic behaviour
in the shield domain, not a Valkyrien Skies collider. It is the direction for C5 #672 stage 2 and C6 #673. If A1
#644 or C5's stage 1 prototype shows that Voidcraft cannot apply the force through the Ship API, the owner is asked
again; this record is amended, never quietly worked around.

### D2. A matched frequency weakens the barrier as it weakens a weapon (register D-13)

A ship body is subject to ADR-0022's match curve as a weapon is. The bypass share for the zone her shield frequency
reaches against the defending face's radiated frequency reduces that face's barrier, and the rest still drains the
face. The defender's retune and reinforcement apply. A full pass with no drain was considered and rejected, because
frequency matching is an attacker's technique and a full pass would let a hostile ship ram straight through.

### D3. Collision damage defaults on for survival, off in Fleet Battle (register D-18)

This replaces the epic's invariant that every collision behaviour ships behind a `CollisionConfig` gate that is off
by default. The gates remain (A7 #660). Their defaults are on for survival and normal play, and a live Fleet Battle
match forces collision damage off for its arena and its ships. Operators can still turn it off per server and per
dimension. A behaviour that has not passed its own issue's acceptance is still not enabled by this default.

### D4. Rams are attacks under the weapons' protection rules (register D-17)

Outside a match, a ram damages any ship that a weapon fired by the ramming ship could damage, and the damage is
credited to the ramming ship's pilot and owner (ADR-0160). Wherever a weapon would be refused, the ram commits no
damage, though Valkyrien Skies still stops the bodies. That covers a protected claim, ADR-0067's
`damage.unclaimed=protected`, and ownership policy. Because D3 turns collision damage off in Fleet Battle, ADR-0123's
side rules are not reached by a ram today. If a match ever enables it, ADR-0123's friendly-fire and `NOT_IN_MATCH`
rules apply to a ram unchanged. C3 #670 builds this.

### D5. Terrain breaks except where it is protected (register D-10)

A crash may break world blocks in any dimension where collision damage is on (D3). Protected claims, the Fleet Battle
arena (`MatchBlockGuard`, ADR-0123 D5) and unbreakable blocks are never broken. The terrain policy is its own
switch, separate from ship-against-ship damage (plan §15.5). This replaces the plan's "off or protected by explicit
world policy initially" and the epic's non-goal of "no terrain destruction without an explicit policy". The policy
is now explicit, and it is this one. B9 #667 builds it.

### D6. Crew feel what their dampers cannot absorb (register D-09)

ADR-0079's damper ("her accelerations never reach the player") becomes a powered capacity. Acceleration within it is
absorbed. A crash beyond it reaches the crew. D5 #681 amends ADR-0079, and D6 #682 builds the capacity.

### D7. Two-ship damage commits through one coordinator (register D-05)

Both participants of a contact episode commit through one explicit coordinator under a stable shared episode ID.
Separate per-ship commits repaired by a saga were rejected. A4 #647's ADR designs it, and C1 #668 builds it.

## Not decided here

The owner deferred **D-02** (contact source) to A1 #644, **D-07** (crush-work ratios) to B1 #648, and the value of
the **D-06** joule-to-EU rate to A7 #660 and B1 #648. When one of them is answered and changes a contract, it is added
as an amendment to this record.

### Amendment 1 (2026-11-17): D-02 answered

A1 #644 reported ([ADR-0165](0165-engine-contact-feasibility.md)) and the owner answered D-02 in the register:
option 2. Contacts come from Voidcraft's own swept check of hull geometry, verified by the measured change in each
body's motion over the physics step. Valkyrien Skies' collision events are optional corroboration only, where a backend
sends them. This fixes A2 #645's contract: its witness takes ADR-0165 D2's fields and D3's refusals, and A4 #647 must
not assume an engine contact stream.

## Consequences

- The epic's invariants and non-goals for gates and terrain change. Its body is updated to match.
- C3 #670, C5 #672, C6 #673, B9 #667, A7 #660, D5 #681 and C1 #668 start from these answers and do not reopen them.
- No code changes with this record. Every number it implies (barrier strength, damper capacity, thresholds) belongs
  to the issue that measures it.
