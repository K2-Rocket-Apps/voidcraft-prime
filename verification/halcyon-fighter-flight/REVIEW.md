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

## Playtest revision review status

The new exterior camera, handling and Method #2 revision (`946600db` through `f2ecbfc2`) still needs an independent
review. A fresh GPT-6.1 Sol reviewer was requested, but the tool returned a usage-limit error before
it performed any review. The camera author and implementing agent's own checks do not satisfy
AGENTS.md's separate-context review bar. Keep PR #530 draft and this gate open.

The owner subsequently required asking before any further subagent use. No new reviewer may be
started without that approval. Continuing the implementer's tests and inspection does not satisfy
or waive this separate-context gate.

The owner then explicitly authorized one review agent. GPT-6.1 Sol is reviewing the final Method #2
diff and GUI guard in a fresh context. Its outcome is pending; no other agent is authorized.

Implementer verification found and corrected a between-tick retake-tap loss, an incorrect camera
measurement namespace, and physical mass asymmetry in the refit. Focused regression execution
passed; final live/build evidence is tracked in the verification document. These are implementer
findings, not independent-review findings.
