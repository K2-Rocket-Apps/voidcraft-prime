# Windows development-client startup, 2026-11-18

This is a development startup observation, **not** a release-candidate qualification, clean
installation, or lobby walkthrough.

- Host: Windows 11 Pro 64-bit, build 26200; Java 17.
- Command: `gradlew.bat runClient --console=plain` from the issue worktree.
- Minecraft 1.20.1; Fabric Loader 0.17.2; Fabric API 0.92.6+1.20.1; Valkyrien Skies 2.4.11.
- Voidcraft development metadata: `0.1.0+build.111990612191811626332371026902568092279.e87e2202fc3ef1ee9ca01722567d467f905d5ef1`.
- The log showed the client loading the mods, initializing LWJGL and OpenAL, and creating the block,
  particle, and other texture atlases. It remained running for more than 45 seconds after those
  messages. The observation ended by interrupting the Gradle process; a clean GUI shutdown was not
  established.
- The window capture did not show the game framebuffer. The title screen, login query and lobby
  were therefore **not visually verified**. The log contained VS data-fixer errors and missing VS
  test-model textures; these were observed but not diagnosed as part of this startup check.
