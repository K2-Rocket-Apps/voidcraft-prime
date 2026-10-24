# ADR-0137: Whole-ship computer control — yielding console claims and the shipboard computer link

- **Status:** Proposed, 2026-10-24, for the owner's review with the Lumen pull request.
- **Superseded in part by:** [ADR-0140](0140-every-ship-its-own-computer.md): D2, D4 and D5 (the shipboard link).
- **Decision date:** 2026-10-24
- **Owner:** the repository owner's requirement of 2026-10-24 ("Lumen requirement — full ship control"): command the
  ship conversationally from the Computer Station or by voice anywhere aboard, through an explicitly authorized
  delegation that works with crew roles, leases and validation, gives the AI nothing a player without AI lacks, and
  respects crew control, manual overrides, power, sensors, damage and automation.
- **Amends:**
  - [ADR-0136](0136-lumen-ship-computer.md) D4. Lumen still acts only as the speaker's own session; that session may
    now hold the controls of unattended consoles by claim (D1–D3 here), and may be a shipboard link (D5).
  - [ADR-0132](0132-captain-console-claims.md) D1 and D2: a second claim policy, *yielding*, for the roles the table
    names as computer roles; the Captain's preemptive claims are unchanged, and preempt a yielding claim.
  - [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) D5: the server's policy lists
    `voidcraft:computer` as a role that may be held over a link, and only aboard (D5).

## Context

ADR-0136 bounded Lumen by the station its speaker sits at. The owner wants to say "follow that ship, raise shields and
prepare the tractor beam" from the Computer Station, or from a corridor, and have the ship do it: one person
commanding several stations' systems through the ship computer. The codebase already lets one player hold several
stations' controls at once in two legitimate ways — the Conn, which holds every domain, and the Captain's console
claims, which take a console's controls for the chair's own session (ADR-0132). It also already has the rule for how
anything without hands shares a console with the crew: the crew come first, by role, and automation yields to them
(ADR-0087, ADR-0100, ADR-0112).

## Decision

### D1. Computer roles make yielding claims

`StationPermissions` gains a fourth set, **computer roles** (`standard()`: `voidcraft:computer`). A computer role may
send `voidcraft:command.claim_console` for any console role except its own, through stages 0 to 10 like every command.
Its claims are **yielding**:

- **Only an unattended console.** A claim is refused `DOMAIN_CLAIMED` while any other session on the ship sits in a
  role holding one of the domains it would take: open, or holding a lease (`ConsoleAttendance`). That counts a crew
  member watching ENGAGE ALL fight (an open session with no lease), and a Conn pilot, whose role holds every domain.
  Crew come first.
- **Automation is respected.** Automation seats (ENGAGE ALL, a kept course, crew framework actors) attend a console
  like anyone else, so the claim is refused while one sits there. Only when the speaker asks are those seats asked to
  give way, before the claim is submitted, exactly as a crew member's key press at that console asks them
  (`StationGateway.yieldRoleTo`, `LeaseYield.Claim.TOOK_CONTROLS`), and only when no crew member attends: a console a
  crew member sits at costs the crew no automation. Nothing is stood down for a claim that would be refused for any
  other reason (`ConsoleClaims.yieldingClaimWouldStand`: a match ship, a computer that is down, another session's
  claim), or over a link that has closed. Otherwise the computer could leave a console with nobody at it. The claim is
  then decided as any other, and refused if anything still sits there. The claim's payload is ADR-0132's unchanged, so no stored file changes shape.
- **Only while the computer works.** A claim is refused `COMPONENT_UNAVAILABLE` unless the ship's computer is
  `OPERATIONAL` (ADR-0136 D2), and every yielding claim on a ship is returned the tick the computer stops being so.
- **Manual override wins at once.** The moment any other session is granted a lease in a role that holds a domain a
  yielding claim stands on (a crew member sits down, or presses a key), that claim is returned, and that crew
  member's presses are admitted. It is per domain: an Operations crew member who sits down takes the beams back and
  leaves the computer the guns and shields it took with Tactical. A Captain's claim on a domain a yielding claim
  holds returns the yielding claim first; a yielding claim never takes a domain from the Captain.
- **Not on match ships.** As ADR-0132 D5: refused `NO_PERMISSION` on a ship a match owns. Handing back always works.
- **Flight.** A FLIGHT claim moves the flight token as the Captain's does (ADR-0132 D3). When a helmsman's lease
  returns it, the token, and with it any course the computer set, is handed to the helmsman (the Helm bridge hears
  the lease first, ADR-0091).

### D2. One session, one picture

A claim adds domains to the claimant's own session at the Computer Station. Commands go out under that one session,
so stage 6 admits them by claim, and everything that is per seat — the sensor picture, its contact tokens, the
designation, the navigation target — is that one seat's (ADR-0132's reason for claims over remote sessions at every
console). The handlers decide every outcome; nothing is called directly.

