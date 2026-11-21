# The Helm star map in a real client (Issue #42)

`capture.sh` is [ADR-0169](../../docs/decisions/0169-navigation-destinations-routes-and-helm-map.md) D7's real-client
check. It copies `StarMapTour.java.txt` into the client for one run and takes it out again, films the run, and
`judge.py` decides each check from the client's own `STARMAP` lines and the server's `nav plan here` reply.

The tour binds Earth to the Overworld (`/voidcraftdev planet bind-earth`, ADR-0163), builds the Endeavour beside
spawn, sits at her Helm, presses **NAV** and **STAR MAP**, and then uses the map only through its keys and buttons:

1. The map opens on Sol in world metres at 1:100,000, the ship at Earth, the Moon one level down.
2. Tab selects Mars; FASTEST and SAFEST are compared (both start with the ascent from Earth's surface); CONFIRM
   FASTEST sets the route, and the server answers `check=CURRENT`.
3. Enter on Earth shows Luna and both orbits; Enter on low orbit shows the surface targets on the surface charts; the
   Home Chart routes by ascent and descent.
4. Backspace three times reaches the Local Bubble in light-years: Sol, Alpha Centauri and Barnard's Star, not Vael.
   Barnard's Star: FASTEST warps once, SAFEST twice by Alpha Centauri.
5. The wheel zooms, L lists the view as text, and closing the map puts the Helm console back.

```
verification/issue-42-star-map/capture.sh [out-dir]   # needs JDK 17, Xvfb, ffmpeg; nothing else under Gradle
```

## Runs

**2026-11-21, Linux container, Xvfb, llvmpipe: 19 of 19.** Every check passed; the frames are in `captures/`
with the tour's own lines (`tour.txt`). The run showed one planner quirk the checks did not catch: FASTEST to Mars
"stopped" at Mercury, because skimming Mercury's 50 km approach saved about that much. Sublight no longer chains
through a body it reached by sublight (`RoutePlanner`, `bodySteps`); the frames above predate that fix.

**2026-11-21, second run, after the renderer rebuild (GPU glows, lit planets by surface category, card panel)
and the Mercury fix: 19 of 19.** These are the frames in `captures/` now.

**2026-11-21, third run, after the 3D plane, fly-in, reticle, side-by-side route cards and the map's own card glass:
19 of 19.** The frames in `captures/` are from this run.
