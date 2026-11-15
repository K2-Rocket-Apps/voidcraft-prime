# ADR-0141: Every ship her own computer — a computer seat of her own, a context per ship, orders without asking

- **Status:** Proposed, 2026-10-24, for the owner's review with the Lumen rework pull request.
- **Amended by:** [ADR-0142](0142-lumen-off-in-fleet-battle.md): Lumen is off for anyone a Fleet Battle holds;
  `ComputerAvailability.MATCH`.
- **Decision date:** 2026-10-24
- **Issue:** [#526](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/526)
- **Owner:** the repository owner's report of 2026-10-24, after playing the merged Lumen in a real client: the computer
  was one conversation for every ship; it acted through the speaker's own seat, so after the speaker changed ships it
  was refused through the seat they had left; a course it set stopped when they walked away; and even large models
  asked "shall I take the Helm?" instead of doing what they were told. "The computer has to be per ship. It has to
  have its own seat. Even if I leave, it has to work. I say something, it's done."
- **Supersedes:**
  - [ADR-0136](0136-lumen-ship-computer.md) D4 ("Lumen has no session, no lease, no server seat and no role"; "losing
    the seat ends Lumen's authority"), the D4 half of D2's membership rule that a live station session's ship wins
    over the carrying ship, D7's "a packet never names a ship", and D8's history per player per server; and its
    rejected option "a Lumen server seat with its own role".
  - [ADR-0137](0137-computer-control-yielding-claims-and-the-shipboard-link.md) D2 ("one session, one picture" for the
    speaker), D4 (the model takes a console only on request and overrides automation only after confirmation) and D5
    (the shipboard link), and its "known gap" that a computer's course ends with its holder.
- **Keeps:** ADR-0137 D1 (yielding claims and every rule that decides them), D3 (everything without a model) and the
  rest of ADR-0136 (the core, availability, read tools from projections, D6's drained answers, D9–D14).

## Context

ADR-0136 bounded the computer by its speaker: every action under the speaker's own session, nothing cached, no
authority of its own. That kept the AI from holding anything a player did not, which was right, but it made the
computer a remote control in the speaker's hand rather than the ship's computer. ADR-0137 widened the hand to claimed
consoles and a per-player link, and still tied every claim and course to that hand. The live result was the
experience the owner described: the computer stopped when its speaker moved, could not tell ships apart, and — because
the prompt, the tool descriptions and the refusals all framed a console as a permission to be sought — asked instead of
acting.

The codebase already has the shape of a crew member without hands that belongs to the ship: a kept course flies under
a per-ship actor's server seat (ADR-0091), ENGAGE ALL fights from server seats (ADR-0087), the crew framework acts only
from server seats that yield to every human (ADR-0112). The ship computer is the same kind of thing.

## Decision

### D1. Each ship has one computer seat of her own

`ShipComputerSeats` holds, for each ship whose computer is operational and that carries a Computer Station, at most one
`StationAccessMode.SERVER` session at that station (the lowest-numbered one), under an actor that is the ship's
(`ShipComputerSeats.actorOf`, a range clear of every player's and every other automation's). It is opened when a crew
member aboard uses the computer (`LumenCallers.prepare`, on a catalog or a call), renewed by the server every second,
and closed when her computer stops, her station is lost, she leaves the active set, or it has held no console and been
unused for five minutes. Closing it ends its lease, and with the lease every console it held (ADR-0137 D1's claims are
keyed by lease).

SERVER mode waives exactly what it waives for a kept course: that an operator stands at the console. Every command the
seat sends is still decided by stages 5 to 10 against the computer role, the claims its lease holds and the lease.

Session ids: `Long.MAX_VALUE - 2^25` upward (ADR-0112 D11's table gains this row). Actors: `8×10^18 + key mod 10^18`.

### D2. An order is carried out through the speaker's console or the ship's seat, taking what it needs

A ship computer action is submitted from the speaker's own console or chair aboard this ship when it holds a control
the action needs — their own key press, as before — and otherwise from the ship's computer seat. When the computer seat
lacks the controls, the action takes the console that gives them as part of the order (`ControlTaking`):

- a console nobody attends: an ordinary yielding `command.claim_console`, queued before the action in the same tick so
  the pipeline admits the action on the new claim;
- a console the ship's own automation (ENGAGE ALL, a kept course) holds: stood down as a crew member's key press at
  that console stands it down (ADR-0087, ADR-0100), then claimed. The crew's order outranks the ship's automation;
- a console a crew member attends, or the Captain has claimed: never taken. The refusal says who has it.

The answer carries what the computer did first ("took the Helm console's controls") so the model can say so.
`computer_take_control` remains for an explicit "take the Helm", without its `override_automation` flag: the order is
the authority. The Computer Station's panel sends the same commands.

### D3. What the computer can reach is resolved, and said, by the server

`ServerLumenCallers` resolves the caller from server state: the ship is the one Valkyrien Skies says carries the player
(a seat they still hold aboard another ship is not theirs to use here — the cause of the live "denied through my seat"
refusal), the crew check of ADR-0123 applies, `seat` is the ship's computer seat, `own` is the speaker's own seat
aboard her. The domains it can reach are its seat's role and claims, its speaker's seat's, and every console's it may
take under D2; for every other domain the resolver says why in words (who sits there, the Captain's claim, a match).
The catalog lists tools as available exactly when the computer can carry them out now, and lists the consoles with
who has each (`LumenConsole`), which the prompt and the Computer Station show.

### D4. Every ship's computer has her own context

`ComputerView` names the computer — a positive number derived from the ship's key (`LumenCaller.computerIdOf`), not the
key itself, which is not a client-facing identifier — and the ship's name (her engine slug in words; ships a run builds
are named for their scenario name, kept with them in the engine's save). The client keeps one conversation, chat log
and history file per computer (`history/<player>/<server>/<computer>.json`), switches the moment the server names
another computer, cancels the order in flight, keeps its answers in the log of the ship it was for, and never speaks
them aboard another. Every call carries the computer it was made for; the server refuses one that no longer matches
(`WRONG_COMPUTER`) and does nothing, and the agent ends the turn there. Ships of the same name are different computers.
A history kept per server before this change is not read: it cannot be told apart by ship.

A spoken order is for the computer the player was with when the microphone opened (the push-to-talk press, the wake
word). If the player is with another by the time the words are transcribed, the client drops the order with a notice
("You left the Endeavour before the order was heard; say it again.") and sends nothing, so the ship they walked onto
never carries out an order spoken aboard the one they left. The order a switch cancels stops; the next order, on either
ship, is taken at once and runs when the cancelled one has unwound. Each conversation also remembers which model it
was carried on with, so a provider's own tool-call data is dropped from it before another provider reads it.

### D5. The computer reads what its own seat would be shown

The computer's seat is an observer like any seat. Its sensor picture is the one its contact tokens come from (the
science hook taps server seats that are ship computers'). Its bridge readouts are built by the same coordinators, with
entitlements from its role and the domains its claims lend it — a seat that can command a console is told what that
console shows, the rule the readout channel already applies — and go only to the computer's tap; no screen is sent
them. When an action goes through the speaker's own console instead, a contact token is renamed server-side to that
console's own token for the same ship (`BridgeStatusSource.sameContact`), only when both seats hold the contact.

A read tool never presents an omitted readout section as data. `shield_status` reads Tactical's own detail when the
seat is sent it and otherwise the ship systems display's faces (every COMMAND seat is sent them): before this, the
omitted Tactical record was rendered to the model, which read it as "shields off" while all six faces were up.

### D6. Orders are carried out, not negotiated

The system prompt says the crew's order is the authority, that action tools take the consoles they need, and that a
question is the answer only when an order could mean different things (two contacts fit "that ship") or cannot be done.
It names the ship, the speaker's place and who has each console, and says what the computer starts keeps running. It
contains no permission or confirmation framing. Refusals state facts. The catalog that follows an order is answered by
the server when its one-second limit lapses rather than dropped, and the agent waits up to 1.5 s for it before the
next round, so a round is never planned on the catalog from before a console was taken. The wait is for a catalog
received after the action's answer, whose version is read on the thread that delivers that answer. A catalog received
earlier was computed before the order was decided, even one received after the call was sent. The reply to the
request every submit makes arrives while the model is still thinking, and the first version of this wait took it for
the catalog that followed the order.

The converse holds as well: the computer never reports an action no tool performed. A final answer that says the ship
did something (`ActionClaims`), in a turn where no action tool answered APPLIED, is not shown. The model is asked again
once, told that nothing was sent. If it repeats the claim, the answer is shown after "No command was sent."

### D7. The shipboard link is removed

With the computer acting from the ship's own seat, a per-player REMOTE session at the Computer Station has nothing to
do; it is removed with its packets (wire version 2). The operator's `link` switch keeps its meaning — whether the
computer answers a crew member anywhere aboard — and when off, the computer serves only a speaker at a Computer
Station or a console. The station policy no longer lists any remote role.

### D8. Decisions from the independent review (2026-10-24)

Four same-family reviewers with different briefs read the change. What they found was fixed (see the commits) except
where a decision is recorded here:

- **When a seat opens.** It opens when a crew member's client asks the computer for anything, its catalog included,
  not only on a tool call: its readings are then warm by the first question. At the cap (256) the seat used least
  recently that holds no console gives way.
- **Who is named.** A catalog and a reason name the player at a crewed console to anyone aboard. The bridge readouts
  already name seated crew on the roster, and in a match only the ship's own crew is told.
- **Reads without taking.** `autopilot_status` and `combat_status` read the Helm's and ENGAGE ALL's state for a
  console the computer could take now (free or held by automation) without taking it. A crew member could walk to that
  console and read it, and taking a console just to read it would stand automation down.
- **The crew framework's seats outrank the computer.** They are enlisted crew (ADR-0112), and D2 says the computer
  gives way to any crew member. Return fire does not: it is the ship's automation, and it no longer seats itself over a
  Tactical claim.
- **A shared seat shares the pipeline's per-session limits** (8 submissions a tick). With each player limited to
  8 calls a second and 4 pending actions, this has not been raised.
- **The computer id is not secret.** `computerIdOf` is a stable mix of the ship's key, so that a player's history
  survives a restart. It addresses a computer; it is not an access token, since every call is checked against the ship
  the server says carries the speaker.
- **Losing the seated Computer Station ends the seat** even when a second station exists; the next call seats at the
  other one, and its contacts must be read again before a token is used.

## Why this is not a privileged path

ADR-0002 D5 lets operator kinds differ only in transport, authentication and rate, and AGENTS.md asks that crew,
automation, NPCs and enemies share one set of ship capabilities. The computer's seat is ship automation of the kind
already admitted three times: it is a station session at a real station, decided by the same stages, holding only
what the Computer Station's role and its yielding claims hold, yielding to every human at once, gone with the computer.
Every capability it gives is on the Computer Station's panel and typed console without a model (ADR-0137 D3). What
the computer seat does not give: any domain without a claim the pipeline decides; any console a crew member attends;
any picture but its own seat's; any order from a player who is not aboard her and on her crew.

## Consequences

- A course, a beam or an engagement the computer was ordered to start goes on after its speaker sits down elsewhere,
  leaves the ship or logs out, until a crew member takes that console, another order changes it, or her computer
  stops.
- The computer's readouts cost one more observer per ship whose computer seat is open, built by the same change-only
  coordinators; no scan is added.
- New orders need the speaker aboard. Talking to a ship one has left is a future feature, not a side effect.
- The wire changed (version 2); a client and server of different versions refuse each other's Lumen packets by name.

## Verification

- `ShipComputerSeatsTest` (the real station pipeline): the seat's mode, actor, role and lease; refusals; claims taken,
  admitted and returned to a helmsman; twenty seconds with no player at all and the claim still held; automation stood
  down only for an order; the computer going down; idle close; two ships, two computers.
- `LumenServiceTest` (`wrongComputer`, `noSeatCannotAct`, `unreachableSaysWhy`), `LumenCallerTest`, `LumenCodecTest`
  (wire version 2), `LumenControllerTest.oneComputerPerShip` and `historyPerComputer`, `LumenAgentTest`
  (`waitsForTheNextCatalog` with the real asynchronous ordering, `wrongComputerEndsTheTurn`), `ConversationAndPromptTest`
  (no permission framing), `ShipNameWordsTest`.
- After review: `LumenAgentTest.aCatalogFromBeforeTheAnswerDoesNotCount` and `aCatalogStraightAfterTheAnswerCounts`
  (the D6 wait), `anUnbackedClaimIsAskedAgain`, `aClaimAfterOnlyAReadIsAskedAgain`, `aClaimMadeTwiceIsMarked` and
  `plainAnswersAreNotAskedAgain` with `ActionClaimsTest` (the converse). `LumenControllerTest`:
  `aSpokenOrderReplacesTheRunningOne` and `theFirstOrderAfterBoardingIsTaken` (an order after a cancel or a switch is
  taken, and never runs beside the cancelled one); `eachConversationRemembersItsModel`;
  `aSpokenOrderBelongsToTheShipItWasSpokenAboard`. `aCatalogFromBeforeTheAnswerDoesNotCount` and the four controller
  tests were each run with their defect put back, and each failed with the reviewer's symptom.
- `LumenLiveEval` (`@Tag("live")`) now plays the ship by these rules and fails a run whose final answer asks permission.
- The live client checks on the owner's Windows laptop are in the pull request's evidence.
