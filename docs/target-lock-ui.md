# Target lock UI

Issue #163 gives a Tactical operator one readable answer to "where does my lock stand, and why".
Before it, the whole lock state machine rendered as a single line of text in the corner of the screen
(`Lock 4 — locked (SUSTAINED) qual 82% acq 100% jam LIGHT`), on which being jammed, losing the
contact, and never having classified it looked identical. This page records what the component shows,
where each thing comes from, what the client is and is not allowed to do, and what has not been
verified.

## What the operator sees

One row per lock: an **acquisition ring**, a heading (`Lock 4 — locked`), a **quality meter** with its
percentage and a word, and — whenever the lock is not simply holding — a **reason** and a **jamming**
marker on a second line.

| Published `LockState` | Word | Ring | Meter |
|---|---|---|---|
| `UNLOCKED` | no lock | dim | empty, "not guiding" |
| `ACQUIRING` | acquiring | fills clockwise from `progressPermille` | empty, "acquiring 34%" |
| `LOCKED` | locked | closed, settles in when acquired | filled to quality |
| `DEGRADED` | degraded | closed, warning colour, pulses | filled to quality |
| `BROKEN` | lock lost | closed, critical colour, decays to a steady red | empty, "not guiding" |
| `RELEASED` | released | dim | empty, "not guiding" |

The progression uses the real `LockState` members and no vocabulary of its own. "No target" is
`UNLOCKED`, "lost" is `BROKEN`, and **"jammed" is not a state at all**: the server says a jammer
degrades and stalls a lock but never breaks one in a single tick (ADR-0040 D2), so jamming is a
*reason* a lock reads the way it does. "Tracking" a contact you have not designated is not a lock and
is not part of this component.

### Telling jammed, lost, and never-classified apart

