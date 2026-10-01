# The Helm keeps flying when you click out, in a real client

The owner's request of 2026-10-01 (task #55):

> "Fix the Helm so I can click out and it still goes."

[ADR-0091](../../docs/decisions/0091-helm-courses-that-outlive-their-pilot.md) made a course outlive its pilot,
but it was only ever checked in process (`CourseKeeperIntegrationTest`). `capture.sh` checks it in a real
development client, and films the run. It copies `HelmCourseTour.java.txt` into the client for one run and takes
it out again.

The tour acts as a player on the Endeavour (`/voidcraftdev scenario sandbox ship endeavour`):

1. It sits at her Helm, lifts her off with **Up** and holds her with **All Stop**. It then presses **V** for the
   flight view ([ADR-0099](../../docs/decisions/0099-helm-flight-view.md)), holds **→** for six seconds to yaw her
   from the keyboard, presses **X** for All Stop, and presses **V** again for the panel.
2. It drags the throttle slider (task #35) from 20% to the middle and lets go, then scrolls it up once.
   On the FLIGHT page it clicks the engines' sixth power pip, then the shields' eighth, then **Balance**
   ([ADR-0098](../../docs/decisions/0098-helm-power-distribution-and-courses-handed-back.md)).
3. **CRUISE.** It presses CRUISE on the NAV page and photographs her in the flight view, then closes the console, and for twenty seconds asks the server
   `inspect helm here` and `inspect flight here` every five. It photographs her from off her port beam with
   nobody at the Helm, then sits back down.
4. **GO TO.** It types `/helm goto` at the console's chat line, a waypoint 160 m east, and photographs the flight
   view's plot with the waypoint on it. It then closes the console and watches for a minute.
5. **FOLLOW.** It selects the drone with NEXT CONTACT, presses FOLLOW, closes the console, and watches. It sits
   back down and, ten seconds later, asks again.
6. **All Stop.** It sits back down and presses All Stop, then closes the console once more.

## The checks

Every check is read from the server's own replies, split by the beat they followed:

- **The slider.** Dragging it to the middle set the lever to 50%, and one scroll moved it to 55%.
- **The flight view.**
  - V put the panel away, and the game's own camera stood detached, at least 20 m from the player.
  - Holding the yaw key turned her by at least 5° (`inspect flight` line 9's heading, before and after).
  - V again brought the camera home.
  - All four flight-view frames were taken with the camera behind her.
- **The pips.** Each click set E6 S3 W3, then E2 S8 W2, then E4 S4 W4, as both the console's own slot and the
  server's `inspect flight` line `1a` read them.
- **Each course, while the console was closed:**
  - the autopilot read the course that was set (`autopilot=CRUISE/…`, `GOTO`, `FOLLOW`);
  - `inspect helm` read `helm course kept since tick …`: the server's seat flew it;
  - she moved faster than 1 m/s (CRUISE and GO TO).
- **GO TO** closed on its waypoint, or arrived.
- **Sitting back down** handed the course back, still flying. Ten seconds after sitting back down, FOLLOW is still
  following the drone, not `TARGET_LOST`.
- **All Stop** turned the autopilot off, and nothing kept her course after it.

```
verification/helm-course/capture.sh [out-dir]   # needs JDK 17, Xvfb, ffmpeg
```

## Runs

**2026-10-01, first run: 20 of 22.** The courses flew on with nobody at the Helm. CRUISE held about 9 m/s, GO TO
closed on its waypoint, and FOLLOW re-found the drone and closed from 165 to 105 m. Two checks failed:
- **The harness.** The "sat at the Helm" check read the `use` line, which is logged before the server opens the
  console. Seating is now read from the console's own slots.
- **The Helm.** When the pilot sat back down, FOLLOW read `TARGET_LOST` and held. The course had been handed
  back still aimed at the keeper's closed seat's contact. ADR-0098 D4 fixes this, and
  `CourseKeeperIntegrationTest.followFliesOnWhenTheCrewTakeItBack` fails without the fix, with the same symptom.

**2026-10-01, second run, with ADR-0098 (commit b77e8ab): 26 of 26.**
- CRUISE flew on at 8.9 to 9.0 m/s with nobody aboard her Helm, and went back to the pilot still cruising.
- GO TO slowed from 8.0 to 0.9 m/s as she closed on the waypoint.
- FOLLOW was kept as "finding ship#2 again". Ten seconds after the pilot sat back down it read
  `FOLLOW/EN_ROUTE`, with the drone as the Helm target at 110 m.
- The pips read E6 S3 W3, E2 S8 W2 and E4 S4 W4 on both the console and the server.
- All Stop turned the autopilot off, and nothing kept her course after it.

The run took 14 frames and a 4.4 MB video.

**2026-10-01, third run, with the flight view (0e915a9): 30 of 30, but a frame check was missing.**
- V put the panel away, and the camera stood detached, 86 m from the player.
- Holding → turned her 82.4°, and V brought the camera back.
- **The frames showed a fault the checks did not.** She was centred at heading 0 and out of frame at 82°. Her
  artificial gravity's view hook (ADR-0079) turned the chase camera's view by her heading a second time. The
  first-person hand and the crosshair were also drawn over it.

**2026-10-01, fourth run, with the fix (e3d8c04): 31 of 31.**
- A new check measures the middle of every flight-view frame from the game's own render target. It read 0.102 to
  0.110 not-sky, with her centred from behind at headings 0°, 83° and 59°.
- There is no hand or crosshair.
- Every earlier check still passed: CRUISE, GO TO, FOLLOW, the slider and the pips.

The development VM: 4 CPUs, 16 GB, Xvfb at 1280×720, llvmpipe.
