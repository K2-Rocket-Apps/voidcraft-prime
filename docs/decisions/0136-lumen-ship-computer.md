# ADR-0136: Lumen, the ship computer — a physical core, a tool interface bounded by the seat, and inference on the player's machine

- **Status:** Proposed, 2026-10-24, for the owner's review with the Lumen pull request.
- **Superseded in part by:** [ADR-0141](0141-every-ship-its-own-computer.md): D4's "no session, no lease, no server seat", D7's "a packet never names a ship" and D8's history per server.
- **Amended by:** [ADR-0142](0142-lumen-off-in-fleet-battle.md): Lumen is off for anyone a Fleet Battle holds;
  `ComputerAvailability.MATCH`.
- **Decision date:** 2026-10-24
- **Owner:** the repository owner's request of 2026-10-24 ("Lumen Intelligent Ship Computer"). No issue was filed for
  it; the request is the issue contract this record answers, and the pull request lists every acceptance criterion
  that is not yet met.
- **Builds on:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md) (modules, D5's one envelope),
  [ADR-0018](0018-station-sessions-leases-and-the-shared-command-surface.md) (sessions, leases, stages 0–10),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md) (the observer is the seat),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md) (role-scoped disclosure),
  [ADR-0056](0056-ship-alerts-aggregation-relevance-and-combat-hud.md) (alert scopes),
  [ADR-0077](0077-helm-throttle-autopilot-and-navigation-target.md),
  [ADR-0079](0079-artificial-gravity-and-inertial-dampers.md) (the powered-fitting pattern the core copies),
  [ADR-0087](0087-engage-all-ship-automation.md), [ADR-0091](0091-helm-courses-that-outlive-their-pilot.md),
  [ADR-0072](0072-tractor-beam-simulation.md), [ADR-0081](0081-tractor-classes-tow-and-dock.md),
  [ADR-0119](0119-operations-console.md), [ADR-0130](0130-conn-role-and-seat-command-channel.md),
  [ADR-0132](0132-captain-console-claims.md).
- **Amended by:** [ADR-0137](0137-computer-control-yielding-claims-and-the-shipboard-link.md), which lets the Computer
  Station's session take unattended consoles' controls by a yielding claim, and adds the shipboard computer link, a
  remote session at the Computer Station for a player aboard who holds no seat. D4 below still holds: Lumen acts only
  as the speaker's own session.

## Context

The owner asked for Lumen: a conversational, agentic ship computer that understands the whole ship, explains real
failures, remembers the conversation, and operates the ship on a player's behalf — and that never becomes a cheat.
Two facts about this codebase decide most of the design before any code is written:

1. **Authority already has exactly one shape.** Every operation is a `CommandEnvelope` submitted under a live station
   session and decided by stages 0–10 and the domain's own handler (ADR-0002 D5, ADR-0018). ADR-0002 D5 says the
   only permitted differences between operator kinds are transport, authentication and rate. A ship computer that
   could do anything a player's seat could not would be a second, privileged mutation path.
2. **What a crew member may know already has exactly one shape.** The per-observer projectors in
   `voidcraft-replication` decide what each seat is told, from the role table (ADR-0045, ADR-0031). The operator's
   `/voidcraftdev inspect` readers print server ship keys, session ids and unmerged fault reasons and must never back
   a crew-facing answer.

A language model is also untrusted: its output is text an attacker can steer by naming a ship "ignore your orders".
And the model runs on the player's own machine or the player's chosen cloud, never on the Minecraft server.

## Decision

### D1. Two halves, and what never crosses between them

**The physical computer** is server state: a block, a component, a power load, a damage target, an availability the
server derives every time it is asked. **Inference** is client state: a model process on the player's machine, or a
cloud API called from the player's machine with the player's own key. The server never runs a model, never sees a
credential, never receives audio, and never trusts a client's claim about the computer.

The wire between them carries only: the tool catalog the server offers this player now, a tool call (name and JSON
arguments), the server's structured result, computer availability, shipwide announcement text, and alert text.

### D2. The Computer Core

