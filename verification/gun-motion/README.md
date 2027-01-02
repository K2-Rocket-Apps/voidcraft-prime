# Handheld gun motion

Plays one 10-second script in the real client with the phaser pistol, the phaser rifle and the AX-07, in first person
and from behind and in front: stand, walk, sprint, jump, sidestep both ways, sweep the mouse, aim and fire, fire twice
from the hip, put the gun away and draw it again. Every frame drawn is measured.

From the repository root, with a graphical session, JDK 17 and the Loom assets in place:

```
./gradlew -I verification/ax07/launch.gradle axClasspath
python verification/gun-motion/film.py <output-directory>
python verification/gun-motion/film.py <output-directory> --film
```

`gradlew.bat` on Windows. The first form runs at up to 240 frames a second and takes about two and a half minutes.
`--film` runs at up to 60, needs `imageio-ffmpeg`, and also writes an mp4 for each gun and view.

- `report.txt`: for each gun and view, the most the barrel turned between two frames (a frame slower than
  1/60 s is scaled down to one), the sharpest change of speed at
  the muzzle, and how many frames it did not move in while walking. From outside, the body's own turn is included.
- `poses.csv`: gun, view, time in ticks, muzzle and barrel, for each frame; `nan` while no gun is in hand.

Compare runs made on the same machine at about the same frame rate. This is a report. `WeaponMotionTest` is the gate.

The client runs from a copy of the build in a temporary folder under `build`, which is removed afterwards.