### D3. Equivalent without AI

The Computer Station's screen shows each console role as crewed, held by automation, claimed by this station, or
free, with a key to take or hand back each; its typed console runs the same tools by name. A player who never
configures a model can take the Helm, Tactical and Operations from the Computer Station and fly, fight and tow from
it. Lumen's tools (`computer_take_control`, `computer_release_control`, `computer_control_status`) send the same
command and read the same facts.

### D4. Explicit authorization

Every take is its own audited command, sent only on the speaker's request: the model is told to take a console only
when the speaker asks for something that needs it, never to set `overrideAutomation` without the speaker's
confirmation, and to ask a crew member rather than wait them out. A claim can only be made while the console is
unattended, and is returned the moment its crew return, so nothing it does is hidden from a crew member at that
console.

### D5. The shipboard computer link

A player aboard a ship — Valkyrien Skies says it carries them — who holds no physical seat may open a **link**: a
`REMOTE` session at one of that ship's Computer Stations, held with its own lease (the station is shared). Stage 7
admits a remote session only for roles the server's policy lists, and the composition root lists `voidcraft:computer`
only while the operator allows links (`link=true` in `config/voidcraft-lumen.properties`, the default; `-Dvoidcraft.lumen.link=off`).

- **Only aboard.** The protocol does not know what aboard means, so `ComputerLinks` enforces it: a link is refused
  unless Valkyrien Skies says the player's ship carries them, and every command a link submits checks that first, so
  none goes out from outside the hull. Its watchdog closes a link within a second of the player leaving, the station
  being destroyed or unbound, the computer going offline, or death (a dead player is carried by nothing); sitting
  down at a console closes it before the seat is taken (one session at a time), and logging out closes it at once.
  The player's client is told each time.
- **Its own session.** A link's session id is from a range of its own (`ComputerLinks.SESSION_BASE`), its sequence its
  own, and its sensor picture its own, so its contact tokens mean something only to it, as a console's do.
- **Same rules.** A link is a computer-role session: it may claim unattended consoles exactly as D1 says, and its
  claims end with it.
- **Equivalent without AI.** The typed console overlay works over a link as it does at the station.

## Consequences

- One player can command several unattended stations' systems from the Computer Station or a link, as the Captain
  can from the chair; unlike the Captain, the computer never takes a console from a crew member, and gives each one
  back the moment its crew return.
- Every outcome is still the subsystem's: a follow order is the autopilot's, a beam's latch is the tractor system's,
  a shield's charge is the shield system's. The computer's claim grants permission to ask, never an outcome.
- ENGAGE ALL is started from the Computer Station or a link by holding WEAPONS (take Tactical first). Its own seats'
  leases at the Helm and Tactical return the computer's claims on those consoles, as a crew member's would, so the
  automation flies and fights and the computer watches it through `combat_status`.
- Taking a console a kept course holds ends that course rather than handing it over, since a lease cannot move
  between consoles (ADR-0100); the computer then sets its own.
- **Known gap.** A course the computer sets is flown under the computer session's FLIGHT claim, so it ends when that
  session's lease does: the player stands up from the Computer Station, or their link closes. The Captain's courses
  behave the same today (ADR-0132). Keeping a claimed course when its holder leaves needs `CourseKeeper` to seat
  itself at a Helm console for a claim, which is a follow-up, not done here.

## Verification

`ComputerConsoleClaimsTest` (domain) covers the yielding policy through the real protocol, bus and Helm bridge: an
unattended Helm claimed, flown, and handed with the stick to the helmsman who sits down; a crewed console refused,
including a watcher with no lease and a Conn pilot; the per-domain return; refusal and return when the computer is
down; the Captain preempting the computer and never the reverse; claims ending with the station's lease; no claims on
a match ship; and what the computer may claim at all. `ConsoleClaimsTest` still covers the Captain's policy unchanged.
`ComputerLinkTest` (application) covers the link over a real gateway: opening, every refusal (including a policy that
does not list the computer role, refused at stage 7), the watchdog's closes, renewal over 400 ticks, claims over a
link handed back to a helmsman, automation kept until the speaker asks and then stood down, a crew-attended console
costing no automation, and `ComputerConsoles`' states. Two seeded defects (no release on a crew lease; no aboard check
before a link's command) each fail those tests.

An independent review (a separate agent, same model family, briefed to treat the client as hostile, 2026-10-24) found
three gaps, each fixed and re-run:
- Automation could be stood down for a claim refused afterwards, such as on a match ship.
  `noYieldForAClaimThatWouldFail` covers it, and it fails with the guard seeded out.
- Each link's projections were kept for the server's life. `endedLinksAreForgotten` covers it, and the runtime now
  forgets them when the link closes.
- A request queued just before its player disconnected was still handled. It is now dropped. See [`docs/lumen.md`](../lumen.md).
