# Target lock UI

Issue #163 gives a Tactical operator one readable answer to "where does my lock stand, and why".
Before it, the whole lock state machine rendered as a single line of text in the corner of the screen
(`Lock 4 — locked (SUSTAINED) qual 80% acq 100% jam light`), on which being jammed, losing the
contact, and never having classified it looked identical. This page records what the component shows,
where each thing comes from, what the client is and is not allowed to do, and what has and has not
been verified.

![Every lock state, as drawn by the real component](../verification/issue-163-lock-ui/lock-states.png)

*Every state, drawn by `LockIndicator` in a real development client under Xvfb (software OpenGL).
The locks are synthetic — see [Verification](#verification) for exactly what that does and does not
show. The right-hand column has two frames frozen mid-animation (a lock settling, a lock being lost)
and one ring part-filled.*

## What the operator sees

One row per lock: an **acquisition ring**, a heading (`Lock 4 — locked`), a **quality meter** with its
percentage and a word, and — whenever the lock is not simply holding — a **reason** line, plus an
**interference** line when the suite is being jammed.

| Published `LockState` | Word | Ring | Meter and status |
|---|---|---|---|
| `UNLOCKED` | no lock | dim | empty, "no guidance" |
| `ACQUIRING` | acquiring | fills clockwise from `progressPermille` | empty, the progress as a percentage |
| `LOCKED` | locked | closed, and larger for a few ticks as it settles when acquired | filled to quality, the percentage and a word |
| `DEGRADED` | degraded | closed, warning colour, pulses | filled to quality |
| `BROKEN` | lost | **broken** (every other pair of segments missing), critical colour: brightest as the loss lands, then settles dimmer, and pulses | empty, "no guidance" |
| `RELEASED` | released | dim | empty, "no guidance" |

The progression uses the real `LockState` members and no vocabulary of its own. "No target" is
`UNLOCKED`, "lost" is `BROKEN`, and **"jammed" is not a state at all**: the server says a jammer
degrades and stalls a lock but never breaks one in a single tick (ADR-0040 D2), so jamming is a
*reason* a lock reads the way it does. "Tracking" a contact you have not designated is not a lock and
is not part of this component.

The quality number and the word beside it take the **meter's colour**, so a 30 % lock reads as a red
"30% weak" beside a red bar even though the lock is still `LOCKED` and the heading is green.

### Telling jammed, lost, and never-classified apart

Each committed `LockCause` maps to exactly one `CauseKind`, and the mapping is an exhaustive `switch`,
so a cause added on the server fails to compile here instead of silently reading as "fine". The three
cases the issue names are read as [`docs/dev-commands.md`](dev-commands.md#target-locks-inspect-lock)
already reads them for an operator:

| Reads as | Because the published row is |
|---|---|
| **being jammed** | cause `INTERFERENCE` |
| **contact lost** | cause `SIGNAL_LOST` or `KNOWLEDGE_LOST` |
| **not classified — scan deeper** | `ACQUIRING`, cause `PROGRESS`, progress `0`, **and** the contact's own tier is below `BETTER` |
| **track too weak to lock** | the same row on a contact scanned to `BETTER` or `DEEP`, or with the tier unknown |
| signal weakening | cause `QUALITY_FELL` (fell, but not to jamming) |
| degraded too long | cause `GRACE_EXPIRED` |
| holding for reacquisition | `BROKEN` with cause `RETAINED` and no remembered reason |
| lock ended | `EXPIRED`, `TARGET_GONE`, `RELEASED_BY_CREW`, `OBSERVER_RETIRED` |
| not designated (a deliberate release, still held for reacquisition) | `BROKEN` with cause `UNDESIGNATED` |

*Never classified* has no cause of its own. Below the acquire threshold the server decays progress
towards zero and reports `PROGRESS`, and ADR-0040 D1 sets that threshold (420) above what a basic-tier
detection can ever produce (400), so a row that gained nothing is the signature. **But it is the
signature of any too-weak track**, not only an unclassified one: a lock that breaks and reacquires at
the hold threshold (300) with progress in hand, and then holds quality between hold and acquire, decays
that progress to zero on a contact the crew knows well. Telling that crew to "scan deeper" would be
wrong, so the advice is only given when the contact's own scan tier, read from the *same report*
(the observer's own knowledge, so nothing new is disclosed), is below `BETTER`. Otherwise the text
says only that the track is weak. This leans on ADR-0040 D1's ordering of the two thresholds; if that
tuning is ever changed the `BETTER` boundary here needs revisiting.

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

### A cleared or changed designation reads as a deliberate release, not a lost lock

The server feeds a lock only while it is the seat's **designated** target; every other retained lock
is given quality zero and breaks (`LockSystem.advance`). Since Issue #182, that break carries its own
cause, `UNDESIGNATED`, distinct from a real signal loss: `LockSystemTest.undesignatingBreaksTheLock`
pins clearing a designation, and `switchingDesignationBreaksTheOldLockAsUndesignated` pins switching
it to another target. `RELEASED_BY_CREW` remains only for eviction, when a full seat gives up a lock
outright to make room for a new designation.

This UI reads `UNDESIGNATED` as its own `CauseKind`, shown as **"not designated"** at an idle rather
than critical tone, and `LockTracker` does not raise `LOCK_LOST` for it
(`LockTrackerTest.undesignatingRaisesNoLostCue`) — a crew that let go on purpose did not lose anything.
A genuine signal loss, a jammed-out lock, and a knowledge loss are unaffected and still report their
own causes.

### Which contact the lock is on

The lock indicator's heading names the contact by its number (`Lock 4 — locked`). Since ADR-0066 D4 the
console's lock section also opens with **On `> #4`** — the designated contact, labelled exactly as every
tag, plot entry and viewscreen labels it — and the one-line `TargetStatus` read-out (`> #4 HOSTILE ·
locked 80% · 1.2 km  bearing 45°  closing 20 m/s`) appears in the Tactical View mode and on the main
viewscreen. With no designation it reads `NO TARGET`, never an empty lock.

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
- The quality bands (weak below 40 %, fair from 40 % to under 70 %, strong from 70 % up) are
  **presentation bands, not the server's thresholds**. Those are tuning the client is never sent, so
  the UI does not claim to know where a lock will degrade.

Tests that pin this: `LockTrackerTest.theClientNeverAdvancesALockOnItsOwn`,
`aHeldLockDoesNotDecayByItself`, `thePublishedValuesBeatAGuess`, `theNumberIsNeverEasedOnlyTheBar`,
`ScienceClientStateLocksTest.tickingNeverAdvancesALock`, and
`LockIndicatorPresentationTest.thePublishedStateWinsOverAGuess`. While this was developed they were
checked by a one-off mutation run (23 deliberate breaks of the logic, for example making `advance`
promote a full acquisition to `LOCKED`, each of which turned a test red). That run is a development
check and is not committed as a test.

## Motion and accessibility

Motion is restrained — instrumentation, not a light show. Three things move: the ring fills during
acquisition, it settles for 8 ticks after a lock is acquired, and a lost lock's ring decays for 12
ticks. Warning and critical locks pulse between 60 % and 100 % brightness once a second. Ring and
meter ease at the client tick rate (20 Hz), not per frame.

| Setting | Effect |
|---|---|
| `motionReduced` | no easing, no settle, no decay — the published value is shown at once; the pulse is steady |
| `flashReduced` | the pulse is steady |
| `colorSafePalette` | Okabe–Ito hues; low and high quality also differ in luminance, so the ramp survives losing hue |

Removing motion never removes information: the state word, the reason, the quality number, and the
jamming band are drawn identically either way. Colour is never the only channel.
`AccessibilityConfig.motionReduced` was declared ahead of an effect that would read it; the lock
indicator is one.

![The same rows with the colour-safe palette](../verification/issue-163-lock-ui/lock-states-colour-safe.png)

One limit visible in the colour-safe capture: *degraded* (orange) and *lost* (vermilion, dimmed) are
close in hue. That is the same orange/vermilion pair `AlertPalette` already uses, and here they are
told apart by the word ("degraded" against "lost") and by the ring's shape, not by colour: since
Issue #216 a lost lock's ring is drawn broken (`RingMode.BROKEN`, `LockIndicatorLayout.brokenGap`),
where a degraded one is closed.

## Where it lives, and who uses it

| Piece | Module | Role |
|---|---|---|
| `LockIndicatorPresentation`, `LockIndicatorLayout`, `LockPalette`, `LockArc`, `LockMotion`, `LockTracker`, `LockCue` | `voidcraft-client` | pure and engine-agnostic: every decision, all unit-tested |
| `LockPanel` | `voidcraft-client` | how many rows a bounded console panel fits, and what it says about the rest |
| `LockIndicator` | `voidcraft-adapter-fabric-client` | draws a `Track` into any `GuiGraphics` at any origin |
| `ScienceClientState` | `voidcraft-adapter-fabric-client` | feeds reports to the tracker, owns the tick clock and the cue sink |
| `ScienceHud` | `voidcraft-adapter-fabric-client` | the corner readout: one caller |
| `TacticalConsolePanel` / `TacticalConsoleScreen` | `voidcraft-adapter-fabric-client` | the Tactical console: the other caller |

`LockIndicator` draws and does not decide: which words, colours, ring mode, segment count, meter fill,
pulse, and row height all come from the pure classes and are unit-tested, including that a fully
settled ring's real squares land inside their own row. What remains in the renderer is placing those
answers and calling the engine, which is verified only by the screenshots below.

There is no separate "shared UI module" in this repository. Engine-agnostic derivation lives in
`voidcraft-client` and drawing lives in `voidcraft-adapter-fabric-client`, so that split *is* the
shared component. `LockIndicator.render(graphics, font, x, y, track, tick, config)` owns no screen
position and returns the height it used, so a caller places it at its own origin and stacks rows by
that height; it is laid out to `LockIndicator.WIDTH` (184 px).

**Both callers exist.** The corner HUD (`ScienceHud`, which already calls itself the "Science and
Tactical corner readout") draws down the screen edge from `(6, 6)`; the Tactical console draws the
same rows inside a 204×196 panel. Neither owns the component and neither has a copy of it: the
words, colours, ring, meter, easing and row heights come from the same `voidcraft-client` classes,
and both read the same `ScienceClientState` tracker, so the two surfaces cannot disagree about a
lock.

That is checked rather than asserted. `LockIndicatorConsumersTest` enumerates the callers: exactly
two files draw a lock row and both do it by calling `LockIndicator.render`, exactly two read
`ScienceClientState.locks()`, and the console's own panel names none of the indicator's internals —
so a third surface that copied the drawing code instead of calling it fails the build.
`TacticalConsolePanelTest` drives the console's own drawing through a recording surface and pins
what lands on the panel: the rows, their order, their stacking, the empty and overflow lines, and
that nothing is drawn past the panel's padding. The screenshots in
[`verification/issue-163-lock-ui/`](../verification/issue-163-lock-ui/README.md) show that same
panel code drawing locks the authoritative `LockSystem` produced.

### The Tactical console

![The Tactical console panel, drawing locks the real lock system produced](../verification/issue-163-lock-ui/tactical-console.png)

*Acquiring, locked, and degraded-and-jammed, in a real development client. Every number in the
shot came out of the authoritative `LockSystem` and the real wire codec, not out of a literal —
see [Verification](#verification).*

`voidcraft:tactical_console` is a third physical bridge console block beside Helm and Engineering.
It is the *same* `BridgeStationBlock` class, constructed with `StationRoles.TACTICAL` and
`ControlSharing.SHARED`, and the same `BridgeStationBlockEntity`: binding, seating, refusal and the
alert light are shared code with Helm's and Engineering's, not a reimplementation of them, and that
is the reason to expect them to behave the same rather than evidence that they do. What is checked:
`CascadeClientPresentationTest` reads the Tactical console's status array out of the shipped encoder
through a whole cascade and holds it to reporting the same ship condition Helm's console reports,
tick for tick; `ConsoleStatusWidthTest` holds every console menu to the one status-array width the
block entity really syncs. What is not: nobody has placed one on a ship in a running world —
`scripts/station-binding-smoke.sh` still places only Helm and Engineering.

Sharing rather than exclusive: `EXCLUSIVE` exists for Helm's single flight token, and a designation
and the locks it produces are per observer, so two Tactical seats do not contend.

Sitting at it is what makes a player a sensor observer (`SensorObserverSync` reconciles observers
against open station sessions), which is why closing the screen leaves the seat — otherwise the
server would keep publishing this seat's locks to somebody who walked away.

The panel shows this seat's locks, in the order the server sent them, and one line for the suite's
own interference band when it has anything to say. It shows nothing else, and that is the scope
line rather than an unfinished state:

- **Tactical's information design is #162.** The contact list, the firing solution, the weapon and
  point-defense surface, and the designation command belong to that issue. This panel is the frame
  they arrive in.
- **Its menu carries two integers**, `present` and the ship's alert level. The locks do not travel
  through it: they arrive per observer on `voidcraft:science_report`, already filtered by the server
  to what this seat knows, and a `ContainerData` is a per-hull channel open to whoever is standing
  at the block. Republishing locks through it would be a second, wider path to facts the narrow one
  already delivers correctly.
- **There is no command surface.** Designating needs a target to name, which needs the contact list
  this panel does not draw yet. A button with nothing to point at would be inventing a command path
  rather than building one.

**Update (Issue #162):** the Tactical console now designates. Its "Next target" and "Release"
buttons submit `TARGETING_SELECT` and `TARGETING_RELEASE` through the station pipeline, and the
panel described here has been replaced by the nine-section console in
[`tactical-console.md`](tactical-console.md). That console still draws the designated contact's lock
with this same `LockIndicator`. The paragraph below is kept as the record of what was true when
Issue #163 merged: *nothing in the game designated a target yet*, because `TARGETING_SELECT` had a
handler (`TargetSelectionHandler`, Issue #36) and no sender.

A console panel is a fixed rectangle and a seat may hold up to `LockProjection.MAXIMUM_PER_OBSERVER`
(16) locks whose rows differ in height, so what fits is a real decision and `LockPanel` makes it,
unit-tested: rows keep their published order, a row is never half-drawn, a line is reserved for the
count of what did not fit before the rows are fitted, and a seat holding nothing reads "no locks
held" rather than as an empty panel. A console with no ship reads "NO SIGNAL", which comes from the
block entity clearing its status array when it is bound to nothing.

### The audio hook

`LockTracker` raises a `LockCue` through a `LockCueSink` on a **published transition**, never a
prediction:

| Cue | Raised when |
|---|---|
| `LOCK_ACQUIRED` | a published `ACQUIRING` is followed by a published `LOCKED` for the same contact — including after a reacquisition, which converts through `ACQUIRING` again |
| `LOCK_LOST` | a published `LOCKED` or `DEGRADED` is followed by a published `BROKEN` — **except for a deliberate release** (cause `UNDESIGNATED`, see above), which is not a loss |

And deliberately not raised for: a lock **first seen already held** (joining a game is silent), a
degraded lock **recovering**, an **acquisition dying** (it never was a lock), the `RETAINED` ticks after
a loss, or a lock that simply **vanishes** from the report.

Cues are dispatched **after** the whole report has been committed to the tracker, so a sink that looks
back at it sees the complete picture. A sink that throws does not tear the tracker or cost the crew
the cues after it: every cue is still delivered and the first failure is rethrown once they have been
(`LockTrackerTest.aThrowingSinkDoesNotTearTheTracker`).

`ScienceClientState.setLockCueSink` is the registration point and defaults to a sink that ignores
every cue. The sample is the combat audio pass's — see [`combat-audio.md`](combat-audio.md).

## Dependencies, and what was decided without them

Issue #163 lists three dependencies:

- **UI visual language (#148)**, open, supplies the palette and state vocabulary. `LockPalette`
  follows the `AlertPalette` / `ShieldImpactPalette` pattern in the meantime; folding it into a shared
  palette is a change to that one file.
- **Tactical console information design (#162)** decides what Tactical shows. It embeds this
  component for the designated contact's lock; see [`tactical-console.md`](tactical-console.md).
- **Combat audio pass (#168)**: its first pass (PR #181) is merged and deliberately shipped without
  these cues, and #168 is still open. It now owes the two samples and the sink.

## Verification

Run: `./gradlew build` under Java 17, which is what CI pins (the default JDK 21 on some hosts fails
dependency verification on an unpinned `lwjgl` and needs the 17 toolchain instead).

What was checked by a **real client**, in
[`verification/issue-163-lock-ui/`](../verification/issue-163-lock-ui/README.md):

- The development client boots with this change under Xvfb with llvmpipe software OpenGL, and
  `LockIndicator` draws.
- **Real font metrics**: the widest string a row can show is `not classified — scan deeper`, 149 px
  wide, whose right edge is 179 px from the row's origin. `WIDTH` is 184, so nothing overflows in
  English. Every other string is shorter, so a longer translation is the only thing that could.
- Screenshots of every state with the default and the colour-safe palette, and a clip of an
  acquisition completing, being jammed, and being lost.
- **The Tactical console panel, drawing locks the authoritative `LockSystem` produced** —
  acquiring at a real 17 %, locked at a real 90 %, degraded and jammed with a real `SEVERE` band,
  lost as a deliberate release, no locks held, and no signal. Those rows were not typed: each one
  came out of a knowledge ledger, a designation, the real lock system ticked, the production report
  path, and the real wire codec, inside the running client. The server and client state behind
  every row in the shot is logged beside it in `tactical-console-state.txt`.

And by an end-to-end test with no client in it,
`LockPublicationEndToEndTest` (`modules/voidcraft-bootstrap/src/test`): the same real pipeline —
ledger, designation, `LockSystem`, `ScienceReplicationHook.reportOf`, `ScienceProjectionCodec`,
`LockTracker` — asserted through acquisition, a jammer, and a release, including that the client
never advances a lock of its own and that both surfaces read one tracker. Its assertions were
checked by mutation: removing the designation, the jammer, or the release each turns a test red.

**What that does not prove.** Nobody has yet stood at a Tactical console *in a world*, on a ship
whose own sensor suite detected another hull, and watched a lock acquire. Nobody can yet: as above,
no sender for `TARGETING_SELECT` exists in the game, so there is no way to designate a target from
inside a world at all, and a lock nothing can start is a lock nothing can watch. Closing that needs
a designation surface (#162) and a sensor array the dev fixture rig does not install (#135 builds
out the rest of the bridge); both are outside this issue, and neither is a gap in this component. The `lock-states*.png` captures and the clip still show **synthetic** rows,
and only the Tactical captures show server-produced ones. Also unverified: any GUI scale other
than 2 and any window size other than 1280×720; a longer translation; how the pulse and the 20 Hz
easing *feel* on real hardware (everything here is software-rendered); and the settle, decay, and
ring size, which are tunables nobody has played with. The audio sample is still #168's.

- Text is built when the published lock changes and kept on the track, so a frame between changes
  builds none of *our* `Component`s; vanilla's own text layout still allocates per drawn string, as
  `ScienceHud`'s other lines always did.
