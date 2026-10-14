# ADR-0127: The Captain's console claims

- **Status:** **Proposed**, 2026-10-14, for the owner to accept with the command-experience pull request.
- **Decision date:** 2026-10-14
- **Owner's direction:** the approved command-experience master plan (Revision 2), decision D7 and Phase 7.
- **Owning issue:** #436 (Captain whole-ship command policy). The claim keys are #437's Captain part.
- **Amends:**
  - [ADR-0002](0002-module-boundaries-and-architecture-gates.md) D5's fault taxonomy: one new code,
    `DOMAIN_CLAIMED` (class DEGRADED).
  - [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md)'s stage 6: a command is admitted when
    the session's role grants its domain **or** the session holds a claim on that domain, and refused
    `DOMAIN_CLAIMED` when another session holds the claim.
- **Builds on:** [ADR-0124](0124-command-seats-seat-entity-and-seated-lifecycle.md) (the chair),
  [ADR-0125](0125-conn-role-and-seat-command-channel.md) (the seat channel, `HelmLeaseBridge.PILOT_ROLES`), and
  [ADR-0123](0123-match-sides-crew-gated-consoles-and-side-claims.md) (which ships a match owns).

## Context

On a crewed ship the Captain's chair holds CAPTAIN: COMMAND and VIEWSCREEN. A Captain short of crew could not fly or
fight from the chair, and taking over a console (ADR-0018) moves the Captain to that console, away from the chair.

The plan's D7 asked for **claims**: the Captain takes one console's controls for the chair's own session, visibly and
audited, and hands them back. The alternative, a REMOTE session at each console, was rejected in the plan: one player
would hold several observers, so several contact pictures and several sets of designations.

## Decision

### D1. A claim is a command

`voidcraft:command.claim_console` (COMMAND domain, ACTION) carries `ConsoleClaimPayload(console role, claim)`. It runs
stages 0 to 10 like any other command, so it is rate limited, crew-checked (NOT_CREW), proximity-checked and audited by
the pipeline. `ConsoleClaimHandler` decides it:

- **authorize:** the claimant's role must be one the table lets take over (`mayTakeOver`: the Captain), and the console
  named must hold at least one domain the claimant lacks. Otherwise `NO_PERMISSION`.
- **apply, claim:** the domains taken are the console role's less the claimant's own, **all or none**. A domain another
  session already claims refuses the whole claim with `DOMAIN_CLAIMED`.
- **apply, hand back:** returns every claim the session made for that console. Always allowed.

### D2. Stage 6

`ConsoleClaims` holds at most one claim per domain per ship, naming the holding session and lease. Stage 6 now:

1. admits the command if the role grants the domain, or the session holds the claim on it;
2. refuses it `DOMAIN_CLAIMED` if another session holds the claim, **even when that session's role grants the
   domain**. One pair of hands on each control: the Helm console cannot fly while the Captain holds FLIGHT.

The console's refusal line reads "taken by the Captain" (`message.voidcraft.console.refusal.domain_claimed`), and the
fire-result channel reports it as NOT PERMITTED.

### D3. The flight token moves with a FLIGHT claim

The Helm handlers accept only the flight-token holder's lease. Admitting FLIGHT at stage 6 alone would be refused at
apply. So a FLIGHT claim calls `HelmLeaseBridge`'s handover (`ConsoleClaims.FlightHandover`):

- **claim:** `HelmCommands.handOver` to the Captain's lease, or a grant when no pilot holds it;
- **hand back:** the token is revoked from the Captain's lease and re-granted to the pilot lease that still stands, if
  any.

If the token cannot move, the whole claim is refused rather than admitted half-working.

### D4. No claim outlives its holder

`ConsoleClaims` is a lease listener. When the lease holding a claim ends for any reason (stand up, release, logout,
death, takeover, lost ship, NOT_CREW), every claim it held is returned at once, and the flight token is handed back.
That is the plan's "handback on stand-up". There is no separate timeout: a claim lasts exactly as long as the lease
that made it.

### D5. Not on match ships, until ADR-0120 Amendment 1 is accepted

Plan §10A A5 would allow claims on match ships against NPC-held consoles only. It is Proposed. Until it is accepted, a
claim on a ship a match owns is refused `NO_PERMISSION`. Handing back is always allowed.

### D6. The chair's keys

While seated in the Captain's chair (`SeatInput`):

| Key | Claims |
|---|---|
| K | the Helm |
| N | Tactical |
| M | Engineering |
| . | Science |
| , | hands every claim back |

They go on the seat channel as `SeatCommand.Claim(page, take)` (codec kind 7). The server resolves the sender's own
seated session, as for every seat command. The action bar names what the Captain holds whenever it changes
("You hold: FLIGHT, NAVIGATION"). A seated Captain is sent every console's status page (`SeatPages.pagesOf`), and the
handlers decide what any press does.

## Consequences

- One coherent picture: a claiming Captain keeps one session and one observer.
- A Helm officer whose control was claimed keeps their lease and screen, and every press is refused by name until the
  Captain hands back.
- `StationCommandBus` must be composed with claims (`ConsoleClaims.composeOn`); every rig (bootstrap, scenario harness,
  cascade combat) does it the same way. Tests that build a bus by hand register a stub for the new kind.

## Not decided here

- NPC handover (#336): a claim against a console an NPC holds simply takes the domain; the NPC's commands are refused
  `DOMAIN_CLAIMED`. Having it vacate is #336's work.
- A claim over a human crewmate in a match (A5 requires the crewmate's handback). Refused until A5 is accepted.
- Fitting `command_chair` to the crewed bridges. It is placeable; the hulls keep their Captain's console until #432.

## Verification

- `ConsoleClaimsTest` (`./gradlew :voidcraft-domain:test`): a FLIGHT claim moves the token and the Helm console is
  refused `DOMAIN_CLAIMED`; handing back returns the token to the Helm; claims end with the lease; a FLIGHT claim with no
  Helm session; a WEAPONS claim; who may claim; no claims in a match.
- `SeatCodecTest` (`./gradlew :voidcraft-contract:test`): the claim command's round trip and malformed bytes.
- `StationValueTest`: the fault taxonomy includes `DOMAIN_CLAIMED`.