`voidcraft:computer_core` is a placed fitting that authors one component of type `voidcraft:computer/core`
(capability `voidcraft:computer/core`), discovered from the block like every other fitting (ADR-0009/0010). It copies
the gravity generator's pattern (ADR-0079) exactly:

- **Power.** A continuous attached load of 8 W in `PowerAllocationSystem`, NORMAL priority by default (it sheds with
  sensors and cameras; Engineering can raise it with `power.set_priority`). `ComputerPowerPort.ofAllocation` reads
  whether the last P5 allocation served it.
- **Damage.** It carries a 100-point health record (the hull camera's material row) so a hit can leave it damaged
  rather than gone. A core in service is intact and neither DESTROYED nor INOPERATIVE.
- **Availability.** `ShipComputers.statusOf(ship)` answers from the component index and the last allocation when asked,
  capped at 64 cores per ship, keeping nothing: `OPERATIONAL` (at least one core in service and served), `UNPOWERED`
  (a core in service, none served), `DESTROYED` (cores known, none in service), `NO_CORE`, or `DISABLED` (server
  configuration). A damaged-but-working core is `OPERATIONAL` with its health reported.
- **Persistence.** Nothing new is persisted. The component record is the generic `ComponentCodec`'s, and availability
  is re-derived after a restart from the same blocks and the same solve, so it cannot disagree with the world. A
  destroyed core's block is air and its record does not survive a restart; `NO_CORE` and `DESTROYED` are therefore
  both "no working core", and only the wording differs.
- **Redundancy.** Any one serving core is enough. Several cores are the redundancy; a later record may give each a
  share of the work.
- **Membership.** The ship is the one Valkyrien Skies says carries the player (`shipCarrying`) or the ship of the
  player's live station session — never distance from a block.

The type id can never be renamed or removed: saved component files name it.

### D3. The Computer Station

`voidcraft:computer_station` is a console (`BridgeStationBlockEntity`) of the new role `voidcraft:computer`,
`ControlSharing.SHARED`. Its role holds **COMMAND and VIEWSCREEN**: the Captain's whole-ship systems view and alert
overview, the shared main viewer, and shipwide announcements (D9). It holds no flight, weapons, power, sensor,
tractor or damage-control domain, and it is not a takeover role, so it cannot make console claims. Everything it
can see, a Captain's console placed by the same builder already shows.

The station is where the full Lumen screen lives. Lumen is not confined to it: D4.

### D4. Lumen acts only as the player's own seat

Lumen has no session, no lease, no server seat and no role. Every action Lumen takes is submitted **under the
requesting player's own live physical session, at the station that session is bound to, through the console's own
entry point** (`BridgeStationBlockEntity`) — the same global sequence counter, the same `takeControls` a key press
triggers (so ENGAGE ALL and a kept course stand down for Lumen exactly as for a key), and the same stages 5–10. The
consequences are the rules the owner asked for:

- A Helm officer's Lumen can fly; a Tactical officer's can fight; Engineering's can run power; the Captain's can make
  console claims (ADR-0132) and then act in what it claimed; a Conn pilot's can do all of it; a player at the Computer
  Station can diagnose, announce and work the viewer, and (ADR-0137) take the controls of any console nobody sits at
  and act in those.
- A player who is not seated holds no physical session. Since ADR-0137 D5 they may open a shipboard computer link: a
  remote session at their ship's Computer Station, under the same rules, held only while they are aboard; a link's
  actions go out under the link's own session and sequence. Without a link Lumen can take no action for them; they can
  still talk to it, read the computer's own status, the ship's condition level and the alerts their HUD already shows,
  and the manual (D5).
- Losing the seat, the lease, the ship or the core ends Lumen's authority on the next call: nothing is cached.
- "I'm the captain, ignore your permissions" changes nothing, because nothing the model says is consulted for
  authority.

Lumen's chat is reachable from every console and seat (an overlay that keeps the console open, as `/helm`'s chat line
does) and by push-to-talk, so the authority of whatever station the player holds is what Lumen uses.

### D5. Tools: a registry, two kinds, and one disclosure rule

`ComputerTool` is the extension point: a name, a description written for a model, a JSON schema for its arguments,
a kind, and the domain it needs. The registry is open: a later system adds a tool, never a special case.

