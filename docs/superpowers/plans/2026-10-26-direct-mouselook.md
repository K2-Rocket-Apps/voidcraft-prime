# Direct Mouselook owner-decision implementation

Execute inline. The owner authorized implementation and supplied the complete requirements in
[the control contract](../../halcyon-control-contract.md); no further design approval is needed.
Continue PR #530/#437/#308, preserve #283 and #439–#441 boundaries, do not merge.

- [x] Preserve the exact owner specification in a permanent document and link it from AGENTS.md/issues.
- [ ] Calibrate relative mouse response to Minecraft's own look units; preserve zero next-frame demand,
  full inversion, physical rate braking and the server-owned actuator path.
- [ ] Adopt Space/C, X dampeners, Ctrl physical brake and a separate rebindable hold-to-exit key.
  Reserve Shift without accidentally triggering vanilla or seat dismount; boost is documentation-only,
  explicitly deferred by the owner. No boost action or placeholder key handler.
- [ ] Preserve custom bindings and migrate the prior untouched default trio once. Retain brief toggle
  presses that fall between ticks. Update hints and saved preferences without persisting input state.
- [ ] Retain and document practical existing Conn weapon, target, shield, power, throttle and computer keys.
- [ ] Extend the live harness for diagonal movement, drift while turning, both damping states, Shift
  without dismount, the new keys, rebinding, GUI focus, camera modes, power-dead exit and multiplayer.
- [ ] Run focused verification, the real Halcyon and full build. Retain exact source/evidence; update PR/issues.
- [ ] Independent review remains blocked by the agent tool usage limit; do not claim it occurred.
  The owner now requires asking before any further subagent use. Do not spawn one without that approval.

Baseline history: r7 passed108/108 before the new cameras/handling. r9 passed128/130, with camera,
loop and retake passing but two observation timing failures. r10 passed every available check up
to dead-plant exit; its fixed destruction box missed the new fourth reactor. Correct the fixture's
destruction bounds, never make the judge accept a powered exit as a dead-plant test.

The owner's no-auto-level choice supersedes all earlier pending inverted-neutral notes. Physics
still imposes finite stopping time; neutral input must immediately request zero rotation rather than
leaving a cursor-position turn or snapping angular velocity.
