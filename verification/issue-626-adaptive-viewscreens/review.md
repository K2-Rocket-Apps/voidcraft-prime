# Independent review — issue #626

A fresh same-family reviewer inspected the branch against `7c65b502`, the issue and plan. No review
claim is made for a second model family. The reviewer did not run Gradle or modify shared files.

Findings addressed:

- An allocation-exhausted slot remained permanently first due and starved another lease. The new
  regression observed expected two attempts / actual one before the fix; exhausted slots are now
  excluded from scheduler eligibility until an explicit retry boundary.
- GUI promotion bypassed the selected coverage percentage. `guiCoverage` applies GUI scale and the
  selected percentage exactly once; the same framebuffer rectangle selects the same picture rung.
- Failed replacement rendering discarded readiness for an untouched completed image. `failedPass`
  preserves it for replacements and invalidates an overwritten in-place picture.
- Fabulous could allocate/destroy replacement targets at refresh frequency. Unsupported rendering
  is now rejected before allocation; an injected unsupported renderer allocates zero over50 frames.
- Allocation helper and normal nested pass did not preserve clear colour/depth fully. Both save/restore
  clear state now; the real-client allocation sentinel exercises the GL path. Nested-pass failure and
  real-GPU sentinels remain qualification work, not asserted by unit tests.

Executed after fixes: `./gradlew :test --tests '*Viewscreen*Test' --tests '*GraphicsSettingsTest'
--tests '*RenderPassTest' checkFormat checkArchitectureSources checkArchitectureBytecode`: success,
110 tests in24 focused suites, zero failures/errors, no source or bytecode boundary violations.

The review explicitly separated real-GPU, compatibility, lifecycle and visual acceptance gaps from source
findings. They remain listed in README.md and must not be represented as complete when closing #626.
