# Fleet Battle tactical HUD (#490)

This candidate redesigns the existing #319 results screen. It consumes the same immutable public
report and uses native Minecraft GUI geometry, the existing holographic controls and Minecraft's
font. Near-black chamfered panels, cyan/violet edge lighting, a central result emblem, team
overview cards, and four human/AI Combat/Engineering award blocks form the Summary page.
Ships and Crew use the same glass frame with selected rows, a scroll indicator, exact details
and full-value tooltips. Compact layouts stack the same information above the navigation dock.

The client presents the server's winner relative to an unambiguous public human crew name.
A spectator or an unknown or ambiguous viewer sees a neutral COMPLETE over a VICTORY report (the
headline still names the winning team); DRAW and ABANDONED are shown as published. The public packet, server
credit rules, result archive, delivery and reset behavior are unchanged. No arena coordinates,
fake radar contacts or invented duration are displayed.

## Real-client capture method

`scripts/match-results-smoke.py` temporarily installs the witness in generated development
outputs and restores those outputs on exit. Do not run Gradle while that runner is active.
The saved PNG files are Minecraft `Screenshot.grab` framebuffers, not browser mockups.

Victory/draw/defeat visual examples use an **illustrative public-schema fixture**, passed through
the production public codec and screen. They are not evidence of a fought live victory. The
fixture balances opposing dealt/taken damage and aggregates crew action totals into ship/side
totals. The stress fixture uses four ships, 64 crew histories, eight roles, five weapon families,
long names and maximum permitted counters; these deliberately extreme values test presentation
limits, rather than plausible combat.

The separate production half boots a dedicated server **without** developer commands and two
real clients. A production time-limit draw must reach both clients with the same match UUID
and packet hash, archive both participants, naturally reset to IDLE, preserve frozen totals
and persist positive reset timing before clean shutdown.

## Commands and environment

```text
.\gradlew.bat build
python3 scripts/match-results-smoke.py --out build/reports/hud-final
```

Windows 11, Java 17, the repository's selected Minecraft/Fabric/VS pins, real GLFW clients on
the local GPU. Rendering windows are hidden by the witness; `--visible` keeps them visible.
GUI scale 2 is checked at 640x480 and 1280x720 windows (320x240 and 640x360 GUI viewports).
GUI scale 3 is set through Minecraft's actual option at 1280x720 (427x240 GUI). Every stress
table row and every selected ship/crew detail page is audited with the real font, including
keyboard selection and the final crew rows. Additional scale-2 transition checks cover GUI
640x308 and 640x332.

On this fresh Windows checkout, Git's automatic CRLF conversion changed existing generated SVG
and Blockbench source bytes. The local copies were restored to their exact committed LF bytes
before rerunning the asset gates; no asset or dependency changes are part of this candidate.

## Independent review

One separate GPT-6.1 Sol context reviewed the complete semantic UI/harness changes before push.
It found a P2 resize defect: enabling the wide Summary at layout height 300 made the team panel
152 pixels tall at GUI 640x308, overlapping hull damage with shots/hits. Wide mode now requires
layout height 324, giving its team panels at least 176 pixels. A boundary test covers every GUI
height from 240 through 360; the real-font witness captures both sides of the transition.
The review found no other actionable issues and did not execute builds or clients itself.

```text
.\gradlew.bat :test --tests '*MatchResultsLayoutTest' --tests '*MatchResultsPresentationTest'
.\gradlew.bat :test --tests '*MatchResultsLayoutTest' --tests '*MatchResultsPresentationTest' checkFormat
```

The first regression run failed only the new height test (15 tests, one expected failure).
After the fix, the second command passed all 15 tests and reported zero format findings.
The initial complete suite also caught an invalid crew assignment in a newly added test fixture;
it was corrected to use two valid published ship assignments before the final build.

## Executed results (2026-10-14)

- `build`: **passed**, 83 tasks; root suite 2,846 tests, and 8,360 root/module test executions
  altogether, with zero failures, errors or skips. These execution counts include overlapping
  coverage across root and module suites. Architecture source/bytecode, formatting, assets,
  selected pins and committed lifecycle/force evidence gates all passed.
- The full two-client runner: **59/59 PASS**, including all four resize-transition captures,
  every stress table/detail page and final-row keyboard navigation at actual GUI scale 3.
- Both clients received match `e7d71789-311f-4db4-8fc3-e5ba7b2e3e42` with identical public hashes.
  Natural reset, unchanged frozen totals, durable reset timing and clean server exit passed.
- **32 unedited real framebuffers** are retained. Representative victory, compact draw, wide
  crew, transition and exact-detail screenshots were also visually inspected.
- The temporary witness entrypoint/classes were restored after the runner. The mod contains
  neither fixture data nor witness code.

[runtime-checks.txt](runtime-checks.txt) contains every PASS assertion;
[evidence.json](evidence.json) holds test counts and screenshot SHA-256 hashes.
The compressed build, regression-red/green and two-client/server logs are retained alongside it.
The isolated checkout reused the existing generated pinned Loom launch configuration, with all
211 classpath entries checked and every project output path pointed at this worktree's newly
built classes. For a fresh environment, prepare Loom's launch arguments as documented in
[#319's witness instructions](../issue-319-match-results/README.md).

## Screenshots

Illustrative victory, GUI 640x360 / scale 2:

![Victory](victory-640x360.png)

Illustrative draw, GUI 320x240 / scale 2:

![Compact draw](draw-320x240.png)

Maximum roster, GUI 640x360 / scale 2:

![Crew stress table](maximum-640x360-crew.png)

At scale 3, [the last crew rows](maximum-gui-scale-3-crew-last.png) and
[last crew detail](maximum-gui-scale-3-crew-detail-last.png) remain reachable.
Exact maximum integers are preserved in [compact details](maximum-320x240-crew-detail-first.png).
The [compact transition](transition-640x308-victory.png) and
[first wide transition](transition-640x332-victory.png) verify the review fix visually.
Other retained images include Ships, Summary, defeat, and both live-delivery client captures.

The PR targets `develop` and remains open for owner review. It is not merged automatically.

## Post-review follow-up (merge with develop)

The final review found that an unresolved viewer saw the crew-relative VICTORY. `verdict()` now returns
COMPLETE for that case; `MatchResultsPresentationTest` covers it and failed before the fix. The
maximum-roster stress captures above were taken by an unresolved preview client, so their header corner
reads VICTORY where the current build draws COMPLETE (a shorter-than-slot label in the same 68 px box at
scale 1). They were not re-captured: a fresh-cache VM cannot resolve the locked LWJGL 3.3.1 natives
against Mojang's current 1.20.1 metadata, a pre-existing develop condition outside this issue's scope. The same
follow-up moves the HUD's literal English labels into `en_us.json` with identical text, adds the team's
ship count to the compact team tooltip, uses short K/A/R labels only when a wide panel slot is too narrow
for the full word, and extends the table/detail glass panels to the last drawable row.
