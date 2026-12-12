# ADR-0067: The fire-result channel — telling a gunner what their shot did

- **Status:** **Accepted**
- **Decision date:** 2026-09-27
- **Owning request:** the repository owner's direct bug reports from the Endeavour sandbox and from
  a hand-built test ship: "commands appear to fire, but nothing happens", "it said it fired but it
  didn't", "tell me what happened", "what if I have multiple beams", and "the torpedo fires on its
  own". There is no separate GitHub issue.
- **Amends:** [ADR-0050](0050-tactical-console-information-design-and-readiness-channel.md) (the
  Tactical console gains a firing-feedback line and per-mount fire keys; the weapons table shows
  three rows, not four); [ADR-0029](0029-beam-fire-presentation-and-combat-verification-harness.md)
  and Issue #187 (beam lifetimes, a held fade, near-field pixel floors, a world-space fallback on
  `voidcraft:weapon_fire`); Issue #23's protection composition (a policy for unclaimed ships, D6).
- **Verification:** `BlockBuiltBlindFireIntegrationTest`, `SandboxScenarioIntegrationTest`,
  `FireResultLedgerTest`, `FireResultCodecTest`, `FireResultCoordinatorTest`, `FireResultPacketTest`,
  `FireFeedbackPresentationTest`, `TacticalConsolePanelTest`, `SweptContactFuseTest`,
  `WeaponTracerGeometryTest`, `WeaponFirePacketTest`, every build.

## Context

A Tactical key press passes five owners before anything happens to a target: the console, which
may refuse it before submitting; the station pipeline, whose stages 0 to 9 may refuse it; the weapon
or launcher system, which refuses it or pays for it at stage 10; the shot's P7 resolution, which
decides where its line ends; and the damage pipeline, which decides whether the struck ship's claims
let it land and what its shield and hull make of it. Each answered only its own caller — mostly a
debug log. So a press the claims refused, one that missed, one that struck a shield and one that
struck the firing ship's own console all looked the same at the console: the mount went to its
cooldown and nothing said anything else.

Tracing the owner's report end to end, in process, on two hand-built ships (`BlockBuiltBlindFireIntegrationTest`):

- **Geometry resolves.** A blind shot along a mount's axis finds the other ship's shield bubble,
  then its hull, through `ShipSegmentSweep`, with no lock and no designation.
- **The claims refused every hit.** `DamageProtectionPolicies.configured` answered
  `PROTECTION_UNCONFIGURED` for every ship when the server had no claim file, and `CLAIM_UNKNOWN`
  for every ship a file did not name. Only scenario ships, which carry scoped claims, could be hurt.
  A denied claim stops the shield impact as well as the hull damage, so the target's shield did not
  move, no impact was drawn, and no block changed — while the shooter's tracer, sent before damage
  resolves, still drew. That is the owner's "fires, and nothing happens" on a player-built ship.
