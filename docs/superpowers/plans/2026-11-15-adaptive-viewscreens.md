# Adaptive viewscreens implementation plan

> Use superpowers:executing-plans for inline implementation with test-first verification.

**Goal:** Implement issue #626's coverage-selected native hull-camera pictures and bounded GPU fallback.
**Architecture:** Keep the existing two pooled targets, one pass per frame and scheduler share. Separate
logical overlay dimensions from exact 16:9 picture pixels. Preserve intentional panel stretching: world
and overlay use the same aspect and UVs. Consumers submit demand into existing authorized panel candidates.
**Tech stack:** Java 17, Fabric 1.20.1, LWJGL, JUnit 5, Gradle.
**Spec:** GitHub issue #626, prerequisite #625 (closed), docs/viewscreen.md and ADR-0060/0065/0083/0092.

## Global constraints

No authority, packets or simulation changes; no scheduler rate increase; diagnostic off is authoritative.
Caps: 512x288, 768x432, 1280x720, 1920x1080, 2560x1440, 3840x2160. No unconditional 4K allocation.
Real-GPU validation and owner experience acceptance remain mandatory for issue closure; this host has no GPU.

## Review focus

- Non-integral overlay scaling at native 1080p/1440p in all three layouts.
- Allocation failure with no previous picture; repeated failures cannot retry every frame.
- Profile lowering when slots are idle or passes are disabled must release excess memory.
- GUI coverage must use framebuffer pixels and prioritize its existing authorized candidate.
- Secondary effect viewport must use picture dimensions rather than retained texture capacity.

## Task 1: Picture selection

- [ ] Add tests proving exact preset sizes for 9x4, 16x8, 12x4, 48x27, low coverage and all layouts.
- [ ] Run ViewscreenImageTest and observe the missing adaptive behavior fail.
- [ ] Separate explicit pixel dimensions from Layout; add coverage selection using preset rungs and custom cap.
- [ ] Resolve hardware limits to supported lower preset dimensions; test 2048 and 4096 limits.
- [ ] Run focused client graphics/viewscreen tests.

## Task 2: Pool and consumers

- [ ] Add and run failure/retry/reconfiguration policy tests and GUI demand priority tests.
- [ ] Use bounded descending allocation attempts, remember failed ceilings until settings/reload change,
      preserve render-thread state, report fallback reason and actual image/texture dimensions.
- [ ] Promote GUI consumers by framebuffer coverage without new feeds, slots or passes.
- [ ] Release over-cap targets even with passes off; invalidate changed identities; use viewHeight for effects.
- [ ] Run adapter viewscreen tests and architecture gates.

## Task 3: Evidence and integration

- [ ] Update docs/viewscreen.md and ADR-0083 amendment; document memory including replacement peak.
- [ ] Add a reproducible real-client target/viewport/lifecycle capture harness and honest evidence matrix.
- [ ] Independent review; fix and verify findings.
- [ ] Commit, push, PR into develop, then final build, format/architecture checks and runtime smokes with CI.
- [ ] Merge only after green CI; close #626 only if all required acceptance evidence exists.
