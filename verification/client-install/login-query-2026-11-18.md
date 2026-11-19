# Login query integration observation, 2026-11-18

A disposable Windows development server was bound only to `127.0.0.1:25571`, with online
authentication disabled for this local protocol probe and network compression disabled. It used
Minecraft 1.20.1, Fabric Loader 0.17.2, Fabric API 0.92.6+1.20.1 and Valkyrien Skies 2.4.11.

The server was started with `gradlew.bat runServer --update-locks
io.netty:netty-transport-native-epoll --console=plain`. The temporary lock update was necessary for
the Windows runtime; the committed lockfile was restored byte-for-byte after the server stopped.

`python scripts/login-version-probe.py --port 25571` sent a real Minecraft login query response
with protocol **0**, one behind the server's protocol **1**, and build `probe-old`. The server
disconnected it before login succeeded. The response used translation key
`voidcraft.login.version_mismatch` and named protocol 1 and the server build, protocol 0 and
`probe-old`, and the official download page. The server log independently recorded the same
refusal. The probe exited 0 and the server shut down through its `stop` command.

This tests the Fabric login exchange with a synthetic network client. It is not a graphical client
check, a LAN-server deployment, or a clean-install walkthrough.

## Matching Windows development client, 2026-11-19

The same loopback-only server was restarted with the same command and a separate Windows Fabric
development client was launched from Loom's `runClient` Java argument file, with
`--gameDir build/issue325-positive-client --username Issue325Probe --quickPlayMultiplayer
127.0.0.1:25571`. The client log showed it connecting and loading advancements; the server log
recorded `Issue325Probe` logging in and joining the game. The client was then stopped by its own
process ID and the server was stopped through `stop`; the lockfile was restored byte-for-byte.

This establishes the matching multiplayer login path for development classes. It does not verify
an integrated single-player world, a packaged release, the private LAN server, or the lobby.