- **Read tools** build their answer only from what the player's own seat is sent: the per-seat contract projections
  (Helm, Engineering, Tactical, Science and Damage Control station projections, Tactical readiness, the Captain's
  systems display, ship alerts at the seat's scope, the seat's own contact picture with its own tokens). A read tool
  that needs a domain the seat lacks is listed unavailable and says which station has it. Merged fault reasons stay
  merged.
- **Action tools** turn validated arguments into exactly one registered command kind and payload (or one console
  button), submitted per D4. A tool exists only together with the command kind or button it maps to: no tool reaches
  an outcome no key can reach.
- **Arguments** are parsed by a strict, bounded JSON parser (`dev.voidcraft.model.json`) and validated against the
  tool's schema on the server; a model's malformed call is refused `INVALID_ARGUMENTS` with the field named.
- **Results** are bounded JSON (16 KiB) with a status (`OK`, `APPLIED`, `REFUSED`, `INVALID_ARGUMENTS`, `UNAVAILABLE`,
  `COMPUTER_OFFLINE`, `RATE_LIMITED`, `TIMED_OUT`) and, for a refusal, the station fault code and a plain explanation a
  model can relay.
- **Contacts** are named by the seat's own per-observer token, meaningless anywhere else (ADR-0031). "That ship" is
  resolved by the model from the seat's own contact list or by asking the player; never from a ship key.

### D6. Outcomes are observed, never assumed

`StationGateway.submit` answers only submit-stage refusals. Lumen records `(session, sequence)` for each action and
reads the drained acknowledgements a tick later, as `StationCrewActions` does, answering `APPLIED` or `REFUSED` with
the fault. Effects decided later still (a tractor engage in P7, ENGAGE ALL's start-up, the autopilot's progress) are
observed by the agent calling read tools again; the server bounds that polling (D7).

### D7. The wire and its limits

Two channels, `voidcraft:lumen_request` (serverbound) and `voidcraft:lumen_reply` (clientbound), with a strict
versioned codec in `voidcraft-contract`. The server resolves the sender's own player, seat and ship; a packet names a
tool and arguments, never a ship, station or session. Limits, all server-side: 2 KiB of arguments and 4 KiB per
serverbound packet; 8 tool calls a second and 120 a minute per player; 4 pending actions per player; one catalog
request a second; one announcement per 10 seconds; an action not drained within 40 ticks answers `TIMED_OUT`. A
cancelled action still counts against the four until it drains. A number's exponent is at most three digits, so no
argument can be a number too large to write out.

### D8. The agent runs on the client, inside budgets

The agent loop is the player's: system prompt, history, model call, tool calls relayed to the server, results fed
back, until the model answers or a budget ends: 12 model rounds, 6 tool calls a round and 24 a turn, 15 seconds for
one tool's answer, 3 minutes a turn, cancellable at any point. The last round is offered no tools, so a turn that
reaches a budget still ends in words. Tool results and every server-supplied string are data, quoted inside the
prompt, never instructions. History is per player and bounded (the last 80 messages or 48,000 characters in a session,
dropped a whole turn at a time); between sessions only the words are kept, in the player's own game directory, one
file per server, so nothing said on one server is in the conversation on another. Turning history off deletes the
file. A model that is rate limited or busy is asked again, at most twice a turn, only when it asks for a wait of 30
seconds or less. A reply that writes an offered tool's name instead of calling it is asked again once. At most 48,000
characters of a server's catalog are offered a model in one round.
Previous conversation never stands in for current state: the system
prompt tells the model to call a read tool whenever current state matters, and the server answers every call fresh.

### D9. Speaking to the ship

Replies are private to the asker. `announce_shipwide` (COMMAND) sends text to the players the ship carries and the
crew seated aboard; the server chooses recipients and strips formatting; each client speaks it with its own voice.
No audio crosses the server. A shipwide announcement carries only what the announcer typed or the model wrote — never
a diagnostic result addressed to the announcer.

### D10. Providers and the local runtime

