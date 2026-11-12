# Independent review record

Separate agent contexts reviewed server authority/input lifetime, client lifecycle and camera,
the discovered Halcyon fit, crew save migration, and integration with develop. The final integration
reviews used GPT-6.1 Sol. This is a record of findings and corrections, not a claim of independent
human playtesting or a cross-model review.

| Finding | Correction and verification |
|---|---|
| Repeating Take on the same lease could disarm held-input expiry | Preserve that lease's deadline; `SeatInputStateTest` exercises the sequence |
| Pending neutral followed by refused navigation could discard the stop | Cancel active fighter demand before the new explicit order, even when it is refused |
| Returning to capital retained fighter assists | Emit the destination profile's neutral intent; inspect authoritative hover in the live run |
| Held fighter W could become capital pitch | Require all capital axis keys to be released before accepting fresh input; live held/fresh-W beats |
| SCANCODE bindings lacked physical state; repeat events could rearm after focus loss | Track actual press/release and ignore repeats for rearming; physical SCANCODE and focus beats |
| Vanilla third-person/F5 could move requested first-person outside the chair | Own first-person while fighter flight is active and restore the prior option on exit |
| Direct seat changes inherited camera state | Reset on seat identity change; reviewer checked reset and perspective recapture ordering |
| Camera roll conventions were easy to invert | Review checked the forward/up basis against mapped Minecraft Camera bytecode; rendered quaternion checks |
| Physical assertions froze rotation and misunderstood legacy Down | Include block inertia and rotation; test hover descent against its actual climb target |
| Adding assist fields changed reflected saved crew records | Write schema 2, read bounded schema 1 bytes with additions defaulted off; genuine frozen v1 fixture and all v2 flag combinations |
| Lumen could accept autopilot and then lose it to the old fighter deadline | Cancel queued/held input through the same chair before the computer order; three regressions and live HOLD-after-deadline probe |
| At low FPS, catch-up ticks replaced a frame's mouse sample with neutral before server coalescing | Cache one sample through the frame's tick batch; seven mouse tests cover reuse, next-frame neutral, late events, zero-tick frames and reset |

The reviewer reread the final camera, capital transition and Lumen handoff fixes. Focused input-state
verification ran 14 tests successfully. Full-suite and live results are recorded separately in
[`docs/halcyon-flight-verification.md`](../../docs/halcyon-flight-verification.md).

A separate GPT-6.1 Sol review checked the low-FPS fix against mapped Minecraft frame/mouse ordering,
all reset paths and the existing packet deduplication/heartbeat. It found no material issue. The reviewer
also checked the latest Lumen change at develop `820258dc`: the Conn still supplies its own NAVIGATION
authority for HOLD and retains the chair's input cancellation path. The typed probe needs the new
fourth `computer` argument, zero for server-resolved identity. Runtime integration is recorded separately.

Review preserved the new upstream Halcyon computer core, its power assertion, the existing authority
pipeline and the prerequisite split for #439–#441. It did not qualify the larger capital hulls, physical
mouse hardware, reference GPU performance, the entire legacy combat scenario, or inaccessible VSW footage.

## Method #2 and comparison review

The owner explicitly authorized one further code-review agent. That GPT-6.1 Sol context reviewed
`820258dc..4f42c44c`, found the dropped brief F10 press in capital mode, and confirmed the correction
in `4ef10417`. The r13 live regression passed. No other concrete defect was found in that review.

The same reviewer then inspected the six-style comparison slice at `fd7ddc5c`, without running Gradle
or changing files. It found one P2: comparison chair #2 saved X/Z changes into normal Method #2
preferences. The correction distinguishes comparison chairs explicitly, and `FighterAssistsTest`
first reproduced the failure, then passed with all six comparison choices isolated. Normal Method #2
persistence still passes. The combined focused tests, client compilation, format and source architecture
passed in 57 s. The reviewer found no further concrete issue in quaternion/drone steering, cursor routing,
equal hulls, boarding/cleanup ownership or capital/system-key compatibility.

The implementer's observation-only live diagnostic separately traced failed re-entry to a stale server
sneak flag after the synthetic exit key. Minecraft sends mounted sneak in vehicle-input packets, while
its unmounted `wasShiftKeyDown` cache is unchanged. The next empty-hand use therefore opens the orientation
editor. A normal vanilla sneak-state packet at the fighter dismount boundary now resynchronizes the
actual vanilla binding. Actual re-entry qualification of that correction is pending.

Source review does not qualify subjective mouse feel, a reference GPU, inaccessible VSW footage or the
broader capital/Cosco acceptance. Final live/build results remain in the verification document.

The same authorized reviewer subsequently identified generated Drone/Aim steering cancelling a new
Lumen order with the existing pilot lease. The follow-up yields before the local typed/voice request
is sent and also observes authoritative autopilot status. Only a fresh physical key edge or relative
mouse event retakes manual flight; retained targets and frame-cached axes cannot. Four new handoff
tests and the existing steering/input regressions, client compile, format and source architecture
passed in 36 s. Live confirmation is pending. No additional reviewer was spawned.