- **In the sandbox**, the drone is claimed for the player, and the chain works (the scenario test
  asserted it before this record). What the owner saw there is presentation and feedback: a beam a
  texel or two wide through the 512×288 viewscreen for half a second, a turret fixed along a bow
  that had turned (the Endeavour's own HUD reported hits on her *aft* face), and no word from the
  console either way.
- **Torpedoes at 90 m flew through the drone.** An unarmed round skipped every contact test.

## Decision D1 — One server ledger hears every owner's own answer

`domain.firecontrol.FireResultLedger` is registered as each owner's observer: stage 10's
`FireCommandObserver` (with the detail `WeaponFaultTranslation` flattens), `WeaponShotObserver` (new,
told where each paid-for shot's line ended and what the damage pipeline said to its request),
`DamageOutcomeObserver` (new on `DamageEngine`: a request's committed plan and shield outcome, or
its terminal fault), `DamageSubmitObserver` and `ProjectileEffectHook` (for rounds), the drain's
acknowledgements (stages 5 to 9), and the console's own refusals and submit rejections
(`TacticalFireFeedback`, stages 0 to 3). It correlates only by identities the pipeline carries: the
session and the fire command's sequence, then the struck ship and the request's minted sequence, or
a round's cause reference. It decides nothing.

Results are `model.firecontrol.FireResult`: REFUSED (with a `FireRefusal` in an operator's words,
cooldown seconds included), FIRED (resolving), LAUNCHED, HIT_SHIELD, HIT_HULL, HIT_OWN_HULL, MISS,
NOT_AUTHORISED, UNRESOLVED, DUD, INTERCEPTED, EXPIRED. A miss carries the hull direction the mount
faces and, when the seat has designated something, how far off the mount's axis and how far away
the seat *believes* it is — measured to its own estimate, never to truth.

**Bounded.** Four results per seat, 256 seats least-recently-used, 512 waiting correlations of each
kind, each with a deadline (4 ticks to resolve, 200 to damage, 2400 in flight) after which it is
UNRESOLVED rather than a leak. A closed session's history is dropped.

## Decision D2 — A seat-scoped channel, change-only

`voidcraft:fire_result` carries `FireResultProjection` (≤ 4 results, 40 bytes each, 165 bytes worst
case) to the one player at the seat, from `FireResultCoordinator`: weapons-permitted, open, online
seats only; sent once per change, never an empty first delivery; cleared when the seat stands up;
re-sent in full on reconnect. There is no interval gate: a result changes only when the seat's own
press is answered, presses are already rate-limited by the station pipeline, and the answer is worth
nothing late. Readiness stays per hull; results are per seat, so they are a separate channel.

## Decision D3 — Identity, not position

A struck ship is named only by the seat's own `ContactToken` for it, and only when the seat holds a
contact on it; the relation says whether that token is the seat's designation. So a hit on contact
7 while designating contact 7 reads "HIT SHIELD Tgt 7", a hit on anything else is a warning that says
"NOT DESIGNATED", and a ship the seat never detected is "unknown hull". The Fire keys name mount
**slots**, and `ArmamentSlots` is the one numbering both the readiness rows and the keys use:
ordered by `ComponentKey` value (persisted, never reused), so W1 is the same mount on the console,
on the key and after a restart.

## Decision D4 — Disclosure

Nothing here is new knowledge. The struck face, how much of the shot it absorbed and whether that
collapsed it are what the shield-impact effect already shows everyone within sight; the face's
remaining charge is deliberately **not** carried, because `SHIELD_REGION_CHARGE` is gated to
`SENSORS` (ADR-0031) and the owner's brief asked for it — this record declines it and says so. Block
and component counts are the shooter's own shot. Server ship keys never reach the client; the
server log carries them (`voidcraft/fire-result`, DEBUG, INFO with `-Dvoidcraft.bridgeDiagnostics=true`).

## Decision D5 — An unarmed round that meets a hull is a dud

`ProjectileSystem` now sweeps an unarmed round's path against every ship but its own launcher's;
the first hull it meets ends it as a `ProjectileDudEvent` — no warhead, no damage request, the round
removed, a MISS end on the presentation wire. The arming delay and balance are unchanged.

## Decision D6 — An unclaimed ship can be fought

`UnclaimedShips` (`-Dvoidcraft.damage.unclaimed=open|protected`, default **open**) decides only for
a ship neither the claim file nor a scope names: open, any server-attributed attacker may damage it;
protected, Issue #23's original refusals. A claim always decides for the ship it names, an
unattributed hit is still `ATTACKER_UNKNOWN`, and scenario ships keep their scoped claims. Protecting
every unclaimed ship by default made a player-built ship invulnerable with no in-game way to learn
why or to fix it; unclaimed is now what it says. A shot the claims refuse is reported NOT AUTHORISED.

The open default fails closed wherever the operator's intent is unclear (found by independent review):
a claim file that exists but has never parsed refuses every hit as `CLAIMS_FILE_INVALID` until a
reload succeeds — rather than leaving the registry unconfigured, which under `open` let anyone hit the
very ships the file named — and a property value that is neither `open` nor `protected` (`protect`,
`true`) selects `protected` and is logged. **Upgrade note:** on a server that already has a claim
file, a ship the file does not name used to be refused (`CLAIM_UNKNOWN`) and is now open; a ship's own
mounts can also damage its own hull (reported HIT OWN HULL).

## Decision D7 — A beam a gunner can see, from any target

The turret burns 0.7 s and the spinal 1.0 s, at full brightness for the first 40% and then fading.
The core, glow and flashes hold pixel floors (0.75, 2 and 4 px), read from the viewport the pass is
drawing into — the window height made every floor about four times too thin inside the viewscreen.
`voidcraft:weapon_fire` also carries the shot's two points in world space, drawn through the
identity when the client is not rendering the firing ship, so an enemy firing from beyond ship-send
range is no longer invisible. All of it is the one committed geometry; nothing is invented.

## Consequences and known limits

- The console's weapons table shows three rows (`+N more` beyond); every mount is still fireable by
  cycling the Fire key's slot or with **All**.
- The live Valkyrien Skies geometry is exercised in process through the fake adapter only; the live
  confirmation that a blind shot at a player-built ship now lands is the coordinator's real-client check.
- Firing keys ignore Space and Enter, which re-sent the last press while the console had focus.

## Amendment: Nullstar launch correlation (#795)

A Nullstar is fired through `WeaponSystem`, not `LauncherSystem`. The weapon system now reports the actual
admitted `ProjectileState` through `WeaponShotObserver.onProjectileLaunched` before projectile simulation can
terminate it. `FireResultLedger` registers that identity through the same bounded in-flight path used by ordinary
launchers. A missing or refused launch resolves immediately through the existing lost-shot `UNRESOLVED` policy;
it does not report a launch that never happened or leave the original command waiting for its resolve timeout.

World dud, interception, expiry and the existing committed impact callbacks settle the originating seat/sequence
once. Automation without a station session creates no seat result. This does not make scheduling a Nullstar wave
proof of hull damage: a contact without a correlated committed damage outcome remains `UNRESOLVED`. The existing
wave/damage disclosure contract is not widened. Nullstar's existing exclusion from generic bank fire is preserved;
enabling that UI/eligibility path is separate work.

The regression enters through the production weapon handler and real launch registry, then drives terminal
callbacks through `ProjectileSystem`; it does not manually populate the ledger's in-flight map. See
[`verification/issue-794-weapon-flight/README.md`](../../verification/issue-794-weapon-flight/README.md).