Each committed `LockCause` maps to exactly one `CauseKind`, and the mapping is an exhaustive `switch`,
so a cause added on the server fails to compile here instead of silently reading as "fine". The three
cases the issue names are read as [`docs/dev-commands.md`](dev-commands.md#target-locks-inspect-lock)
already reads them for an operator:

| Reads as | Because the published row is |
|---|---|
| **Being jammed** | cause `INTERFERENCE` |
| **Contact lost** | cause `SIGNAL_LOST` or `KNOWLEDGE_LOST` |
| **Track too weak to lock — classify the contact** | `ACQUIRING`, cause `PROGRESS`, progress `0` |
| Signal weakening | cause `QUALITY_FELL` (fell, but not to jamming) |
| Degraded too long | cause `GRACE_EXPIRED` |
| Holding for reacquisition | `BROKEN` with cause `RETAINED` and no remembered reason |
| Released | `EXPIRED`, `TARGET_GONE`, `RELEASED_BY_CREW`, `OBSERVER_RETIRED` |

*Never classified* has no cause of its own. Below the acquire threshold the server decays progress
towards zero and reports `PROGRESS`, and a bare unclassified detection always sits below that
threshold (420 against a basic ceiling of 400, ADR-0040 D1), so a row that gained nothing is the
signature. It is also what any too-weak track looks like — range, aspect, and age can produce it
too — so the text says "track too weak" and tells the operator what to do, rather than claiming the
contact is unclassified.

**Jamming has a second, independent channel: the `InterferenceBand`.** It is shown whenever it is not
`NONE`, in warning colour for `LIGHT` and critical for `MODERATE` and `SEVERE`. The band says how
hard the suite is being worked; the cause says whether that changed the outcome. A jammer that has not
yet mattered is still felt, and is not blamed for anything it did not do.

### Why the client remembers one thing

After the tick a lock breaks, the server overwrites its cause with `RETAINED`, so the *reason* for the
loss is on the wire for a single tick. The tracker keeps the loss cause it saw go by and the readout
keeps saying "contact lost" through the reacquisition window. A client that first sees a lock already
retained does not know why it broke and says only "holding for reacquisition"; it does not invent one.
The memory ends when the lock starts acquiring again, and a fresh committed cause always outranks it.

## What the client may and may not do

The lock is authoritative and already committed. The client animates between published values and
never advances a lock itself. Concretely:

- **`LockTracker.accept`** takes a published report and is the *only* thing that changes what a lock
  is: its state, its cause, its published numbers, and whether a cue is raised.
- **`LockTracker.advance`** runs every client tick and moves only the *displayed* ring and meter
  towards the published numbers. It cannot change a state, cannot raise a cue, and a displayed value
  only ever closes on its target, so the display can lag the server but never lead it. A lock that
  says `ACQUIRING` at 1000 permille stays `ACQUIRING` however long the client waits.
- **Every number and word is the published one.** Quality reaches the client quantised to 100
  permille on purpose (`LockProjector.quantise` closes a jamming-strength leak), so the percentage is
  never finer than that and is never eased; only the *bar* eases. Nothing in the UI widens what
  `LockProjection` already disclosed, and it names no target — `LockProjection` cannot carry one.
- The quality bands (weak below 40 %, fair below 70 %, strong above) are **presentation bands, not the
  server's thresholds**. Those are tuning the client is never sent, so the UI does not claim to know
  where a lock will degrade.

Tests that pin this: `LockTrackerTest.theClientNeverAdvancesALockOnItsOwn`,
`aHeldLockDoesNotDecayByItself`, `thePublishedValuesBeatAGuess`, `theNumberIsNeverEasedOnlyTheBar`,
and `LockIndicatorPresentationTest.thePublishedStateWinsOverAGuess`. The first was checked by mutation:
making `advance` promote a full acquisition to `LOCKED` turns it red.

## Motion and accessibility

Motion is restrained — instrumentation, not a light show. Three things move: the ring fills during
acquisition, it settles for 8 ticks after a lock is acquired, and it decays for 12 ticks after a loss.
Warning and critical locks pulse between 60 % and 100 % brightness once a second.

| Setting | Effect |
|---|---|
| `motionReduced` | no easing, no settle, no decay — the published value is shown at once; the pulse is steady |
| `flashReduced` | the pulse is steady |
| `colorSafePalette` | Okabe–Ito hues; low and high quality also differ in luminance, so the ramp survives losing hue |

Removing motion never removes information: the state word, the reason, the quality number, and the
jamming band are drawn identically either way. Colour is never the only channel. `motionReduced` was
declared in `AccessibilityConfig` ahead of an effect that would read it; the lock indicator is one.

## Where it lives, and who uses it

| Piece | Module | Role |
|---|---|---|
| `LockIndicatorPresentation`, `LockPalette`, `LockArc`, `LockMotion`, `LockTracker`, `LockCue` | `voidcraft-client` | pure and engine-agnostic: every decision, all unit-tested |
| `LockIndicator` | `voidcraft-adapter-fabric-client` | draws a `Track` into any `GuiGraphics` at any origin, and decides nothing |
| `ScienceClientState` | `voidcraft-adapter-fabric-client` | feeds reports to the tracker, owns the tick clock and the cue sink |
| `ScienceHud` | `voidcraft-adapter-fabric-client` | the corner readout: today's caller |

There is no separate "shared UI module" in this repository. Engine-agnostic derivation lives in
`voidcraft-client` and drawing lives in `voidcraft-adapter-fabric-client`, so that split *is* the
shared component. `LockIndicator.render(graphics, font, x, y, track, tick, config)` owns no screen
position, so a Tactical console screen adopts it by calling the same method with its own origin and
stacking rows by the height it returns. **No Tactical console screen exists yet** (#135 builds the
console blocks, #162 designs what Tactical shows), so the corner readout — which `ScienceHud` already
describes as the "Science and Tactical corner readout" — is the only surface using it today. Adoption
by the console is that issue's layout work, not this one's.

### The audio hook

`LockTracker` raises a `LockCue` through a `LockCueSink` on a **published transition**, never a
prediction:

| Cue | Raised when |
|---|---|
| `LOCK_ACQUIRED` | a published `ACQUIRING` is followed by a published `LOCKED` for the same contact — including after a reacquisition, which converts through `ACQUIRING` again |
| `LOCK_LOST` | a published `LOCKED` or `DEGRADED` is followed by a published `BROKEN` |

And deliberately not raised for: a lock **first seen already held** (joining a game is silent), a
degraded lock **recovering**, an **acquisition dying** (it never was a lock), the `RETAINED` ticks after
a loss, or a lock that simply **vanishes** from the report (a crew releasing their own lock cannot be
told from any other release on the wire).

`ScienceClientState.setLockCueSink` is the registration point and defaults to a sink that ignores
every cue. The sample is the combat audio pass's — see [`combat-audio.md`](combat-audio.md).

## Dependencies, and what was decided without them

Issue #163 lists three dependencies, none of which has landed:

- **UI visual language (#148)** supplies the palette and state vocabulary. `LockPalette` follows the
  `AlertPalette` / `ShieldImpactPalette` pattern in the meantime; folding it into a shared palette is
  a change to that one file.
- **Tactical console information design (#162)** is the main consumer — see above.
- **Combat audio pass** fills the cues — see above.

## Not verified

- **Nothing here has been seen on a screen.** The ring, meter, and text are drawn by
  `LockIndicator`, which needs a live GL context; the environment this was built in has none, and
  `scripts/client-smoke.sh` boots a client but never puts a lock in front of it. Every *decision* the
  renderer makes — which segments are lit, where each sits, which colour, which string, how full the
  meter is — is covered by unit tests, but layout, overlap at small GUI scales, and legibility are
  not. The issue asks for a clip of an acquisition completing, a lock being jammed, and a lock being
  lost, with screenshots of each state; **that has not been made** and is the outstanding manual
  check. The quickest way to make it is a dedicated server with `/voidcraftdev` locks against a
  jammer fixture, watched from a client.
- The 8-tick settle, 12-tick decay, and ring size are tunables nobody has watched.
- Text is built once per published change, so a steady frame allocates none of *our* objects; vanilla's
  own text layout still allocates per drawn string, as `ScienceHud`'s other lines always did.