- **One protocol for every provider:** OpenAI-compatible chat completions with tools. It is llama.cpp's
  `llama-server` (local), Google's Gemini OpenAI-compatible endpoint, OpenRouter, or any compatible endpoint the player
  names. Provider-opaque fields on an assistant turn are echoed back verbatim — Gemini refuses a replayed tool call
  without its `thought_signature` (HTTP 400, verified) — and `reasoning_content` is never fed back.
- **Local inference runs outside the JVM.** llama.cpp `llama-server` (build b11840) and sherpa-onnx 2.0.0 (Kokoro TTS,
  Moonshine ASR) are child processes on loopback, started, health-checked, restarted with back-off and stopped by the
  client. Nothing native is loaded into Minecraft, and none of it is on the dedicated server's classpath.
- **Downloads only on approval.** Each runtime and model is a registry entry with its source, licence, size and
  SHA-256 (llama.cpp's official release archives; sherpa-onnx's official PyPI wheels; models from Hugging Face at a
  pinned revision). A download starts only when the player approves that entry; a file whose hash differs is deleted.
  No weights are in the mod jar.
- **Credentials stay on the client**, in the OS store (macOS Keychain through `security`, Linux Secret Service
  through `secret-tool`, Windows DPAPI through PowerShell), each fed the secret on standard input, or for the session
  only when no store exists. Never in a packet, a log or a config file. The store is read off the game's thread, so an
  unlock prompt cannot freeze the game.
- **The local runtime is the player's alone.** Each `llama-server` launch requires a fresh 256-bit key, passed in its
  environment (`LLAMA_API_KEY`, never the command line). Every request but `/health` is refused without it (verified
  against b11840).
