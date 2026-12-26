# Collision epic: owner decision register (D-01 to D-19)

Issue [#658](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/658) (code **A5**) of epic
[#643](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/643). Plan:
[`collision-destruction-master-plan.md`](collision-destruction-master-plan.md) §18. Contract changes:
[ADR-0161](../decisions/0161-collision-owner-decisions.md).

This is the one place where the repository owner answers each collision decision. Every issue that a row blocks
links back here, to the row's anchor (`#d-01` to `#d-19`).

> **Engine note (2026-12-22).** These answers were given for collisions on Valkyrien Skies 2.4.11, which still moves
> every ship today. The owner has since approved replacing it with Voidcraft's own ship engine, phase by phase; none of
> that engine is built yet. The answers below stay as they were given.

## How the answers were taken

The owner answered in a Claude Code session on **2026-11-14**. An agent drafted each question with the plan's
default and a recommendation, and the owner picked an answer or wrote one. The **Owner's answer** line quotes the
owner's choice word for word. When the owner wrote free text, it is quoted as they typed it, followed by the
reading they then confirmed. A line marked *Recommendation* is the agent's wording. It is not an answer.

An answer is a design direction. It does not make anything built or verified. Numbers the owner did not choose stay
the work of the issue that measures them. No agent may pick tuning values on the owner's behalf (#658 §4).

**Status key:** `ANSWERED` means the owner decided. `DEFERRED → gate` means the owner chose to decide later, once
the named issue reports. The blocked work does not start before then.

## Summary

| ID | Question | Status | Answer in short | Blocks |
|---|---|---|---|---|
| [D-01](#d-01) | Bounded work model or real stress analysis? | ANSWERED | Energy budget, not FEM | B2 #649, D1 #677 |
| [D-02](#d-02) | VS contacts, hybrid, or own sweep? | ANSWERED (2026-11-17) | Our own sweep checked by the measured response; engine contacts only as optional corroboration | A2 #645 and everything after |
| [D-03](#d-03) | Promised detected top speed? | ANSWERED | Only what is measured | B3 #650, B4 #651, F3 #688 |
| [D-04](#d-04) | Shield bubbles as physical barriers? | ANSWERED | Yes, until overload, at all speeds | C5 #672, C6 #673 |
| [D-05](#d-05) | Two-ship commit: coordinator or saga? | ANSWERED | One explicit coordinator | C1 #668, C2 #669 |
| [D-06](#d-06) | Joule-to-EU scale | ANSWERED (number deferred → A7 #660, B1 #648) | One configurable rate, separate from weapons, never 1:1 | B4 #651, C7 #674 |
| [D-07](#d-07) | Crush-work ratios (~3x, ~33x) | DEFERRED → B1 #648 | Illustrative until B1's profiles | B2 #649, B4 #651 |
| [D-08](#d-08) | Safe-contact thresholds | ANSWERED | Both gear rating and speed | B3 #650, B7 #665 |
| [D-09](#d-09) | Should crew feel collisions? | ANSWERED | Yes, power-limited dampers | D5 #681, D6 #682 |
| [D-10](#d-10) | May a crash break terrain? | ANSWERED | Everywhere except protected land and match arenas | B9 #667 |
| [D-11](#d-11) | Free-flying hull fragments | ANSWERED | Out of this epic | D2 #678 |
| [D-12](#d-12) | A crash too big for one tick | ANSWERED | Keep working it over ticks, durably | B4 #651, F5 #690 |
| [D-13](#d-13) | Frequency matching and a body against a shield | ANSWERED | Partial, on the weapons' curve | C5 #672 |
| [D-14](#d-14) | Hull-field emitters on Tempest/Cosco | ANSWERED | No, sandbox refit only | C7 #674 |
| [D-15](#d-15) | Consequence order | ANSWERED | Block loss → topology → systems | D4 #680 |
| [D-16](#d-16) | Share Nullstar's machinery? | ANSWERED | Share infra, own geometry | B2 #649 |
| [D-17](#d-17) | Is ramming an attack? | ANSWERED | Survival rams damage, protection respected | C3 #670 |
| [D-18](#d-18) | Collision damage on by default? | ANSWERED | On for survival, off for Fleet Battle | A7 #660 |
| [D-19](#d-19) | Vanilla blocks in a hull | ANSWERED | By vanilla hardness | B1 #648 |

## The decisions

### D-01

- **Question:** Should hull crushing use a bounded energy/work budget with local load paths, or real stress analysis
  (finite-element)?
- **Plan default:** Bounded energy/work plus local load paths, not FEM.
- **Evidence:** None needed.
- **Blocks:** B2 #649, D1 #677.
- **Owner's answer (2026-11-14):** "Energy budget". The owner asked for an explanation first and got this one: the
  crash's energy is a budget, spent breaking blocks at the contact and along what holds them up until it runs out.
  FEM would be too slow for capital hulls.
- **Status:** ANSWERED.

### D-02

- **Question:** Should contacts come from Valkyrien Skies' own contact data, a hybrid (VS where it has data, our own
  swept check for fast hulls or when it has none), or only our own sweep?
- **Plan default:** Decide from data; verify in P0, no guessing.
- **Evidence:** A1 #644 (does VS 2.4.11 expose contact points and impulses, and up to what speed).
- **Blocks:** A2 #645 and everything after it.
- **Owner's answer (2026-11-14):** "Defer to A1". The owner asked for an explanation first. A1 reports what VS
  offers, and the owner decides then.
- **A1's verdict (2026-11-17, [ADR-0166](../decisions/0166-engine-contact-feasibility.md)):** VS 2.4.11's contact events
  are public but beta, carry no impulse on any backend, and never fire on the default Krunch Classic; Jolt and PhysX
  report them with different meanings and never report an end. *Recommendation* (the agent's, not an answer): our own
  sweep verified by the measured body response, with engine contacts as optional corroboration.
- **Owner's answer (2026-11-17):** "Jist use your recomendati9n i aggre with 2". Asked after A1 reported, with three
  options in plain words (1: the engine's own crash reports; 2: our own check, with the engine's reports as a second
  opinion where it sends them; 3: our own check only) and the agent's recommendation of 2. The reading: option 2, the
  recommendation above, as ADR-0166 D1 to D4 describe it.
- **Status:** ANSWERED. A2 #645 builds its witness from Voidcraft's own pre- and post-step body states and a swept
  check of hull geometry (ADR-0166 D2, D3). An engine contact may raise a witness's confidence; it never creates one
  and is never required. ADR-0166 D5 blocked damage-on-contact while #599 was open; #599 closed on 2026-11-18
  ([ADR-0167](../decisions/0167-actuator-frames-expire-on-a-stalled-server.md)).

### D-03

- **Question:** What top speed do we promise collisions are detected at?
- **Plan default:** Only what is measured; a swept contact witness that fails safe until proven.
- **Evidence:** A1 #644, F3 #688.
- **Blocks:** B3 #650, B4 #651, F3 #688.
- **Owner's answer (2026-11-14):** "Only what is measured".
- **Status:** ANSWERED. No number is promised until A1 and F3 measure one. Above the measured envelope, the system
  fails safe.
- **A1's measurement (ADR-0166 D4):** detection is supported to a 300 m/s closing speed against a 3-block wall or a
  hull, 30 m/s against a 1-block wall; at 1,000 m/s every backend embeds, fuses, tunnels or loses momentum. F3 #688
  extends it.

### D-04

- **Question:** Are energized shield bubbles physical barriers to ship bodies, and at all speeds?
- **Plan default:** Local repulsion, overload, penetration. Still OPEN in the plan.
- **Evidence:** A1 #644 (can Voidcraft apply the force), and C5 #672's stage 1 prototype.
- **Blocks:** C5 #672 (stage 2), C6 #673.
- **Owner's answer (2026-11-14):** "Yes, until overload". The question offered this as: local repulsion that drains
  the face, then overload or collapse lets the hull through, at all speeds.
- **Status:** ANSWERED as the design direction. Whether it can be built still depends on A1 and C5 stage 1. If they
  show Voidcraft cannot apply the force, the owner is asked again. This row is not quietly changed.

### D-05

- **Question:** When two ships collide, should one coordinator commit both sides together under a shared episode
  ID, or should each side commit on its own as a durable saga?
- **Plan default:** An explicit coordinator with a stable shared episode ID.
- **Evidence:** A4 #647's ADR.
- **Blocks:** C1 #668, C2 #669.
- **Owner's answer (2026-11-14):** "Coordinator".
- **Status:** ANSWERED. A4 #647's ADR designs the coordinator. It does not reopen the choice.

### D-06

- **Question:** Crash energy is in joules and the defenses count in EU. How do joules convert: one number, one per
  layer, or one per material?
- **Plan default:** A separate configurable calibration, never 1:1.
- **Evidence:** A7 #660 and B1 #648 fixtures.
- **Blocks:** B4 #651, C7 #674.
- **Owner's answer (2026-11-14):** The owner first wrote: "my vition was 2 ship colide its has own armer shirld liek
  let say endever into tempest shird first thern like hull armer tempest is stonger hull armer and endever less".
  Asked to confirm "one joule-to-EU exchange rate kept in config, separate from weapons and never 1:1, with the
  exact number tuned later", the owner answered "Yes, config, tune later".
- **Status:** ANSWERED. Each ship spends crash energy on her own layers in order: shields first, then hull and
  armor. The Tempest comes out tougher because her materials and live defenses are stronger, not because the rate
  differs. The rate's value is DEFERRED → A7 #660 and B1 #648.

### D-07

- **Question:** Do we accept the plan's example ratios for crush work (capital hull about 3x, capital armor about
  33x standard)?
- **Plan default:** Illustrative and non-shipping.
- **Evidence:** B1 #648.
- **Blocks:** B2 #649, B4 #651.
- **Owner's answer (2026-11-14):** "Defer to B1 data".
- **Status:** DEFERRED → B1 #648. B1 proposes tested profiles and the owner approves the numbers.
- **B1 proposal:** 3× standard crush work for capital hull plate and 20× for capital armor. The comparison uses
  identical patch geometry. See the [version 1 balance table](../decisions/0175-mechanical-hull-materials.md).

### D-08

- **Question:** What decides that a landing or docking touch is safe: gear rating, speed, or both?
- **Plan default:** A stable load never damages; gear must qualify.
- **Evidence:** B3 #650, B6 #664, B7 #665.
- **Blocks:** B3 #650, B7 #665.
- **Owner's answer (2026-11-14):** "Both gear and speed". The question offered this as: a ship resting still never
  takes damage; touchdown is safe below a speed threshold, and landing gear raises that threshold by its rating.
- **Status:** ANSWERED. The threshold values are B3's and B7's to measure and propose.

### D-09

- **Question:** Should crew feel collisions at all, given that ADR-0079 says the dampers absorb everything?
- **Plan default:** Power-limited mitigation.
- **Evidence:** D5 #681's design.
- **Blocks:** D5 #681, D6 #682.
- **Owner's answer (2026-11-14):** "Yes, power-limited". The question offered this as: the dampers absorb up to a
  powered capacity, and a crash beyond it shakes, knocks back or hurts crew. This needs an ADR-0079 amendment (D5).
- **Status:** ANSWERED. D5 #681 writes the ADR-0079 amendment, and D6 #682 the capacity.

### D-10

- **Question:** May a crashing ship break terrain and world blocks, and where?
- **Plan default:** Off, or protected by an explicit world policy.
- **Evidence:** B9 #667.
- **Blocks:** B9 #667.
- **Owner's answer (2026-11-14):** "Yes, everywhere". Asked whether claimed or protected land and Fleet Battle
  arenas should stay safe: "Everywhere except protected".
- **Status:** ANSWERED. Crashes break terrain anywhere except protected claims and the match arena
  (`MatchBlockGuard`). Unbreakable blocks such as bedrock stay unbreakable (plan §10.4). The switch still exists (A7 #660), and
  it defaults on where collision damage is on (D-18).

### D-11

- **Question:** Do free-flying hull fragments belong in this epic?
- **Plan default:** Out of this epic.
- **Evidence:** ADR-0005.
- **Blocks:** D2 #678.
- **Owner's answer (2026-11-14):** "Out of this epic".
- **Status:** ANSWERED. D2 #678 only observes disconnected sections. Fragments are a separate future epic.

### D-12

- **Question:** A crash too big for one tick's budget: how long do we keep working it?
- **Plan default:** A durable incremental frontier with a per-episode work ledger.
- **Evidence:** A4 #647, B2 #649.
- **Blocks:** B4 #651, F5 #690.
- **Owner's answer (2026-11-14):** "Keep working over ticks". The question offered this as: the front continues over
  several ticks within the budget, is saved durably so a restart resumes it, and never exceeds the crash's one
  energy budget.
- **Status:** ANSWERED.

### D-13

- **Question:** Does frequency matching let a ship's body get through a shield?
- **Plan default:** No, at least initially.
- **Evidence:** None needed. The weapon curve already exists (ADR-0022).
- **Blocks:** C5 #672.
- **Owner's answer (2026-11-14):** The owner first chose "Yes", then "Pass, no drain" (a matched ship passes with no
  barrier and no drain). The agent then corrected its question: in Voidcraft, frequency matching is an attacker's
  technique (ADR-0022), so a full pass would let an enemy ram straight through. The owner's final answer was
  "Partial, like weapons".
- **Status:** ANSWERED. A body whose shield frequency matches the defending face meets a weaker barrier, cut by
  ADR-0022's bypass share for that match zone, and the rest still drains the face. The defender's Tactical retune and
  reinforcement count against a ship just as they count against a weapon. This replaces the plan's `[OPEN]` note in
  §6.4.

### D-14

- **Question:** Should the Tempest and Cosco be fitted with hull-field (polarization) emitters?
- **Plan default:** No, sandbox refit only.
- **Evidence:** None needed.
- **Blocks:** C7 #674.
- **Owner's answer (2026-11-14):** "No, sandbox refit only".
- **Status:** ANSWERED.

### D-15

- **Question:** Should consequences run in this order: committed block loss, then topology, then the existing
  systems?
- **Plan default:** Yes.
- **Evidence:** None needed.
- **Blocks:** D4 #680.
- **Owner's answer (2026-11-14):** "Yes".
- **Status:** ANSWERED.

### D-16

- **Question:** Should the crush front reuse Nullstar's frontier and ledger machinery?
- **Plan default:** Share defenses and event infrastructure; keep geometry separate.
- **Evidence:** B2 #649's review of `NullstarFrontier` and `NullstarLedger`.
- **Blocks:** B2 #649.
- **Owner's answer (2026-11-14):** "Share infra, own geometry".
- **Status:** ANSWERED.

### D-17

- **Question:** Is ramming an attack? Whose damage claim, match side and ship owner does it count against (ADR-0067,
  ADR-0123, ADR-0160)?
- **Plan default:** None; the plan does not cover it.
- **Evidence:** None needed.
- **Blocks:** C3 #670.
- **Owner's answer (2026-11-14):** The owner first wrote: "is fleet battle or what because in normal survial i want
  rams". Asked whether a survival ram should still respect the protection that stops weapons, the owner answered
  "Rams damage, protection respected".
- **Status:** ANSWERED. In survival a ram damages any ship a weapon could damage, and is credited to the ramming
  ship's pilot and owner. A protected ship or area is not damaged, though physics still stops the ships. Fleet
  Battle has collision damage off (D-18), so ramming rules do not apply there.

### D-18

- **Question:** Is collision damage on by default for alpha servers, per dimension, per match?
- **Plan default:** None numbered. The epic's invariant was "every collision behaviour ships behind a
  `CollisionConfig` gate that is off by default".
- **Evidence:** None needed.
- **Blocks:** A7 #660.
- **Owner's answer (2026-11-14):** The owner first wrote: "on for survial off for battle". Asked to confirm "Survival
  on, matches off", the owner answered "Survival on, matches off".
- **Status:** ANSWERED. The `CollisionConfig` switches stay, and collision damage defaults on for survival and normal
  play. A Fleet Battle match forces it off. Operators can still turn it off per server or per dimension. This
  changes the epic's off-by-default invariant (ADR-0161 D3). *Recommendation (agent):* a behaviour whose issue has
  not yet passed its own live acceptance stays switched off until it does.
- **Built so far:** every implemented gate has been on by default since 2026-12-12. The Fleet Battle half is not wired:
  nothing in the match code turns crash damage off ([`collisions.md`](../collisions.md), "Gates").

### D-19

- **Question:** Do vanilla blocks a player built into a hull crush by vanilla hardness, or by a flat fallback?
- **Plan default:** None numbered.
- **Evidence:** B1 #648.
- **Blocks:** B1 #648.
- **Owner's answer (2026-11-14):** "By vanilla hardness".
- **Status:** ANSWERED. B1 derives the crush profile from each block's hardness and blast resistance.

## Later gates the owner still has to answer

- **D-07**, and the **D-06** rate, once B1 #648 (and A7 #660) propose numbers.
- **D-04** again only if A1 or C5 stage 1 shows the barrier cannot be built.

When one of these is answered, the owner's words and the date go into its row above, the Summary is updated, and the
plan's §18 table follows. An answer that changes a contract gets an amendment to ADR-0161.
