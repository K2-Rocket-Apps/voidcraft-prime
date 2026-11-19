# Moving Endeavour acceptance, issue #734

The owner requested the original Endeavour, all installed consoles, block placement and walking at 35+ m/s,
with a PR to `develop`. Test speeds are 0, 35, 50 and 100 m/s. Record measured speed alongside every phase.

`python scripts/moving-endeavour-smoke.py --repo <checkout> --tag baseline` starts an actual dedicated
Minecraft 1.20.1 server and development client. It temporarily installs the existing crew walker in that
checkout, saves logs under `build/reports/runtime/moving-endeavour/<tag>/`, then restores sources. Use a
disposable checkout. Run no other Gradle operation in that checkout until it exits.

`--actions` adds the temporary `MovingShipActions.java.txt` driver. It aims the player's real first-person
view and presses the ordinary use key. Initial staging teleports and fixture blocks are setup commands.
They are logged and must not be counted as walking or placement proof. Actual Minecraft targeting and
server placement rules decide each use. The server log includes expected-cell assertions and inventory NBT.

On Windows the runner adds the exact locked Linux epoll artifact through an untracked init script. The
artifact remains checksum-verified, and Netty uses the host's transport. No dependency lock is disabled.
Linux needs a running display such as Xvfb for the client.

## Evidence status

Baseline `e87e2202` was compiled and run with an actual Windows Minecraft client and dedicated server.
The first walking-only route reached 0.012, 38.623, 53.616 and 104.101 m/s. It recorded no unexpected
gravity release, followed by the expected `NO_FIELD` release after generator removal. This route does
not reproduce the owner's walking failure. It does not establish placement or console acceptance.

The deck-edge unit regression failed before the footprint change. Focused tests and real-client action
verification of the candidate are pending. Singleplayer, turning, full console command effects and exact
route drift checks remain required before issue closure. Runtime artifacts must name the tested commit.