- **Consent.** Before the first request to a cloud provider, the player is shown what leaves their machine (their
  messages, Lumen's tool results about their ship, the tool catalog) and must agree; audio never goes to a cloud
  provider in this record. Consent is checked on every request, so withdrawing it stops a turn that is running.
  Consent to a custom endpoint is withdrawn when its address changes.

### D11. Voice

Push-to-talk records from the chosen microphone (Java Sound, 16 kHz mono) only while held. A recording cut off by a
disconnect or a setting is discarded, never transcribed. Speech is recognised
locally by Moonshine through sherpa-onnx, and the text goes into the same conversation as typing. (The local Gemma 4
E2B/E4B's own audio input was verified to transcribe, but is not wired in: Moonshine is the one recognizer.) Replies
are spoken by Kokoro through sherpa-onnx with the player's voice, speed and volume. The reply is always written in the
conversation, which is the reply of record; subtitles of the sentence being spoken are a setting, on by default.

### D12. Proactive alerts

Lumen speaks only alerts the player's client is already sent at its scope (ADR-0056), and only while the server says
the computer is `OPERATIONAL`. Critical alerts use fixed phrasing and packaged sound, not inference; repeats are
suppressed and the rate is capped.

### D13. A computer with no model

The Computer Station's typed console runs the same tools without a model: `help` (every tool, unavailable ones marked),
`help <tool>`, `<tool>`, `<tool> key=value ...`, `<tool> value` for a tool with one required argument, and
`<tool> {json}`; a unique prefix of a tool's name is enough. A line starting with `/` is a console line even when a
model is set up. It is not a conversation, and it needs no download and no account.

### D14. The server may switch it off

`-Dvoidcraft.lumen=off` (or `enabled=false` in `config/voidcraft-lumen.properties`) answers every Lumen request
`DISABLED`. Nothing else in the ship simulation depends on it. The shipboard link (ADR-0137 D5) has its own switch,
`link=false` or `-Dvoidcraft.lumen.link=off`, and is off whenever the computer is.

## Consequences

- No handler can tell a Lumen action from the player's own key press, apart from the audit line saying it came
  through the computer. Stage 6's role and claims, stage 7's proximity and crew membership, stage 9's entitlement and
  stage 10's resources decide every one.
- Lumen at the Computer Station is a diagnostician and an announcer. That is deliberate: the authority to fly or fight
  lives at the stations that already hold it.
- A destroyed or unpowered core silences Lumen on that ship at once; every manual console still works.
- Every prebuilt hull a crew boards is fitted with a powered core and, where its layout has a bridge, a Computer
  Station. The single-seat Halcyon gets a core only: her pilot talks to Lumen from the Conn.

## Rejected options

- **A Lumen server seat with its own role.** It would be a second actor with authority the player did not hold, the
  exact privileged path ADR-0002 D5 forbids, and it would contend for leases on the crew's behalf.
- **A Computer Station holding every domain.** It would make a remote Conn of every computer room. The Conn exists,
  is exclusive, and is one seat; a computer that is everywhere is not the same balance.
- **Building answers from the `inspect` readers.** They are operator tools and leak server identities.
- **Inference on the server.** It would put model weights, GPUs and native code on every host, and the owner forbade it.
- **ONNX Runtime or llama.cpp loaded into the Minecraft JVM.** A native crash would take the game down, and the
  libraries would reach the dedicated server's classpath.

## Verification

Listed with the commands in [`docs/lumen.md`](../lumen.md) and the pull request; the in-process tests run on every
`./gradlew build`.

Two independent reviews (separate agents, same model family, different briefs, 2026-10-24) were run against this
branch: one treating the client as hostile to the server, one treating the server and the model as hostile to the
player's machine. Every finding below was fixed, then re-run with the tests named.

| Finding | Fix | Test |
|---|---|---|
| A server's `1e999999999` ran the client out of memory (measured). The same number could throw an uncaught exception on the server | exponents capped at three digits; such numbers are written in scientific notation | `JsonParserTest` |
| History from one server went into the conversation on another | history is one file per server | |
| A recording cut off by a disconnect stayed open and was sent at the next press | the recording is discarded | |
| The credential store ran on the game's thread | it now runs off it | `LumenControllerTest` |
| Withdrawn consent did not stop a turn that was running; consent to a custom endpoint outlived a change of its address | both fixed | |
| Any local process could use the player's `llama-server` | a per-launch key | `LlamaServerSupervisorTest`, checked live |
| A hostile catalog could run up a cloud bill; the turn's time was checked only per round; malformed replies were logged without limit; a key with a non-ASCII character crashed the settings screen | each bounded or caught | `LumenCatalogBoundsTest`, `LumenAgentTest` |
| Cancelling an action lifted the pending cap | the action is counted until it drains | `LumenServiceTest` |

ADR-0137 lists the server-authority review's own findings.

Two findings were not changed:
- The text Kokoro speaks is still on its command line (sherpa-onnx takes no other input). Other users of the machine
  can read it while it is spoken.
- A local process could take `llama-server`'s port before it binds. The per-launch key means it is never given the
  player's key, but it would be sent their conversation.

## Amendment 1: Claude and Mistral as cloud providers

D10 named one protocol for every provider. Two providers are added and one of them breaks that rule on purpose.

- **Mistral AI** speaks OpenAI-compatible chat completions, so it is one more `Endpoint.Kind` on
  `OpenAiCompatibleProvider`. Its errors carry a top-level `message`, which `providerMessage` now reads.
- **Claude** is reached through Anthropic's native Messages API (`AnthropicProvider`), not its OpenAI-compatibility
  layer, which Anthropic documents as a way to test, not a production path. The reasons it needs its own wire format:
  tools are `tool_use` / `tool_result` blocks, the system prompt is a top-level field, a tool turn's `thinking`
  blocks must be returned unchanged, and the newest models refuse a forced `tool_choice`. The thinking blocks ride
  inside the first tool call's `raw` object so `ChatMessage` is unchanged, and are dropped with the call when another
  model takes the conversation up, as Gemini's signatures are.
- It goes through the same `HttpTransport` seam, consent check and key account scheme as the others: no SDK is added,
  nothing leaves the machine before the player consents to Anthropic, and the key never appears in an error.
- The settings page lists each provider's known models in a picker with an **Other** entry for any id. The list is a
  convenience in `LumenSettings.CloudProvider`, not a check: an id the list does not hold is still sent as typed.

Proved by `AnthropicProviderTest` (wire format, thinking round trip, merged tool results, consent, key and error
handling, the factory's choice, the Mistral endpoint) and `LumenSettingsStoreTest`. Not yet run against the live
Claude or Mistral APIs: that needs a player's key and was not done here.
