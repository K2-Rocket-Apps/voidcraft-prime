# How a phaser is held, where its beam starts, the scope and the holographic sight (ADR-0149 Amendment 2)

Two real-client checks, both evidence tooling rather than gates. Each installs its harness (`.java.txt`) into the
client for one run and removes it afterwards, including when the run fails. Run them with nothing else using
Gradle's build outputs.

## `capture.sh`: the holder's own client

    verification/phaser-handling/capture.sh [output-dir]      # PHASER_HANDLING_VIDEO=1 also films the run

`PhaserHandlingTour` creates a superflat world with three still, invulnerable targets (a husk, a villager, a cow) in
front of a bedrock wall, and has Minecraft photograph:

- first person: the pistol and rifle at the hip, the pistol aimed (reflex sight on the crosshair, holographic sight
  marks), each fired from the hip, the rifle half raised, scoped at 4x and 8x, fired through the scope, scoped with
  the holographic sight off, carried at a walk, and the settings screen's Optics row;
- the holder's own third-person views (F5 behind and in front), low ready, aimed and firing;
- left-handed, the rifle in third and first person, fired.

Each trigger pull goes through `PersonalWeaponClient.onAttackPressed` to the server, and every shot the server
resolved logs the emitter `PersonalWeaponClient.muzzleOf` gave its beam that frame. It exits non-zero unless the
harness reported `DONE`, every trigger was taken and drew a beam, no mixin failed, and every shot exists.

## `friend-view.sh`: what a second player sees

    verification/phaser-handling/friend-view.sh [output-dir]  # PHASER_FRIEND_VIDEO=1 films the friend's screen

A dedicated server and two real clients under Xvfb. `PhaserShooter` selects the rifle, then the pistol, and with its
own keys holds at the low ready, aims, fires, aims up 35 degrees and down 30, and walks. `PhaserFriend` stands to the
shooter's right, left, front and back-left and photographs what its own client draws: a `RemotePlayer` built from
what the server sent it, the way the owner's friend saw the owner. The server console choreographs both clients with
`tellraw` lines (`PhaserFriendView`). At every shot the friend logs what it holds for the shooter (class, item, use
state, aim blend) and the beam origin it draws from. It exits non-zero unless both clients finished, every shot
exists, every trigger was taken, and the friend held the shooter with a phaser in hand for every shot.

The vanilla renderer never draws the local player while the camera is on another entity, so side views of a holder
can only come from a second client; that is why this check exists beside `capture.sh`.

## Last runs (2026-11-04, software rendering under Xvfb)

**`capture.sh`** (1600x900, GUI scale 3): exit 0, run again after the review fixes (left-handed now mirrored in
the maths; `fp-rifle-fire-lefthanded.png` is from that run). All 23 shots taken, every trigger taken, every shot drew a beam,
no harness failure, no mixin failure. Logged emitters: pistol from the hip `(0.288, -58.530, 1.587)` and rifle from
the hip `(0.284, -58.482, 1.992)` with the eye at `(0.5, -58.38, 0.5)` (lower right, ahead of the eye, where the
weapon is drawn: before this change the beam started from a fixed point beside the eye); through the scope
`(0.500, -58.411, 1.633)` (just under the reticle); left-handed `(0.714, -58.499, 2.003)` (the mirror image).

**`friend-view.sh`** (1280x720, GUI scale 2): exit 0. Both clients joined a dedicated server, both finished, all 22
shots taken, every trigger taken, and the friend's client held the shooter as a `RemotePlayer` with the phaser in hand
for all 22.

`captures/` keeps:

| File | What it shows |
|---|---|
| `friend-right-rifle-ready.png` | What the second player sees: the rifle at the low ready, barrel forward and down, right hand on the grip, left on the foregrip |
| `friend-right-rifle-aim.png`, `friend-left-rifle-aim.png` | Aimed, from each side: bladed stance, barrel along the look |
| `friend-right-rifle-fire.png` | Fired: the beam leaves the muzzle |
| `friend-right-rifle-aim-up.png` | Aimed 35 degrees up: the rifle and both arms follow the look |
| `friend-front-rifle-aim.png` | Aimed, from the front: the rifle at the face |
| `friend-rifle-walk.png` | Walking: carried forward and down, not at the feet |
| `friend-right-pistol-ready.png`, `friend-right-pistol-fire.png`, `friend-front-pistol-aim.png` | The pistol: one-handed low ready, fired from its emitter, aimed in both hands |
| `fp-rifle-hip.png`, `fp-rifle-fire.png` | First person: both hands on the rifle; the beam from its muzzle |
| `fp-pistol-fire.png`, `fp-pistol-aim.png` | The pistol fired from the hip; aimed, the reflex sight on the crosshair, the holographic sight's marks (TGT on the husk under the reticle, distances, compass, rangefinder) |
| `fp-rifle-scope-4x.png`, `fp-rifle-scope-8x.png`, `fp-rifle-scope-fire.png` | Looking through the scope at 4x and 8x; fired through it |
| `settings-optics.png` | The settings screen's Optics row: HOLO SIGHT and SCOPE |
| `tp-front-pistol-aim.png`, `tp-front-rifle-aim.png` | The holder's own F5 front view, aimed |
| `fp-rifle-fire-lefthanded.png` | Left-handed: the mirror image |
| `friend-view.mp4` | The second player's screen through the whole two-client run |
| `friend-walkfire.mp4`, `friend-walkfire-rifle-aimed-fire.png`, `friend-walkfire-pistol-hip-1.png` | `PHASER_FRIEND_PHASES=walkfire`: the shooter walks past firing, at the hip and aimed, rifle then pistol (exit 0, 8 shots, 8 triggers taken) |
| `holder-view.mp4` | The holder's screen through the whole single-client run |
| `first-person-carry.mp4` | The rifle's carry in first person (16 s, `capture.sh` showcase, exit 0): walking tips the muzzle left, sprinting swings it across the screen, muzzle up-left; aiming snaps it back to the sights |
| `friend-carry.mp4`, `friend-carry-side-walk.png`, `friend-carry-ahead-sprint.png` | The same carry as a second player sees it (`PHASER_FRIEND_PHASES=carry`, exit 0, 4 shots): from the side and from ahead, walking and sprinting, both hands on the rifle |
| `first-person-walk-holo.mp4` | The showcase steps (42 s, cut from a 2026-11-04 run, exit 0): first person with the rifle then the pistol, walking at the hip, aimed with the holographic sight, strafing and walking while firing, and the scope at 4x and 8x. The harness now puts the window at the screen's corner, so a recording holds the whole window |

What these runs do not show: a hardware GPU or frame time; Sodium or Iris; a mob holding a phaser (the fallback item
transform); a slim-armed skin (the arm offset is handled, and not photographed); and the owner's own judgement of how
it looks and feels. From directly behind (`tp-back-rifle-fire`), the beam runs down the view axis and is hidden by
the body; the log shows it was drawn from the muzzle, and the side views show it.
