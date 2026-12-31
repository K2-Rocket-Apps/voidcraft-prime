# Tactical comparison log

Owner approval is pending. An item is checked only after its result has been observed in the real client.

## Comparison setup

- [x] Start isolated Fabric clients without changing the player's saved options or worlds.
- [x] Stage an Endeavour and the actual powered USS Strake, select her by reported position and wait for DEEP.
- [x] Compare ten elapsed times in the Strake reveal, plus stills of all six pages.
- [x] Record the full game framebuffer with presentation timestamps and a game-only audio track.
- [x] Record the demo with the same console viewport and action sequence. Check playback at 1× and 0.25×.
- [x] Compare equal poses, crop, scale and scan state. Keep telemetry differences visible and explained.
- [x] Repeat on the smaller layout, check reduced motion and flash, and validate observer isolation and bandwidth.

The dated runs below preserve open questions as they arose. Later results supersede
earlier ones. The handover list tracks the current decision.

The first 1600 × 900 run captured 1,770 frames over 38.59 seconds with stereo OpenAL audio.
Both shots hit. The test changed ships before firing and the demo opened the network tab without
selecting a network. These recordings establish those mismatches and cannot verify combat parity.

## Visible differences under review

| Area | Evidence still needed |
|---|---|
| All pages | Exact glyph sizes, atlas icons, panel gradients, command bar, focus, press, hover, boot and staggered transitions |
| TARGET | Detailed ship silhouette and material palette. Compare the initial scan, completed scan, bubble, cut stroke, tags, lock transfer and cinders. |
| MAP | Legible ship miniatures, correct relation marks, distance, altitude, scan state and camera controls |
| GUNS | System colours and positions, live readiness, firing arcs, volleys, point defence, chase and Nullstar |
| SHIELDS | Fitted surface, cell scale, correct face tags, selected region, window and live impact response |
| CAMERA | Follow, hit, chase and bridge views. Compare the real scene to the demo's battle framing. |
| FLEET | Real authorization and acceptance for linking, fleet fire, orders and formations, with live status |
| Combat | Follow actual server results through the next part, disabled systems and ship damage. Check timing, shape and intensity together. |
| Sound | Game-only and demo recordings with aligned events, quiet levels, silent navigation and no cue duplication |

The second run kept the Strake designated for all six pages and selected Power in SYSTEM. The third
run captured 1,668 frames. Strake changed from 990 to 8,290 mesh faces using the same observer,
2 KiB packet cap and disclosed exterior. The game registered a hit. Single-shot fire, the fixed
hex grid and incorrect pick framing were still visible. Chapter playback covered all eight segments
at both speeds with under 10 ms of playhead drift. Matched image content remains under review.
That recording showed at most 16 exact component cells. The demo shows a much larger set.
The observer must never receive undisclosed component locations.

Run 8 confirmed three bank discharges with three hit acknowledgements, followed by HOLD.
The scene still showed the overworld. Run 9 exposed stellar heat interfering with staging.
Run 10 moved the isolated encounter farther from the star, filmed 1,779 frames in space and
confirmed two hits. The Power cue measured -43.9 dB RMS against -45.1 in the demo. The firing
inset leaked over the table and the subject filled too much of CAMERA. Recheck both after
clipping and reframing. The bank report confirms a hit but omits the struck face and contact.
Never use its count as proof that the selected subsystem was damaged.

The new voxel pass uses the table scissor, a depth prepass and the demo's cell reveal.
Check the brightness at grazing angles, the cut interior, and front and rear component contrast
in the real client. Verify a launch cue once per confirmed bank result and the later impact
for single rounds whose outcome changed on the same sequence.

Run 11 verified the two-pass hull reveal. Timed comparisons still show a difference in the
contrast of the rising ring and the illuminated blocks. Run 12 verified the own-ship table
reset, animated card and two torpedo launch cues for two confirmed bank fires. The broad
hull on the camera page was the player's own bow and the blue rectangles were setup pads.
Run 13 verified the front and back shield passes, selected face tags, and the two separate
hit entries. The fire report marked both phasers and both beams outside their arcs.
Recheck a mixed volley after relocating one existing light array on the Tactical test refit.
Check the orbital setup without ground pads, optics and map effects from published tracks.

Run 15 showed both a confirmed phaser and a torpedo strike and verified the elevated
sightline in space. The first volley then stopped. Log the actual stop condition in run 16.
Check area selection, cut and restore in the new viewport. Verify that the fleet and map
labels avoid one another when viewing the larger formation. The packed radius of component
cubes is still half the demo value and their depth lighting needs separate passes.
The demo shield collapse tail exceeds the seat's 1.2 s limit. Check its fade in the new
16 kHz mono bank (81,708 bytes) against the original audio.

Run 16 recorded all six pages, dragged the cut to 58% and restored 100%. The bank that
stopped automatic fire reported COOLING with the other mounts outside their arcs. A new
screenshot callback count replaces the hard-coded total that prevented client shutdown.
Run 17 completed with 1,874 frames, 12 real shots, 11 confirmed hits and manual HOLD.
The new edge pass traces merged convex and concave folds. Compare the remaining brightness
and camera differences during the opening ring, especially 0.8 and 1.6 seconds. The firing
inset still needs a matching aspect and crop. The power and shot audio segments measured
about 1 and 1.4 dB louder than the reference. Missing impact cues trace to the bank totals.
Verify the optional named strike, flash, face response, collapse cue and damage chips.

Run 18 completed with 1,736 frames and 12 shots. Shield and hull cues appeared against
real bank shots. A collapse in the same volley as a hit lost its sound to the ordinary
impact cooldown. World explosions and collapses were still at full gain. The table
continued to say it was breaking the shield after hull damage. The partial bank lost
all six face tags. Check the new sparse charge readings, collapse banner, shortened
history and firing title on another real combat pass. Recheck cue priority, level and
3D motion of debris on actual observed health transitions.

Run 19 paired the 1600 x 900 Strake DEEP sequence with the fourth browser capture. Playback
covered the six pages, Power, Fire, cut and restore at normal and quarter speed. The largest
measured difference between the video clocks was 7.2 ms. This measures playback, not animation
agreement. The server reported nine shots and eight hits. The collapse cue fired. One face
collapsed and five other face readings stayed visible. The target held 8,290 faces and 48 extra surveyed cells.
The extras disappeared on POWER because the selectable list still ended at sixteen.

- [ ] Recheck the rising rim and sparks against the original additive line shader at 0.55,
      0.90 and 1.20 seconds. Compare the glass material and lit parts at 1.99 and 4.20 seconds.
- [ ] Recheck POWER selection, labels and the optical inset with the expanded map. Exercise
      page picks and mixed selections, including reordering and observer loss.
- [ ] The first reveal, Power and fire intervals measured -58.5, -44.4 and -35.1 dBFS RMS
      against -46.8, -45.2 and -30.7 in the demo. Compare actual cue onsets, since the game
      earned lock and deep analysis before the return from GUNS. Do not amplify navigation.
- [ ] Match the own ship angles and shield brightness. The optical view has a darker background
      and reversed heading. MAP and FLEET have overlapping badges on the live eleven-contact plot.
      The battle still differs in range, enemy count, armour and observed damage.

## Runs 20 through 24

- [x] In run 20, nine of ten power parts were selectable. Run 21 included the breaker
      alongside six reactors and three storage blocks. It completed 12 shots with 11 hits.
      All eight system groups were available. A real click selected the 17th part.
- [x] In runs 22 and 23, use BLOCK and ALL LIKE to pick the six observed reactors. Verify
      selection on the server. Recheck the field shader after the overly bright run 22.
      Run 23 showed separate battery labels, a dark field and the new optical pass on real imagery.
- [x] Repeat the six-page recording at both playback speeds. In run 23 two shots hit
      before the report expired. In run 24 eight shots hit before manual HOLD, followed by
      the part and ALL LIKE checks. Both used the real DEEP Strake, 16 initial parts plus
      48 further survey readings and an exterior with 8,290 faces. Video playhead skew
      stayed below 10 ms. This measures playback synchronization only.
- [x] Recheck the rising rim and block front at 0.55, 0.90, 1.20 and 1.99 seconds.
      The scan now dims hull materials by system. Compare the lower density of glowing
      internal blocks, especially in front of and below the power cluster.
- [ ] Run 24 reveal, Power and fire segments measured -49.5, -49.0 and -36.0 dBFS RMS.
      The 17 seat cues occupy 80,829 bytes, including CUT. Eight navigation and scan
      samples use 12 kHz mono, combat samples remain 16 kHz. Recheck cue onset separately
      from background battle sounds. The two recordings have different actual shot counts.
- [ ] Check the independent GUNS, TARGET and chart camera positions across page switches.
      Exercise direct PHASERS fire, selection highlights and the Shift-click mount controls.
      Confirm the two-step Nullstar control cannot carry over to another target.
- [ ] Check subsequent reveals by changing the designated contact. Page changes alone
      should preserve the view. Recheck the inset crop, heading and shot tracking.
- [ ] Live contacts, friendly orders and link consent still need a multiplayer comparison.
      Preserve non-disclosure of unearned names, integrity, internal parts and threat data.

## Follow-up captures

- [x] Run 25 recorded nine shots and eight hits. Run 26 recorded 1,502 frames and nine
      hits in nine shots. Both exercised the direct PHASERS key and received a BOW response.
      The paired tour still shows fewer lit parts on Strake, a different view of its bow and
      missing motion on the gun table. The demo has 142 parts. The first game map held 64.
- [x] Run 27 recorded 1,952 frames. The paired review at 1x and 0.25x covered all six
      pages plus POWER, FIRE, CUT and RESTORE. At 1.99 s the demo already shows the internals.
      The game had applied a second reveal delay. Start the part clock on discovery.
      The reveal and POWER intervals measured -33.4 and -30.1 dBFS, with WARNING playing
      over both. Compare again with the revised warning and turret levels.
- [x] Run 27 failed in game despite a successful Gradle exit. The disclosed extra rows
      oscillated between 96, 48 and zero. The server confirmed marker 60, then the
      designation disappeared before ALL LIKE returned. The gun card never received a
      reply. Verify an uninterrupted selection beyond index 63 and all matching parts.
      Check observer-specific progress, 64-record scan budget and 200-tick analysis expiry.
- [x] 435 focused tests passed at d0f87d7e2. Format, architecture and pin checks passed.
- [ ] Compare the revised camera transition, manual rotation, FIRE and HOLD on CAMERA,
      optical hit tracking and the red name tag during a real volley. Do not assume that
      a visible beam names its victim. Use only the resolved contact from the firing seat.
- [ ] Verify mount lights and shot paths against own-ship block centres, observe a real
      shield charge drop and review the target bearing on the projection table.
- [ ] Verify the FLEET link request, acceptance, target assignment and withdrawal from
      two active Tactical seats. Test when the second seat lacks its own contact.

## Runs 29 through 32

- [x] After the observer-specific progress fix the same 16 initial parts and 127 extra
      parts remained stable on the six pages. Run 29 selected marker 142, expanded ALL LIKE,
      got a matching designation and fired PHASERS. The demo lists 142 total, the live
      build 143. Verify the physical block causing that difference before changing a count.
- [x] Run 29 recorded 1,520 frames, seven shots and six hits. Internals are visible at
      1.99 s. Review at normal and quarter speed covered the six pages and the cut.
- [x] Run 30 recorded 1,895 frames and nine hits from nine shots. C cycled the lenses,
      R cleared the pick with the contact still locked, E started automatic fire and SPACE
      stopped it. The forward preset exposed an unusable view. Run 31 verified the new
      bridge feed, 2,657 frames, 12 shots, ten hits, and no automatic fire after HOLD.
- [x] Run 32 on 6c2008d14 fired 12 shots and scored 11 hits. The repeated HOLD stayed
      off and the FLEET drag changed the designation from 3 to 1 with a fresh ACQUIRING
      response. Screenshot 15 and logs cover the drag. Video reached its 2,700-frame
      safety limit during ENGAGE. The next capture allows 3,600 frames.
- [x] 436 focused tests passed including the distinct stop command. Format, architecture
      and pin checks passed. Run 32 reveal, POWER and fire measured -43.9, -46.6 and
      -33.6 dBFS against -46.8, -45.2 and -30.7 for the reference.
- [ ] Compare the newly recorded desk boot against the game trace, labels, slide, bottom
      key geometry and hints. Check actual vessel naming. Recheck sustained volleys with
      multiple shield impacts, the shield brightness and the hero composition on CAMERA.
- [ ] Match the test formation to the demo where permitted by real scanner and weapon
      ranges. Keep the actual distances, affiliation, hull knowledge and incoming fire.
      Current run has 11 echoes including decoys and a much closer Strake than the demo.

## Runs 33 through 35

- [x] Run 33 recorded 2,290 frames, 12 shots and 11 hits. The entire drag through
      FLEET_REPLY is present. The boot review exposed two errors. The veil covered
      both command bars and the first expensive frame skipped most of the trace.
- [x] Run 34 captured 2,264 frames. The two bars remain visible through startup and
      the own vessel name types in from the menu. The demo comparison now uses 132
      timestamped images because the browser encoder skipped frames during the switch.
      The first client frame can still stall on loading. The visual clock advances no
      more than 100 ms per frame, as in game.js.
- [x] Six overlapping shield impacts can coexist on the new shader. The client loaded
      the shader, fired 12 shots and scored ten hits. Isolate a burst against one face
      to verify the changing wave shape and the real impact position.
- [x] Run 35 on 492ad57c0 captured 2,335 frames and 11 hits in 12 shots. The server
      accepted the pick of network A at revision 1 and its release. Review at 1x and
      0.25x covered all pages, plus FIRE, POWER, CUT and RESTORE.
- [ ] Network A on live Strake showed only two reactors. The reference highlights ten
      parts and calls seven of them reactors. The blueprint has six generator blocks,
      three storage blocks and a breaker. Check the full scan, labels, framing, camera,
      selection and cable lights. Keep rated capacity distinct from generated watts.
- [x] The extra member packet measured 1,837 bytes at 128 extra rows with all selection
      words, under the 2 KiB cap. 442 focused tests passed at d3be34b44. The three
      power disclosure tests at 1e7dd4d46 passed independently. Removing a cable that
      only changes the extended membership revoked the old aim while retaining all
      primary slots. The other seat received no extra label.

## Runs 36 through 39

- [x] Run 36 fired 12 shots and hit 12 times. Network A includes ten parts when
      the extended scan arrives. Six generate power, three store it and one is
      the breaker. The demo counts that breaker as a seventh reactor. The game
      reports the actual six and distinguishes rated power from live output.
- [x] Run 37 recorded 80.77 seconds including eight shots and seven hits. Both
      power tab images show the actual 172 cable runs, 127 extended parts and
      correct battery labels. Replayed the six pages and CUT at 1x and 0.25x.
      POWER measured -45.4 dBFS against the demo's -45.2. The fight measured
      -35.0 against -30.7. Check the timing and level again with the capital gun.
- [x] At 49714f3cc, 447 focused tests passed. The biggest wiring packet is
      1,850 bytes. The seat spends one map slot a second across both transfers.
- [x] Run 38 reached DEEP at 1280 by 720 and failed on an incorrectly scaled
      harness click. Run 39 used the deck's native coordinates. It completed
      all six pages, nine shots, eight hits, POWER, HOLD, block, bank and fleet
      checks under reduced motion, shake and flash settings.
- [ ] Compare the alternate five-contact formation with the Strake broadside at
      360 m. Verify map fit, contact visibility, real weapon reach, HER framing,
      own shield average, collapsed faces and lock changes. The near scenario
      still tests extra contacts and decoys.
- [ ] Record the extended engagement with VOIDCRAFT_TACTICAL_ENDURANCE=1.
      Check the result of each actual impact, cinders, handoffs and the stop state.

## Runs 40 through 42

- [x] Run 40 received five contacts and tracked Strake at 350 m. Nine shots fired,
      seven hit. A 26-chunk renderer did not load the ship in the optical feed.
      The server ship loading limit was 128 m. This formation now has a private
      server config in its fresh playtest directory. The normal server is unchanged.
- [x] Run 41 showed the real broadside at the correct width. A corvette was in the
      foreground. The first volley fired both a phaser and a torpedo. A 3.2 s server
      stall expired the held report. Firing stopped even though both rounds hit.
      Runs 40 and 41 were compared at normal and quarter speed across all pages.
- [x] Run 42 used a smaller simulation distance and the real 480 m array. Recorded
      103.45 s including an 80 s sustained fight, 58 shots, 47 hits and no lock loss.
      The first current target was BREAKER as in the demo. The shell changed from
      8,290 to 12,094 faces during damage. Visible wire runs fluctuated between
      zero and 169 as the shell changed. The inset also framed her too far away.
- [x] Two isolated tests now pass for replacing the cable map on the last packet,
      switching targets and invalidating an interrupted or superseded transfer.
- [ ] Check the 48 degree inset and revised wire refresh in a live fight after
      integration with develop. Verify actual loss of a chosen component, the next
      lock and debris. A hit on an unrelated block is not a successful handoff.

## Run 43 and formation checks

- [x] After integrating develop, 598 focused tests passed with no formatting or
      architecture findings. The 38.28 s capture showed 172 wire runs still present
      after two hits. The optical inset still frames a smaller ship than the demo.
- [x] The 4.4 s server stall exceeded the 40 tick limit. The POWER volley stopped
      while LOCKED. The same full-health breaker returned on the next fresh report.
      Retain the stale-report safety limit. Repeat on a server keeping pace.
- [x] A second Tactical session could not see Endeavour without a search array.
      With power and a dish it still could not see Strake through Capital. Moving
      Escort clear let both crews resolve Strake through independent sensor plots.
      The second seat rejected the first player's credentials.
- [ ] Repeat the tour with the revised formation and test consenting crew orders
      with two live players. Verify the inset during a sustained fight.

## Run 44

- [x] Reviewed the 77.65 s recording of the five-contact fight and all six pages at
      normal and quarter speed, including the cut and restore. Ten shots fired, seven
      hit. Strake had 172 visible wire runs during the salvo and 169 after damage.
      The command sequence held POWER on the breaker until the operator stopped.
- [x] The comparison caught the missing Fleet direction, count on the wrong side,
      compressed map rows and the missing link to the sensor plot. Restored those
      controls. The local plot uses only the Tactical seat's existing scan grades.
- [ ] Exercise both map switch buttons and recheck heights, the shot inset, the
      local scan plot and the battle. The demo's wider astronomy view, per-contact
      names and health bars still need corresponding authorized data.
- [ ] Confirm a handoff on the moving target in Minecraft. A static scenario unit
      test used discovery order because the fixture omitted the production frame
      lookup. Test the same selection as the game before inferring hit accuracy.

## Runs 45–47

- [x] Use the production frame lookup in the scenario regression. Verify both
      crews see Strake and her pilot moves the actual ship once hit.
- [x] Run 45 lost the solution as Strake crossed behind the corvette. Run 46
      kept the lock but the turn hid her broadside. Run 47 used port thrust and
      all stop through the helm. CAMERA kept the broadside visible. Both runs
      46 and 47 completed ALL LIKE, the map round trip and Fleet drag, with
      eleven shots and eight hits apiece. MAP rows now fit five contacts.
- [ ] Check assembly timing from the actual selection event. Check the glow
      under GUNS, still brighter than the reference, and CAMERA inclination.
      Observed names, hull condition and weapon classes still differ.
- [ ] Check sustained fire for a confirmed handoff. Test Fleet consent in two
      game clients in addition to the scenario regression.

## Runs 48–51

- [x] Run 48 sustained POWER for 80 seconds, 60 shots and 49 hits. The server
      changed the seat's solution from breaker 22 to reactor 14 at tick 1522.
      The recording shows the moving sight and new label at 99 seconds. The
      first label partly overlapped the assessment card.
- [x] Compare the assembly from the time of the pick at 1× and 0.25×. Credit
      a short round trip only on an actual new disclosure. Run 49 converged
      by the block fill. The old contact can remain until the first reply.
      Run 50's stills now wait for the right mesh as well as the solution.
- [x] Run 50 confirmed the full breaker label and closer optical framing. The
      bright ring in GUNS appears on impact and fades as the wave travels.
- [x] Run 51 confirmed the combat recount reached the hull meters on TARGET
      and MAP. Tactical saw the top of sixteen bands. Other seats retain the
      previous scan. The expanded build passed 683 tests and the static gates.
- [ ] Recheck the weapon families and breakdown of working vs lost mounts.
      Keep generic launch systems distinct from confirmed torpedo tubes.
- [ ] Compare the entire handoff against the faster reference. Real shots
      spend time piercing the hull. No component can be marked lost on a timer.

## Runs 52–54 and the two-crew test

- [x] Run 52 identified the gun families. Run 53 failed to compile after
      the disabled-hull lighting change. Run 54 fixed the miniature draw
      call and showed one beam, three phasers, one tube and one defense
      gun. Only real launchers count as tubes. Run 54 recorded eleven
      shots and eight hits. The focused build passed 755 tests.
- [x] In the first connected pair the server refused Escort with NOT_CREW.
      The regression now checks both scenario crew assignments and cleanup.
      In pair 3 the real clients occupied different ships. The flagship
      selected contact 5. Escort had four contacts and no target through
      the focus proposal, then acquired local contact 4 after ACCEPT.
      The flagship saw Escort acknowledge FOCUS on its own contact 5.
- [ ] Check map separation in a wider formation, CAMERA elevation, the
      disabled transition and the remaining unknown readings. Keep the
      sensor limits on identity, orientation and hull precision.

## Runs 55–57 and Fleet withdrawal

- [x] Compared six pages, the reveal and fire in each capture at normal
      and quarter speed. Runs 55 and 56 each recorded eleven shots and
      eight hits. Run 57 recorded ten shots and seven hits.
- [x] Widened the formation and checked the sightline. The chase camera
      now has a 0.30 radian elevation and a brighter broadside. The hull
      gauge reports the disclosed range. The build passed 760 checks.
- [x] At 150 ms the old silhouette is gone. Compared the block fill, rim
      and shield at 550, 900, 1200, 1990 and 4200 ms. The incoming header
      was still missing in the first frame. The prior hit label did not
      provide a shield direction before firing.
- [x] Pair 5 confirmed withdrawal. The flagship retained its lock on
      local contact 5 and Escort retained its lock on local contact 4.
- [ ] Recheck the incoming header, fresh shield sector, outline and expanded
      card. Check the end of a whole-ship Disable without using a timer
      to decide the outcome. Repeat the reduced-motion tour.

## Runs 58–59

- [x] Run 58 completed all six pages, eleven shots and eight hits. Normal
      and quarter-speed comparisons show the incoming identity at 150 ms
      and LEFT 100% in both assessment rows before firing. A direct DEEP
      reading added 30 B/s across three contacts in the saturated patrol
      test. Settled report plus map and reserve cost 12,267 of 12,288 B/s.
- [x] Matched the segmented control spring and right-hand shield cell
      dimensions in code. Added an independent reduced-motion test.
- [ ] Run 59 failed whole-ship Disable after 9,600 ticks. The server
      registered 367 shots and 316 hits. Confirmed hull hits included
      strikes with no block or component change. Trace the damage path.
- [ ] In run 59 the same cell moved from slot 21 to 20 to 18. At tick
      2308 a different cell briefly took the label before the solution
      caught up. The first genuine change of reactor came at tick 3274.
      Verify the versioned solution on the moving ship. All 887 automated
      checks passed with the versioned report and cell-based mark.

## Runs 60–61

- [x] Run 60 traced real damage in a local diagnostic build. Hull
      polarization could absorb all 500 energy after a shield fell.
      The single array eventually achieved Disable after 288 shots and
      247 hits. The trace was removed from the diagnostic worktree.
- [x] Run 61 used two powered forward arrays on the Tactical range ship
      only. The old mount failed the reach regression. Both new mounts
      fired on the first press. The real desk followed three reactor
      cells and stopped on the confirmed loss of combat capability at
      58 s, with lock held, 79 shots and 70 hits. Survey changes no
      longer flashed unrelated part labels.
- [x] The direct polarization setting and compact sensor readings passed
      898 tests and the static gates. The patrol report with the map and
      reserve measures 12,255 B/s. Its budget is 12,288 B/s.
- [ ] Verify the end card after the hardware labels change. Compare
      the whole-ship order separately from POWER. Check live sound and
      the earlier handoff, then recheck the smaller layout.

## Runs 62–66

- [x] Run 62 recorded all six pages at 1600 by 900. Compare against
      the fourth demo take for SYSTEM and POWER. The server counted
      19 shots and 16 hits. Playback completed at normal and quarter
      speed including cut, restore and the transitions.
- [x] Run 63 recorded the whole-ship order against the fifth demo take.
      The server stopped the volley after 44 shots and 38 hits. The
      first badge landed behind the left assessment card and the ship
      stayed brightly lit after the stop. Moving the badge and easing
      the system lights with the hull corrected these in run 65.
- [x] Run 64 completed the 1280 by 720 reduced-motion tour through
      the weapon card, camera lenses, network selection and fleet reply.
      A short assessment card hides the last pair of lines together.
- [x] Run 65 retained lock through 86 shots and 76 hits. With the
      camera inset given time to close, the end card showed the
      remaining charge on five faces and a collapsed left face.
      The first green action appeared 63.73 s after FIRE in Minecraft
      and 2.90 s after FIRE in the demo. DISABLE aligns that event
      separately for review. FIRE preserves the original fight times.
      Firing segments measured -32.3 and -31.3 dBFS RMS respectively.
      The unused pickship cue no longer plays on a tab change.
- [x] The target panel no longer reuses the previous contact's readings
      underneath a pending name. The network counter and volley now
      follow current primary and detailed survey membership together.
      The regression failed before implementation. 899 tests passed
      afterward. Run 66 covered all six pages with 14 shots and 12 hits.
- [x] Recheck the smaller brackets on dense picks and the last gold
      frame, which holds for 1.6 s and fades for 0.6 s. Recheck the
      integrated build against develop after the profiler merge.

## Runs 67–70

- [x] The whole-ship order finished with lock held in three successive
      fights. Runs 67, 68 and 69 recorded 58 hits from 66 shots, 46 from
      53 and 44 from 51. The closing label stays clear of the banner.
      The live combat-loss action appeared 41.59 s after FIRE in run 69.
      The demo took 2.90 s. The DISABLE chapter aligns those actions
      separately and keeps each recording at its original speed.
- [x] Run 69 showed contact 5 disabled in both the MAP roster and plot.
      Three other hostiles remained active in the range. The mark relies
      on fresh combat status, never a guess from a depleted shield.
- [x] The integrated branch passed 947 selected tests, five registry
      tests, formatting and both architecture checks. This includes the
      profiler timing and AX-07 regressions reproduced on develop.
- [x] Run 70 reached all six pages but lost fresh scan data after three
      shots. The server logged a 40-tick delay. The old test passed on
      any recorded hit or shot. Require a volley that is still firing
      when HOLD is pressed or a confirmed exhaustion of its targets.
      Keep the stale-scan stop in the game.

## Run 71

- [x] With other builds idle, the fresh DEEP assessment showed polarization
      and the facing shield. The POWER volley stayed locked through 16 shots
      and 14 hits. HOLD cancelled it. All six pages, the network picker and
      the later fleet input completed.
- [x] The full CAMERA broadside measured approximately 279 pixels across
      in a 775-pixel preview, versus 248 in the reference. Keep the near
      size estimate for close-ups and use the middle of the disclosed size
      interval for the full-ship view. Check the result at the same scale.

## Runs 72–73

- [x] In run 72 the ship stopped fighting after 84 shots and 75 hits.
      Lock held and the disabled label sat below contact 5 on the plot,
      clear of its nameplate. The roster also showed it disabled and
      counted the other three hostile ships. Five faces retained charge.
- [x] Run 73 used the midpoint for the full-ship camera. At the same
      preview scale the hull now spans about 244 pixels versus 248
      in the demo. The real chase orbit, ship pose and damage vary.
      The range has different mount positions and effective firing arcs.
- [x] Compared TARGET, MAP, GUNS, SHIELDS, CAMERA and FLEET in the
      same 1600 by 900 viewport. POWER registered 17 shots and 14 hits
      and continued until HOLD. The CAM view still has a valid target
      and a FIRE key in this run. The demo's target is already disabled.
      The gold DISABLE outcome in Minecraft uses VIEW HER because a
      Tactical officer has no repair authority over a hostile ship.
- [x] While waiting for a new designation the projector clears the prior
      ship. The header can read SCANNING HER before a fresh contact is
      available. Deck assembly credits up to 250 ms of the round trip.
      No undisclosed ship, system or shield data is filled in during it.

## First handover after run 74

The normal and quarter-speed passes covered the reveal, POWER, FIRE,
all six pages and cut/restore. The live FIRE interval averaged −32.5 dBFS
RMS and the reference −30.7. Later audio follows the timing of real
impacts and shield changes. The review includes the MAP after a separate
Disable as well as the six views from the same POWER run.

The final camera build passed 365 targeted tests and the format, architecture
and version checks. The interactive launch confirmed DEEP, LOCKED, five
contacts and a focused 1600 by 900 window at (480, 246) on the primary
display. Automation ended without firing. This result does not establish
pixel identity or identical battle timing.

## Transition review and runs 75–77

- [x] In run 73 the GUNS icons and charge bars arrived ahead of their
      keys. The first 200 ms also lacked the horizontal page sweep and
      FIGHT ALL was still fading in after 420 ms. Tests for the timing
      and both accessibility switches failed before implementation.
- [x] Follow the control groups in Tac, Plot, Guns and FleetTac. Each
      group starts after 30 ms plus 45 ms per group, eases upward by
      16 layout units over 300 ms and fades as a single layer. Headings,
      persistent actions and readings stay out of the row animation.
      The cyan band crosses only the projection over 380 ms.
- [x] Run 75 completed all six pages with 17 shots and 14 hits. Compared
      GUNS at 50, 120, 200, 290, 420 and 540 ms. The charge bars and
      icons now stay inside the keys. FIGHT ALL is visible immediately.
- [x] Run 76 repeated the tour with additive camera interference and
      a fresh sweep on Tactical's sensor-map switch. Reviewed the first
      400 ms, the settled pages, both map actions and the separate
      boot capture. A live POWER order fired 19 shots with 16 hits.
      Firing intervals measured −30.7 dBFS in the demo and −32.3 dBFS
      in the game. The motion and sound checks ran at 1× and 0.25×.
      All 405 targeted tests passed with zero format or architecture
      findings. The test selection includes the four previous CI failures.
- [x] The extra boot comparison starts at the first Tactical frame of
      the original timestamped demo capture. The demo has a preselected
      target. The game waits for an authorized contact. The next-part
      comparison shows a breaker-to-reactor switch in the demo and two
      successive reactor cells in run 69. It aligns events separately
      from the full FIRE sequence.
- [x] Run 77 stopped automation with the 1600 by 900 client focused
      on the primary display at (480, 246), five contacts and DEEP lock
      on contact 5. No fire order was issued during handover.

## Selection and HOLD checks

- [x] Runs 78 and 79 compared the transition from a set to its first
      firing cell. Tac keeps the position and size springs moving while
      Tags draws the group. The first live cell now inherits that frame.
      The server confirmed 14 hits from 17 POWER shots and 64 from 73
      shots in the separate Disable run. HOLD used to keep the firing
      marks for up to 1.6 seconds after the last reply.
- [x] A separate recording of Space during the demo's POWER volley showed
      the battery tags and a closing inset together. Run 78 restored the
      tags but the inset stayed open for four seconds. Run 80 verified
      that the inset now closes at the demo's exponential rate on HOLD.
      The four seconds apply only to a confirmed completion. The smoke
      tour remains on TARGET for 36 ticks after HOLD before opening MAP.
- [x] Run 80 fired 10 shots with 8 hits and finished the six pages.
      Checked the HOLD transition at normal and quarter speed. FIRE measured
      −34.1 dBFS RMS over 11.5 seconds in the game and −30.7 in the demo.
      The recordings contain the actual reloads, impact counts and cues.
      The demo used an earlier HOLD for the separate comparison so that
      its target could still fight when the pilot released the guns.
- [x] A zero-health cell can still be the server's last focused cell.
      While a slot is unresolved no lock frame is drawn. A retained
      endpoint expires after 350 ms or immediately on loss of disclosure
      or lock. Reduced motion snaps to the current solution.
- [x] Run 81 fell 42 ticks behind. The client cancelled on scan_expired
      and the Disable test failed as intended. No stale-data fallback or
      automatic resumption was added.

The new timing and disclosure tests failed before implementation. The
final local run passed 410 tests with zero skips, format findings or
architecture violations. From the repository root on Java 17, the exact
PowerShell commands for these gates and the recorded tours are below.

```powershell
.\gradlew.bat --daemon --console=plain --max-workers=3 :test --tests "*TacticalSegmentTest" `
  --tests "*Tactical*Test" --tests "*Holo*Test" --tests "*ConsoleStatusWidthTest" `
  --tests "*ConsoleScreenLiteralsTest" --tests "*TargetAimStripTest" --tests "*ContactPlotPanelTest" `
  checkFormat checkArchitectureSources checkArchitectureBytecode
$env:VOIDCRAFT_TACTICAL_RANGE = '1'
$env:VOIDCRAFT_TACTICAL_CAPTURE = '1'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\verification\tactical-holo\playtest.ps1 -Smoke
$env:VOIDCRAFT_TACTICAL_ENDURANCE = '1'
$env:VOIDCRAFT_TACTICAL_DISABLE = '1'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\verification\tactical-holo\playtest.ps1 -Smoke
```

## Latest recordings and playable client

- [x] Run 82 handed the primary display back to the player at (480, 246)
      in a 1600 by 900 window. It reached DONE at DEEP, quality 896,
      LOCKED on contact 5 with no active volley. Launched in a fresh
      PowerShell with only VOIDCRAFT_TACTICAL_RANGE set to 1 using
      the command from PLAYTEST.md without -Smoke.
- [x] The isolated run 83 recorded 1,679 frames with original timestamps.
      At tick 332 of the volley the server reported zero health on
      reactor 19. At 334 it selected reactor 14. The NEXT PART review
      aligns that switch with the demo's breaker-to-reactor switch.
      The 11.5-second FIRE samples measured −32.8 dBFS RMS for Minecraft
      and −31.3 for the demo.
- [x] The Disable retry ended with 89 shots and 80 hits, LOCKED and
      stopped on cant_fight_now. The first green action appeared 71.35 s
      after FIRE in the game and 2.90 s after FIRE in the demo. Some
      systems still have physically intact hardware in the live report.
      The four-second view and gold completion frame faded before MAP.
- [x] Verified the 12 viewer entries, including the six page pairs, the
      new HOLD capture, the disabled map, boot and both orders. The
      47.4-second side-by-side export cuts between events at original
      speed. The viewer links both full game captures. The exported
      tracks are Minecraft first and the bridge demo second. The game
      camera, contact names, system readings, reloads and number of hits
      reflect the live simulation. Exact identity is unproven.

## Observer mark and orbit

- [x] Tac places YOU at radius 1.24 on the table. The seat receives
      a shield aspect, without the exact local azimuth used by the demo.
      Use the middle of a disclosed horizontal face. Hide the mark at
      the top, bottom, outside the table margins or without a reading.
      Tested all six faces and a missing return. No extra network fields.
- [x] Run 84 passed the POWER tour, 17 shots and 14 hits through HOLD,
      the page switches, cut and restore. Reviewed the first three seconds
      of assembly at 1× and ¼× and exported the six pairs at 1600 by 900
      per side. The first visible blocks can trail the demo while the
      client waits for the shell. The 11.5-second FIRE window measured
      −32.5 dBFS RMS in the game and −30.7 in the demo. Each track has its
      own impact and reload sequence. The separate Disable clip is run 83.
- [x] Run 85 exposed a drift. Releasing a drag between render frames
      let the automatic orbit keep running. The camera now records manual
      input on the event itself. Drag and zoom cancel the slow entrance.
      Pan follows the same exponential step as rotation, including a
      reduced-motion snap. Reset clears the offset for a different ship.
      The quick Orbit test uses the same drag in both recordings. See
      PLAYTEST.md for reproduction.
- [x] Run 87 recorded 1,886 frames. The POWER tour fired 17 shots with
      14 hits. The server confirmed marker 142 after the orbit, the fleet
      drag selected contact 1, and repeated HOLD stayed off. Rechecked
      all 13 viewer entries and played Orbit at normal and quarter speed.
      The 413 selected tests passed without skips. Formatting and both
      architecture checks passed.
- [x] To check for continued rotation, sample the red nose blocks at
      20 Hz from 0.60 to 1.35 seconds after the drag. In the 300 by 252
      crop starting at (580, 400), take the median coordinates where
      red exceeds 130, green by 46 and blue by 38. Compare medians of
      the first and last three samples. At 1600 by 900 the demo moved
      (+1, −1) pixels, run 85 (+10, −10) and run 87 (0, +1).
      This measures drift only. The idle orbit before the drag, vertical
      bob and observer azimuth still differ between the two recordings.

## Table, hull and CUT comparison

- [x] Run 89 restored the 26 lights in Tac.cone and the hull arc in
      hTable. The lights share the depth of the blocks. The rim uses
      the same disclosed bands as the card. No hidden integrity value
      is inferred. The game fired 17 shots with 14 hits. The 415 tests
      and both architecture checks passed.
- [x] A separate demo capture lowered and restored CUT before POWER.
      The fitted bubble remained visible. The old game overlay filled
      the whole bounding rectangle and hid the shield. The game now
      uses the amber falloff on exposed hull fragments and retains a
      raised shield at full radius. See the early CUT option in PLAYTEST.md.
- [x] The demo uses MAX blending on folds when supported. The previous
      screen blend made overlapping hull lines too bright. Count pixels
      above 185 on all three channels in the 500 by 310 crop at (412, 250)
      of the 1600 by 900 locked view. The demo had 957, run 89 had 1,754
      and run 90 had 957. This compares brightness only. The demo can
      modulate tint by each material's albedo. A contact's exterior shell
      and disclosed system markers do not include that palette.
- [x] Run 90 captured 1,108 frames, both CUT cycles, the six pages, HOLD
      and 14 hits from 17 shots. Compared 13 chapters at normal and
      quarter speed. Maximum player clock difference was under 3 ms.
      That measures playback sync, independent of the game events.
      The 11.5-second FIRE interval measured −32.3 dBFS RMS in Minecraft
      and −30.7 in the demo. Live alarms and shot timings vary.
      Checked all 14 viewer entries and decoded the 2,987-frame two-track
      export. The separate Disable and orbit recordings are runs 83 and 87.
- [x] The first shader contract check on run 90 still required screen
      blending for folds. It now checks MAX on folds, additive blending
      on rays and motes, and the existing screen blend on shields and
      rear parts. The corrected test passed in isolation.

## Seated ship material and lighting comparison

- [x] Compared all 890 entries from the supplied ship palettes, covering
      238 block IDs and 134 distinct colours. The cockpit reads only
      occupied blocks in the seated ship's completed scan. Contacts retain
      a single plating tone plus the marks the server has disclosed.
      There is no change to the sensor payload or the other stations.
- [x] Run 92 recorded 1,185 frames at 1600 by 900. POWER registered
      19 shots and 16 hits before HOLD. The GUNS close-up showed four
      pink defence markers in the same positions as the reference.
      Run 90 showed only one. The range's two forward arrays still
      differ from the mounts on the demo ship.
- [x] Checked SHIELDS in a 420 by 220 crop at (250, 500), every 100 ms.
      The reference between 1.2 and 1.6 seconds averaged 145–150 on a
      0–255 scale. Run 92 averaged 146–151 there. Its peaks of 175 and
      182 came with incoming hits. The bright ring travels and fades.
- [x] Run 92 still lacked the purple sensors and green thrusters on
      GUNS. Traced this to the base glow in Holo.base, applied when
      Guns.own has no active emitter layer. Added a regression for all
      eight system families and the transition to emitter-only lighting.

## Current handover

See [the owner's decision list](OWNER-DECISIONS.md) for the differences between the reference,
the live seat and the plan. The optional automatic fire commit is on a separate branch.

- [x] Run 184 captured 2,013 frames with the manual-fire build. There were 25 FIRE inputs,
      25 bank replies, 22 discharges and 17 hits. The 1600 × 900 TARGET card left only 2 px
      between the meter cap and the band. The reference left 9 px.
- [x] Run 185 failed at PICK with the first detail row reported as HP 100 instead of 100%.
      The reactor test separately counted two positive readings when there were five.
- [x] Run 186 verified the live DEEP labels, the revised meter spacing (12 px for a band)
      and all six pages. It recorded 1,756 frames, 21 inputs and 21 bank replies, with
      25 discharges and 22 hits. The disabled cue followed the seat report. No Tactical
      click sample played on navigation. World combat sounds continue across pages.
- [x] The new recording was checked at normal and quarter speed. The short paired export
      uses run 186 only. Reindexing the same reactor from slot 20 to 18 to 17 is not a new
      target. The earlier 184 recording showed an actual change of cell.
- [x] Corrected the release payload's generated compatibility entry after the inventory
      test failed. The rerun passed 568 tests, formatting and both architecture checks.
      Fire-result packets, the window ledger, target solutions and save migration passed
      their separate local checks.
- [x] Run 191 reproduced the MAP error from run 184. The ship icon interior and
      edge both measured 227 in green. The miniature's MAX blend equation remained
      active when the effects batch was empty. Run 193 restored normal blending after
      the folds. All 22 settled MAP frames measured 127 inside and the edge measured 227.
- [x] CAMERA failed the corner and meter checks before the correction. Runs 192 and
      193 measured 3 px strokes in the 1600 × 900 client. The hull meter begins at
      (1299, 269). TARGET has a 12 px gap after the cap with the live hull range.
- [x] Run 193 recorded 959 frames in 59.06 seconds. One manual FIRE produced a bank
      reply with two shots and two hits. The recording includes boot, acquisition,
      CUT, restore, POWER, FIRE, HOLD and all six pages. The selected tests, formatting
      and both architecture checks passed. Checked playback at 1× and 0.25× and
      decoded the 23.8 second paired export with both audio tracks. Its 60 fps timeline
      repeats captured frames. The game captured about 18 fps during assembly and
      15 fps during the reply phase. Matching playback positions cannot establish
      identical motion at that sampling rate.
- [ ] Compare assembly and shield onset with uninterrupted shield disclosure. The live
      return sometimes reads NOT READ and the bubble disappears. The demo retains
      a shield. Keep the game result authoritative. See the decision list for the
      limits on camera position, contact labels, readings and individual impact events.
- [x] Run 194 reached DONE on the primary display at (480, 246) with focus and
      a 1600 × 900 window. Ship 6 had five contacts. Contact 1 was LOCKED with
      a DEEP scan of quality 864. No firing or engagement order was active.
- [ ] Owner review and acceptance remain open.

- [x] Owner clarification. Compare the presentation of real events, including
      lock and shot effects, at the moment each happens. Damage, reloads,
      target movement, battle duration and outcomes belong to the game.
      Keep firing inputs independent of rendering and the demo's timers.
- [x] Run 182 verified the six pages at 1600 × 900, in real time and at
      quarter speed, with 890 sampled frames. The first gold cells appeared
      at 1.750 s versus 1.717 s after the reference marker. The real order
      ended with DEEP 792 and LOCKED. The server reported 15 shots and 11 hits.
      Capture cost during combat reached 78.4 ms at p95 with NTFS compression.
- [x] Record without disk compression. Recheck the idle FIRE bands, the
      SHIELDS title, the event log baseline and multiplier. The multiplier
      regression failed on the old font and passed on the new one. The
      selected Gradle tests, format and both architecture checks passed.

- [ ] Recheck the manual shield window and CrewCodecTest on CI. The
      original open order still stores only region and duration. The
      release key has a separate variant so it cannot read a byte of
      the next saved field. Check a v4 open followed by another field,
      a named release, a late release and a window held by another grant.

- [ ] Verify partial Disable in TacticalVolleyTest and in the paired fight.
      Check the last hit, 1.6 s gold frame plus 0.6 s fade, cue, inset and
      follow-up keys. Repeat with a replaced contact, withdrawn row, changed
      power network and stale survey. Only a current DEEP report showing
      zero health on the original selection can show PICKS OFFLINE.
      The demo uses a 45% threshold. The server treats zero as offline and
      does not confirm destruction from a missing cell. Check NOW HER,
      WHOLE SHIP and DESTROY IT with a delayed aim acknowledgement and
      recharged banks. These keys only change aim. PICK AGAIN clears it.
      Confirm no new shot occurs until explicit FIRE. Check that a late
      impact or restored lock never sends another command.

- [ ] Run FireResultPacketTest and compare a mixed salvo and a delayed
      launcher hit arriving between draws. Check all the visible flashes,
      the camera response, the log and each sound against the delivered
      results. The bridge now reads up to 40 recent changes once per open
      screen. Single shots use their sequence and outcome. A repeated
      bank hit after a full packet omitted it must stay silent. CLASSIC
      still reads the original snapshot. The server supplies at most
      one bank impact per packet, so individual strikes absent from the
      report cannot be reconstructed. Check switching ships and losing
      the seat. Compilation and in-game recording are still pending.

- [ ] Capture two impacts on the same cell inside 300 ms, a collapsing
      shield, a destroyed part and a repaired or withdrawn cell. Compare
      beam colour, overlapping sparks, occlusion, the 28-segment ring and
      the 400 ms linear hull flash against Model.hits and Sim.land.
      The table uses the reported shield face and absorbed energy where
      available. A health drop without an associated bearing has no
      directional bias. Mount colours fall back to ice blue if the slot
      is absent from readiness. No shot direction is inferred from a
      selected part. Source calculations matched 65,010 cinder coordinates
      and 7,840 ring samples. Run TacticalSegmentTest and TacticalWavesTest
      and inspect the live and slow-motion footage before accepting.

- [ ] Compare the new table scale from selection through the last shield
      ripple. Check a tall hull and the original escort on TARGET, GUNS and
      SHIELDS. Confirm the ring and hull agree as the new contact arrives.
      Verify the shield fades on a confirmed collapse, drops immediately
      on lost disclosure and never changes the reported face charge.
- [ ] Capture a BETTER scan through DEEP. The sheet now tracks the
      matching seat report, with depth-tested edges and four inner rays.
      Check the client packet cadence for visible stepping.
      Source calculations matched 192 hull dimensions and 24,024 plane
      positions. Java and paired in-game verification are pending.
- [ ] Compare the DEEP light with Tac.scanline and Sense.step on first
      discovery, multiple batches and retraction. The seat receives a
      set of confirmed subsystem cells and no continuous per-zone clock.
      The thin outline highlights newly covered thirds once, at the
      demo's unfocused first-look rate. It makes no claim about scan
      completion, future cells or unseen zones. The display follows the
      server's longer horizontal axis, including X on a tie. Check the
      change in direction on a wide ship and the handoff to the next
      third in a recording. The timing calculation matched all 4,096
      coverage changes across 213,031 sampled positions. Java execution
      and comparison with the demo are pending.

- [ ] Verify the Tactical lock and tags in motion. Compare the first 340 ms
      of corner rotation, the 300–620 ms rim, the 350 ms line from the last
      visible position and the group labels against Tac.marks and Tags.draw.
      Check a delayed next solution, a revoked cell, a dropped lock, a cut
      through the focus and reduced motion. The gap must show no firing
      reticle. Check that the label stays clear of the shot inset and assessment.
      Source math checks covered 6,318 beam samples and 474 label fits.
      Compilation, the new regression tests and paired video are still pending.

- [ ] Run TacticalSegmentTest and TacticalHoloWordsTest. Verify the
      voxel shader in Minecraft at the first reveal, during a sweep
      and after a disclosure is removed. Compare how long each frame
      takes when lighting systems, changing tabs and moving CUT.
      The mesh now holds plating RGB, face normal and system slot.
      Brightness and opacity follow per-draw values in the vertex
      shader. Changing the lighting alone no longer uploads the mesh.
      The hull rim stays at full strength while the folds fade.
- [x] Cross-checked all 22 voxel uniforms with the shader declarations.
      A separate calculation round-tripped 7,236 combinations of
      swatch, normal and slot. Across 32,562 channel samples, the
      largest difference from the demo blend was below 0.00000012.
- [ ] Check the CUT handle in live footage at 58%, fully raised and
      while the contact sheet covers the table. Paint and input now use
      the same unrounded desk coordinates. Across 3,368 calculated
      layouts and eight cut positions each, the maximum position
      discrepancy from Tac.over was under 0.000001 pixels.
- [ ] Run TacticalMixTest, TacticalRevealTest and ClientAssetCompletenessTest.
      Check a direct pick, NEXT, a repeated pick, a tab switch and a
      rejected designation in game. The selection sound now waits
      for the requested seat's fresh designation, independently of
      the hull's arrival. Compare a shield collapse with a hull hit
      inside 500 ms. Each sound has its own repeat interval.
- [ ] Compare shield power and boost changes with the demo in isolation.
      The demo routes shield raises and boosts to repair. Its up and
      down samples are restricted to Science, so opening a window or
      stopping a boost stays silent. Tac.tap selects areas with picksys.
      The repair sample replaces the unused pickzone recording.
      Its 1.3 s source fades out at 1.199 s for the short cue limit.
      Check the tail in the live capture.
- [x] Checked 18 mono Vorbis files, durations, subtitles and event
      mappings. The short cues total 81,298 of 81,920 bytes. Decoded
      8 kHz fire and shielddown differ in RMS level from the reference
      PCM by +0.01 and +0.03 dB. The repair sample differs by +0.02 dB
      over the shared interval. These are sample checks only.
- [ ] Verify GUNS against a real port bank on cooldown and a ready
      starboard bank. The lamps now follow the family and sector of
      each mount. A mixed bank stays lit because the report does not
      identify which physical block is ready.
- [ ] In SHIELDS, open two manual windows and close one early. Compare
      the violet label, seconds, retained charge, banner and bubble
      from GUNS and SHIELDS. Confirm a second close cannot reopen it,
      an active transport retains its window, a seat change clears
      the readout, and the target shield is unaffected. Compare the
      compact request keys, colour row and overcharge values. Check
      window, boost and power cues against game.js and sound.js.
- [ ] Run TacticalHoloWordsTest, TacticalButtonIdTest and
      TransportWindowLedgerTest with the new cases. Source checks
      resolved 275 Tactical labels and six separate close keys.
      The client run and local build are pending.
- [x] TARGET now lays out the arrows, contact name and range from
      the unrounded table width. The disclosed range reserves its
      space before the name types on. Checked title and range
      separation in a separate calculation with the actual glyph
      widths, 461 logical widths, six scales and four range strings.
      Pending selection previews require the requested tracked token
      and a current report. Only the neutral capability labels appear
      until designation. No prior target's marks or controls are reused.
- [ ] Run the new contact layout and preview tests. On the next live
      recording compare the first 250 ms after a direct pick and NEXT.
      Confirm that a pending unconfirmed NEXT shows no name, that
      checks and crosses wait for designation, and that the distance,
      icon and arrows stay put as the name appears.
- [x] Run 170 stopped on confirmed Disable at 72.042 s. LOCKED, DEEP
      quality 792, 25 shots and 19 hits. Checked all 1,949 captured
      frames and decoded A/V. Verified all six pages at normal and
      quarter speed, 14 viewer tabs and 18 chapters including earlier
      orders. The GUNS FIGHT ALL label moved from (-3,-2) to (0,0)
      pixels relative to the demo. RGB error there went from 28.68
      to 11.15 including moving arrows. The gradient and rim follow
      Tac.big, with one shade per band instead of strips.
- [x] During the first 0.75 s of the sampled GUNS interval, stripe
      speed measured 20.19 demo units/s in the reference and 20.50
      in Minecraft. The demo then stalled 286 ms. Its clock caps a
      frame at 100 ms. Do not slow the animation to match a stall.
- [ ] The focused tests passed for 170. The full local test and
      architecture run was cancelled for foreground gameplay. Rerun
      after the machine is available. Keep builds, Minecraft launches
      and video work off the machine while the player is in Fortnite.
- [ ] Recheck the reveal with one client. From the markers, the gold
      components appeared at 1.717 s in the demo and 1.883 s in 170.
      A 178 ms gap at 1.096 s followed a 3 ms draw and a 3 ms capture.
      Compare from the first visible input on each recording. The
      demo marks after the click. Keep the real seat confirmation.
- [x] Run 169 held DEEP quality 792 and LOCKED, made a handoff at
      30.057 s, and stopped at 57.635 s after 19 shots and 14 hits.
      The server confirmed Disable. Checked 1,630 frames, decoded A/V,
      14 viewer tabs and all six pages at 1× and ¼×. The 18 chapters
      also include earlier orders. Assembly averaged 32.5 fps. Combat
      averaged 32.4 fps with 61.2 ms p95 and 131.8 ms maximum while
      another multiplayer client was open. No timeout on this run.
      All 633 selected tests passed with no skips, zero format findings
      and no architecture violations in source or bytecode.
- [x] Mean absolute RGB errors from 167 to 169 in tiles-169.csv
      went from 19.94 to 2.39 for guns, 22.85 to 6.17 for shields,
      19.52 to 1.29 for camera modes, 21.07 to 2.06 for fleet actions,
      26.45 to 14.88 for contacts and 16.84 to 1.33 for capabilities.
      Measurements include actual game readings. Readiness counts
      still come from the bank report. Reserve bars use magazine
      fractions and capacitor levels when the report is complete.
- [ ] Compare HOLD FIRE in motion after the changes in 170. The
      focused test covers reverse travel, the live GUNS clip covers
      forward travel.
- [ ] Check fire audio in isolation. The game measured -32.3 dBFS
      against -26.6 in the reference clip. Real impacts also sound
      underneath and must not be treated as UI button cues.
- [x] Run 168 exposed a sensor timeout during Disable. The seat held
      its report for 21 ticks at 1234 and 41 at 1254. It stopped firing
      with scan_expired and remained LOCKED. The next report arrived
      at 1256. The server reported a 2,029 ms delay in this fight.
      The cause of the delay is unknown. Retain the 20 and 40 tick
      checks and require a fresh fire order. The recorded 969 frames
      and audio stop before confirmation, so this is a failed fight.
      The recording is in review-film168/minecraft.mp4.
- [x] Tactical-capabilities-168.png shows the demo, 167 and 168 at
      LOCK. Mean absolute RGB error for the capability strip at
      x=0..813 and y=127..176 went from 16.84 to 1.38. The names,
      ticks and crosses still depend on the real DEEP reading.
- [ ] Reproduce the timeout with the new small notice and check it
      appears once while the STOP reason remains available in the log.
- [x] In run 167 all six panel headings moved from one pixel left and
      three high to the reference position. Mean absolute RGB errors
      from 165 to 167 fell from 23.54 to 5.63 for titles, 30.90 to 12.55
      for hints and 32.26 to 18.94 for the first control row. TARGET
      tabs went from 35.38 to 1.50. See Tactical-rails-167.png and
      rail-fit-167.csv. The whole GUNS panel got worse, 19.58 to 21.58.
      These crops include differences in the real readings.
- [x] The 167 recording reached DEEP, quality 792, LOCKED. Disable
      stopped the volley at 56.666 s after 20 shots and 15 hits.
      Verified 1,673 source frames and decoded the saved A/V. Played
      the six page comparisons at 1× and ¼×. The 18 chapters also use
      earlier orders. Assembly averaged 34.3 fps, combat 34.7 fps with
      53.6 ms p95 and 105.1 ms maximum frame time with two clients.
      All 630 selected tests passed, no skips. Format and both
      architecture checks passed after fixing two CRLF files.
- [x] Build 166 reached TARGET on the primary display at 1600 by 900,
      DEEP quality 864, LOCKED on 1 of five, with no engagement or firing.
      INFO, CUT to 57% and VIEW reset passed. All 629 selected tests
      passed without skips. Format and both architecture checks were clean.
      Opened all 18 tabs in tactical-review166.html.
- [x] Run 165 sampled the desk at the demo's 1800 by 1013 on this
      display. Its fight stopped at 47.792 s with 16 shots and 12 hits.
      All six pages are in Tactical-pages-165.png. The interactive
      client was also open. This recording averaged 44.7 fps during
      assembly and 39.5 fps during combat. Verified 1,607 raw frames
      and the encoded A/V.
      The chapter review combines 165 with earlier tests of other orders.
      Checked all six pages at normal and quarter speed.
- [x] Run 166 kept the key boundaries and text centres fractional until
      hit testing. Tactical-sampling-166.png and Tactical-footer-166.png
      show the demo, 165 and 166. Mean absolute RGB error at x=244..1599,
      y=0..57 went from 16.09 to 8.51. At x=20..1579, y=787..843 it went
      from 16.92 to 8.90. The same test on the title was unchanged.
      Tactical-light-166.png compares the reference with 164 and 166.
      At CUT the bow separation was 1.21 px and luma error fell from
      11.8 to 10.1 there and from 11.5 to 7.9 on the deck.
- [ ] Recheck the sampled canvas with only the recording client running
      and compare with the frame costs in 160.
- [ ] Compare GUNS and SHIELDS tile spacing and reserve bars, TARGET
      capability markers, and the remaining panel key borders and
      glyph positions. Keep real telemetry and disclosure intact.

- [x] Run 164 matched the sign of the demo's left component of the
      hull light. The prior vector failed a test of the left component
      at -0.42. The shader now gets the same model-space light as the
      fallback. All 626 selected tests, formatting and both architecture
      checks passed. TARGET was DEEP, LOCKED, quality 864, weapons idle
      on the primary display. Verified 18 viewer tabs.
- [x] Tactical-light-164.png compares the demo, 163 and 164 at CUT.
      Mean absolute Rec.709 luma error on the bow fell from 17.9 to
      11.8 out of 255 and on one flank from 12.5 to 9.1. The deck
      sample rose from 11.0 to 11.5. All four timed checks were
      within 5 ms of the reference hover. CUT bow separation was 1.52 px.
- [x] Checked sampling before changing materials. The running demo
      reported 1800 by 1013 internally, scaled to 1600 by 900.4375
      at all five checkpoints. Minecraft draws directly at 1600 by 900.

- [x] Run 163 reached TARGET at 1600 by 900 on the primary display.
      Five contacts, DEEP quality 864, LOCKED on 1 and weapons idle.
      All 625 tests in the selected suite passed with no skips. Format
      and both architecture checks passed. Verified 18 review tabs.
- [x] Isolated the larger CUT displacement in 161. Repeating the demo
      in 162 put the bow 4.75 px low even before touching CUT. Matching
      the running table clock as well as assembly age in 163 reduced
      the separation to 1.23 px folded, 0.97 px before the cut, 1.17 px
      at CUT and 0.81 px on reset. Phase errors were at most 5.4 ms.
      Both pitches were 0.36 rad at CUT. The slider geometry is unchanged.
      See Tactical-controls-163.png and table-alignment163.json.
- [x] Compared the exposed hull shading at the matched cut, especially
      the dark gaps near the bow and the lighter strip on the far side.

- [x] Run 161 reached the primary display at 1600 by 900 with five
      contacts, DEEP quality 864, LOCKED on 1, no engagement or firing.
      All 625 selected tests passed with no skips. Format, source and
      bytecode checks were clean. The viewer opened all 18 tabs.
- [x] Runs 158 and 160 captured one game client at a time. Idle flight
      seat resets were clearing the local camera during Tactical fire.
      Two regression tests reproduced the lost frame and ownership
      change. The local slot now distinguishes its two users. The same
      scheduler still budgets optical renders. Combat slot setups fell
      from 779 to one. The inset showed movement and real beam hits.
      Tactical-pacing-160.html compares actual screen draw times. In
      the first 30 s from ANSWER the rate went from 14.9 to 53.0 fps,
      p95 from 82.1 to 30.7 ms and intervals over 50 ms from 98% to
      0.3%. The recorder took 138 ms of the worst 162 ms frame.
      The new reveal averaged 57.4 fps with a 45.6 ms maximum.
- [x] The first turn tracked from input in both clients. The largest
      yaw residual through 300 ms was 0.027 rad, falling below 0.001
      by 1.5 s. No extra lead applied. Tactical-rings-160.mp4 and
      Tactical-list-160.mp4 compare demo, 158 and 160 at 1x and 1/4x.
      Run 160 confirmed Disable at 56.032 s with 25 shots and 19 hits.
- [ ] Run 161 bow marks were 1.22 px apart folded, 5.18 px at CUT and
      1.73 px after reset. See the phase check above. The face-only
      approach indication, optical
      angle, initial reveal, firing times and sound mix still differ.

- [x] Run 157 reached the primary display at 1600 by 900 with contact
      1 of five DEEP and LOCKED, quality 864, no order and no firing.
      The viewer opened 18 tabs. All 528 selected tests passed. Format,
      source and bytecode checks were clean.
- [x] Tactical-marker-157.png shows the reference, run 155 and run 157.
      The narrow dashes and hot centre now use the same falloff as
      vg.js. The red light is higher and farther right because the
      game provides a face. The bow mark separation was 2.41 px folded,
      5.49 px at CUT and 2.62 px on reset with frame times within 7 ms.
      The CUT discrepancy and exact direction remain open.
- [x] Run 156 used the picked contact's current, entitled silhouette
      for the rise ring and sparks while the seat confirmed the pick.
      This gives no pick surface, weapon control or new sensor access.
      Tactical-rings-156.mp4 shows the demo, run 154 and run 156 at
      normal and quarter speed. The ring appears by 67 ms and is also
      visible at 133 ms. The older game capture lacks both.
- [x] Verified shader highlights in the fight. The approach indicator
      became a green line on the collapsed face with its own moving
      point. Tactical-list-156.mp4 shows the demo, run 150 and run 156.
      The confirmed Disable came at 57.621 s with 23 shots and 17 hits.
      A separate run 152 stopped on reply 40 with one phaser offline
      and one cooling. Preserved the offline disarm rule.
- [x] Checked 1,622 game frames and timestamps, the six page pairs and
      all nine chapters at both speeds. The reveal measured −46.4 dBFS
      RMS versus −46.7. FIRE measured −32.2 versus −26.6 with different
      volley and impact timing. Both tracks are in Tactical-review-156.mp4.
- [x] Rechecked frame pacing in 158 and 160 above. Previously, with
      the interactive client also running, the reveal averaged 37.6 fps
      with a 280 ms worst frame, and the engagement averaged 19.5 fps.
      The largest gaps started 1,259 and 2,904 ms after the pick.
      Check the change to the detailed shell against the frame stall.
- [x] Checked the first turn with input timestamps from both clients.
      The older 30 fps reference marks the pick after the click call.
      Its draw trace contains a 44.9 ms gap near the pick. A separate
      live demo trace measured yaw 0.765 at 66.3 ms, corresponding to
      69.6 ms of the same exponential curve. Avoid a fixed lead based
      on video alone.

- [x] Build 155 reached TARGET on the primary display at 1600 by 900
      with five contacts, quality 864, DEEP, LOCKED and no engagement
      or fire order. All 527 selected tests passed. Format, source and
      compiled architecture checks were clean. All 18 tabs loaded in
      tactical-review155.html. The demo frames for the four controls
      follow the input times by at most 8 ms.
- [x] The blocked path now appears independently of YOU. The forward
      weapon glow was 0.81 px apart folded, 6.01 px during CUT and
      2.14 px after VIEW. Keep the residual during CUT under review.
- [x] Compared marker falloff and dash thickness in 157. The old game
      glow was softer. The centre of the sector puts it higher and to
      the right in the restored view. The SHIELD_ASPECT disclosure has
      six buckets. Do not infer an exact direction from the world.
- [x] Run 152 kept the hull level throughout. The order ended with
      bank_held while the lock was valid. A later launcher impact hit
      the hull without a confirmed Disable. The playtest correctly
      failed its Disable assertion. Preserved the 1,715 frames and audio.
- [x] Run 154 confirmed Disable at 58.559 seconds with 27 shots and
      20 hits. Roll increased through 0.042, 0.193 and 0.267 radians.
      The camera basis now applies the demo's pitch and roll to the
      hull, marks, beam impacts, shield and picks. The projector stays
      level. Compare the demo, run 150 and run 154 in that order in
      Tactical-list-154.mp4 at normal speed and quarter speed.
- [x] Verified all 1,855 frame timestamps and the six page pairs.
      The reveal averaged 48.9 fps and the engagement 40.3 fps. All
      nine chapter pairs played at both speeds. Tactical-review-154.mp4
      has 18 chapters and two audio tracks. Both reveals measured
      −46.7 dBFS RMS. The FIRE interval measured −26.6 in the demo
      and −32.0 in Minecraft with different impacts and fire rates.
- [ ] Align the initial light ring during a pending explicit pick when a
      current silhouette is available. The header now stays on contact 1
      throughout the handoff in first154.png. Keep the second resolution
      change, CUT and optical camera angle open. The real CAMERA feed in
      swing154.png shows a level ship after Disable. The tilt belongs to
      the hologram and cannot be assumed to be a physics update.
- [x] Checked the green moving light on a disclosed collapsed facing in
      run 156. The six-page recording 154 predates the shield approach
      indicator. The red point on the rim comes from Inside.path. The
      cyan YOU marker comes from Tac.over and has separate clip bounds.
      Only the centre of the disclosed sector is available in Minecraft.

- [x] Run 151 on the primary display reached TARGET at 1600 by 900,
      focused on contact 1 of five at DEEP and LOCKED with quality 864,
      no firing and no engagement order. All 523 selected tests ran
      successfully including the late pick guard. Formatting and both
      architecture checks were clean. All 18 viewer tabs loaded.
- [x] The unconfirmed second bow glow is absent in all three game
      poses. Only a launcher in the disclosed mount list lights as a
      tube at rest. Other cells remain selectable, with picks, damage
      and BLOCK view preserved. A uniquely identified spinal mount
      uses size 150. The largest connected forward red mark was 1.06 px
      apart folded, 5.71 px during CUT and 2.18 px after VIEW. During
      CUT the demo also had a detached 19-pixel patch to the left of
      its 518-pixel mark. Selecting the leftmost patch would give a
      misleading 16.59 px. Compared the same input times to within 6 ms.
- [ ] Keep the motion checks open for CUT, the first assembly ring,
      the second-stage hull resolution change and CAMERA. The demo
      shows a red contact near the table edge and the live view
      sometimes shows YOU instead. Check their separate sources.

- [x] In 148 the client held fire with 21 ticks since the last report,
      disarmed at 41 (tick 1441) and received a fresh report at tick 1458.
      The lock stayed valid. Server diagnostics logged a 1,850 ms stall.
      Retained all 1,056 frames as timestamped video with audio plus the
      failed run log. The scan expiry did not count as a Disable.
- [x] Run 150 used the same code as 148. Its 23 shots scored 17 hits.
      DISABLE followed FIRE by 27.89 s in Minecraft and 2.90 s in the
      demo. The captured 1,408 frames were ordered and nonblank. The
      sampled locked frame and MAP, CAMERA and FLEET stills matched the
      recorded pixels. Verified both audio streams and 18 chapters.
      Capture averaged 37.4 fps during assembly, 16.4 during the fight
      and 17.5 on CAMERA. FIRE averaged −32.4 dBFS in the game and
      −26.6 dBFS in the demo, with the first peaks at different times.
- [x] At 50 ms the picked contact had a visible readout in 148 and 150.
      Only the selected token's current scan tier is eligible. On a
      488 by 360 crop per side, x 0–209 and y 151–182, mean absolute
      channel error for the first 150 ms went from 17.91 in 146 to
      14.62 in 148 and 13.99 in 150. Ability checks still await the
      designation. At 426 ms in 150 the observer had 990 faces. By
      724 ms it had 8,290. This upgrade happened later in 148.
- [ ] In 148 the previous ship reappeared at 250 ms during an explicit
      pick. The new guard holds the projector at 250 ms until the reply
      or one-second timeout. NEXT keeps its shorter window. Both fight
      recordings predate the guard. Recheck a delayed server reply in
      the game. Do not use stale geometry to fill the initial interval.

- [x] Interactive run 147 reached TARGET on the focused primary display
      at (480, 246), 1600 by 900. Contact 1 of five was DEEP and LOCKED at
      quality 864 with no fire or engagement order. INFO paused spin at
      0.2853 and VIEW restored yaw 2.35022. All 520 selected tests passed.
      Format and both architecture checks reported zero issues.
- [x] Paused the reference immediately after drawing the first frame at
      or beyond each measured display time. Kept the normal 1600 by 900
      browser viewport. The five stills were 0.6 to 6.8 ms beyond their
      targets. The movies use the original continuous recordings. Checked
      all 18 tabs in tactical-review147.html including the updated controls.
- [x] The earlier red centroid included a second illuminated block on
      the game side. Reusing the 145 threshold and crop with eight-way
      connected regions over 12 pixels, the leftmost mark was 1.13 px
      apart folded, 5.54 px during CUT and 2.23 px after VIEW. Counting
      both marks instead gave 7.04, 5.17 and 13.78 px. See 151 for the
      mount disclosure fix.

- [x] Run 146 used the desk clock for the projection, block reveal, discovery
      highlights and orbit. Previously all shader phases depended on client
      uptime. A stalled render could skip the ship build while particles only
      advanced 100 ms. The regression starts at 874 seconds of uptime and
      crosses the old shader wrap. Server observation and impact timestamps
      still use elapsed game time.
- [x] Recorded all six pages after the header and orbit fixes. Checked
      1,204 increasing, nonblank frames at 1600 by 900, decoded the game
      audio and video and verified the 18-chapter comparison. All nine
      sections played through at 1× and ¼×. Sampled MAP, CAMERA and FLEET
      pixels matched the recording. The closest locked frame differed by
      0.23 intensity levels per channel. The capture averaged 38.0 fps in
      assembly, 17.4 in combat and 14.1 on CAMERA.
- [x] The server reported 11 shots and 8 hits. The focus read zero health
      on reactor 21 at tick 100 and moved to reactor 20 at 104. Firing had
      stopped by tick 280 with the lock intact. The comparison aligns FIRE
      and DISABLE separately. The interval was 13.49 s here and 2.90 s in
      the demo. Do not infer a fixed duration from one run.
- [ ] CAMERA still differs in angle and lighting. A 96 px drag gave a
      501 px span at 1.9 degrees in the game and 527 px at 4.1 degrees in
      the reference. Check the firing ship's permitted orbit and the
      target's actual attitude. The left readout still appears later on
      the first live contact. A stale observation occurred during reveal.

- [x] Run 145 measured the automatic spin in radians. It remained at
      0.2825 while INFO was open, resumed to 0.3267 at close and reached
      0.4665 during the cut. The slider had been starting a five-second
      camera hold. VIEW reset spin to zero and eased yaw to 2.35021.
      The test ended on a focused 1600 by 900 primary window, contact
      1 of five, DEEP and LOCKED at quality 864, without firing or
      engagement. All 519 selected tests ran successfully. Formatting
      and both architecture checks had zero findings.
- [x] Replayed the same controls in the supplied demo, using the game
      assembly times 4.825, 5.641, 6.083, 7.481 and 8.335 s. Each fell
      inside the measured interval for the corresponding demo screenshot.
      The 18-tab viewer labels the four updated controls separately
      from the earlier movies. Compared the red forward blocks in
      980 by 728 crops. In x 160–496, y 399–592, average positions of
      pixels with red above 150, 1.55 times green and 1.3 times blue
      were 8.77 px apart folded and 4.03 px apart during the cut, down
      from 29.27 and 54.55 in 144. Both the input handling and capture
      alignment changed. After reset the gap was still 13.83 px.
- [ ] Check the remaining offset on reset, grid orientation, scan pulse,
      self marker, header timing on the first live report and the
      difference between the exterior shell and the demo interior.
      Owner approval remains outstanding.

- [x] Run 144 corrected the arrow glyphs, the contact strip and its
      30 ms name reveal, and the CAM and HOLOGRAM keys. INFO now uses
      FRONT, MIDDLE and BACK. The five-pixel drag cut to 57% and VIEW
      returned it to 100% with lock held. The interactive client reached
      DONE on the primary display with quality 840, five contacts,
      DEEP, LOCKED and no fire or engagement order. Verified 518 tests,
      clean format and both architecture checks. All 18 viewer tabs
      loaded. The four controls use 144. The six-page film uses 141.
      Against the demo the mean channel error on the left arrow fell
      from 22.66 to 7.03 and the footer from 28.24 to 18.35. The six
      region readings still differ because their source data differ.
- [x] Recheck the cut pose while the INFO sheet is open. Tac.stage
      suspends automatic spin for the sheet, independently of the last
      manual drag. Timings between separately taken stills may also
      differ. Compare elapsed time in the moving camera.

- [x] Run 143 opened INFO from the folded readout and closed it with
      the corner key. VIEW restored the cut from 57% to 100%. TARGET
      remained locked with no fire or engagement. Verified 517 tests
      and clean formatting, source and bytecode checks. The four
      matching demo clicks exposed unsupported arrows in the area
      names, the missing VIEW glyph in the footer and a different
      footer width and anchor. The demo's SIM editor is excluded
      because its buttons would change the encounter directly.

- [x] Run 141 held lock and stopped on Disable after 28 shots with 21
      hits. All 1,647 submitted frames had increasing timestamps and
      nonblank pixels. The lock, CAMERA and final FLEET stills matched
      the sampled pixels of their recorded frames. MAP differed by
      0.37 levels per channel on average. Reviewed the six pages and
      checked playback of nine sections at normal and quarter speeds.
      Verified 18 exported chapters, 14 viewer tabs, both audio tracks
      and 515 tests. Format and both architecture checks were clean.
- [ ] At 150 ms the new readout was visible in 141 and still hidden
      in 139. The reference already showed it at 50 ms. The ship's
      real designation arrived later in the game. Mean channel error
      over the readout between 150 and 350 ms fell from 21.59 to 19.51.
      Compare the first current report separately from the click.
- [ ] With capture enabled the 141 draw rate was 39.1 fps in assembly,
      15.9 during combat and 13.5 on CAMERA. The longest combat draw
      interval fell from 511 to 133.3 ms but the median grew from 56.4
      to 64 ms. Do not infer a frame rate improvement from this run.
- [x] Run 142 caught a failed INFO click after folding the readout. Keep
      the failed stills separate. Do not count a painted button as proof
      that its hit area works. A separate format check flagged a 123
      character line in the new power reading helper.

- [x] Run 140 opened the interactive scenario on the primary display
      at (480, 246), focused at 1600 × 900. The test stopped on TARGET
      with five contacts, DEEP and LOCKED at quality 896 on contact 1.
      No fire or engagement order was active. The 514 selected tests
      passed with no skips. Formatting, source and bytecode checks
      were clean. Owner approval remains outstanding.
- [x] Run 139 used one game client. The 1,642-frame recording held DEEP
      and LOCKED at the end. Firing stopped at cant_fight_now after 23
      shots and 17 hits. From the Space press at the start of ANSWER
      the game took 34.08 s to Disable.
      Reviewed nine paired sections at both speeds, the 18-chapter
      export with both soundtracks, six page pairs and 14 viewer tabs.
      The recorder captured 44.7 fps during the reveal, 18.5 fps with
      a 511 ms gap during combat, and 13.2 fps on CAMERA. Its frame
      copies add work to the render thread. The reveal audio measured
      −46.8 dB RMS against −46.7 in the reference. Combat was quieter
      at −32.8 against −26.6. The tracks include different real hits.
- [x] In 139 a strike at 132449 ms continued from GUNS to SHIELDS.
      It faded at tick 12 of SHIELDS. A new strike at 135756 ms lit
      the bubble at tick 33. Checked 20 frames at quarter-second
      intervals. Neither restarted the blue wave on the table.
- [ ] The first reference survey ring appears near 2.5 s. The game
      already knew 127 parts about 196 ms into the reveal. Check
      partial reports separately. Do not invent completed zones.
- [ ] Match the phase of the automatic orbit for comparison. Before
      dragging the main continuous lit spans were 492 px in the demo
      and 487 px in the game. The slopes were +7.2° and −4.0°. After
      a 96 px drag they were 527 and 514 px at +4.1° and +2.6°.
      Count columns with more than six pixels above mean RGB 96.
      Keep the longest run, splitting where columns differ by more
      than six. Counting isolated stars gave an incorrect 677 px.
      Keep the real camera on its permitted chase orbit.

- [x] Run 135 captured GUNS and SHIELDS under incoming fire. The first
      strike had a ship-local unit bearing of (0.953, −0.095, 0.286).
      It retained its timestamp from tick 39 through the page change
      at tick 71 and was gone by tick 83. Three later impacts overlapped,
      including a strike from (−0.896, −0.156, −0.416). The red streak
      meets the fitted bubble along the same ray used for the pulse.
      A charge decrease alone no longer starts a wave. No wire changes.
      The 1,709-frame run held lock and stopped on Disable after 24 shots
      and 18 hits. These extra seven seconds of automatic rotation change
      the later camera angles. Keep this as a separate impact study.
- [x] The rendering isolation check failed on the original hit record.
      Moved the new desk to TacticalWaves.Hit, extended the check and
      kept the old renderer's input separate. The GUNS glass now starts
      at the requested transparency when first shown.
- [x] Retain the failure from 137. Contact 1 stayed TRACKED and DEEP.
      At client tick 1282 the report had been held for 28 ticks. The
      next recorded refresh was at tick 1299. Firing ceased with
      scan_expired between the 40 and 80 tick samples. The server
      logged a 7,263 ms overrun. Do not count this as a Disable. Added
      a separate report clock trace for current, waiting and expired.
- [ ] Compare the table scan wave at the first newly disclosed batch.
      The previous run incorrectly put a second blue ring at the centre
      of the table on incoming hits. The demo triggers that ring when
      a survey zone is first completed. The game discloses batches of
      subsystems, without the demo's zone completion events.

- [x] Interactive run 134 uses 9d8cf3714. The previous world saved
      all dimensions. At DONE the focused 1600 by 900 client was on
      the primary display at (480, 246) with five contacts, DEEP on
      contact 1, LOCKED at 864 and both firing and engagement off.
      The 510 selected tests passed with no skips and zero findings in
      format and both architecture checks. Played the nine Disable
      sections at normal and quarter speed. Checked all 14 review tabs.
      The viewer combines these with the earlier POWER and orbit runs.
      Owner acceptance is outstanding.

- [x] Run 133 includes develop through #1079. Verified 1,622 game frames,
      six 3200 by 900 still pairs, both audio tracks in the 18-chapter
      comparison and 12 local links. The 21-shot run scored 16 hits,
      stopped on loss of fighting capability 28.03 seconds after FIRE
      and held the lock. The demo stops earlier. Its reference for
      the expanded card already shows a disabled target. The game has
      one shield sector down at that point. Reviewed the atlas symbols,
      restored full-size caption at 85 percent opacity and retained
      the separate accessible palette.
- [ ] The contact card motion comparison aligns the icon switches
      separately on opening and closing. Tracked the white TACTICAL
      heading at 60 samples per second for 0.8 s per transition. Both
      travel 264 pixels and agree at 600 ms. The opening median error
      was 1 px with a peak of 48 px at 50 ms. Closing had a 0.5 px
      median and a 66 px peak at 33 ms. The capture includes repeated
      frames. Compare at higher native frame rates before changing
      the common rate of 12. The local card clip shows both transitions
      at normal speed and a quarter speed, without audio.

- [x] Run 130 recorded 23 expiry intervals on contact 1. The median
      was two client ticks and the longest was eleven. DEEP, TRACKED
      and OWN_SENSORS persisted through these gaps. The two buckets
      could still be present beyond the 40-tick age limit. Keep their
      values hidden then. Reserve the meter space to avoid shifting the
      weakest side, damage and emitter rows on every lost reading.
- [x] Run 131 opened and closed the contact card with a real mouse
      press during Disable. Compared the expanded six rows and collapsed
      six segments to Her at the same viewport. The first meter sample
      now starts at its actual level. Hull and shield changes ease at
      rates 6 and 8. A withdrawn value resets the animation. The lamp
      follows a confirmed polarization switch with reduced flash support.
      The 1,738 frames include 34 shots and 26 hits. All 510 selected
      tests passed. Format flagged a 127-column line, split in 6547e2a85.
- [ ] The demo resolves this fight earlier. An observer can receive
      fewer named ships, a hull range, or a different distribution of
      shield damage. The expanded card has no disclosed transport lock.
      Keep it unread until there is an authorized reading for that target.
      Neither the weapons lock nor the demo's scripted values qualify.

- [x] Run 129 opened revision 5fdff710c in a new interactive range.
      Run 126 saved all dimensions. At DONE the new window was focused
      on the primary display at (480, 246), 1600 by 900. Contact 1 was
      DEEP and LOCKED at quality 984. The other four shapes were present
      at resolution 16. There was no fire or engagement order. The local
      review links use 127 for the six still pairs and Disable chapters,
      124 for POWER and HOLD and 87 for the separate TARGET orbit.
      The viewer identifies the older footage. Approval remains open.

- [x] Rejected a centered test placement in isolated run 128. Both
      scans and all five returns were present at lock. At the first
      volley the phaser bank reported one OWN_HULL and one OFFLINE.
      Torpedoes hit but the first reactor was still healthy when signal
      quality fell to 177 then zero. The server broke lock and the order
      stopped with lock_changed before a confirmed Disable. The harness
      failed the run as intended. Restored the 33-block offset and
      compared the scenario and two probe files against the main tree.
      The 1,922-frame diagnostic capture is separate from the page pairs.

- [x] Run 127 corrected the firing inset's direction of travel. The
      inset uses the tangent of its elevation (0.34) while the main
      camera uses 0.30 radians. The requested elevation stays relative
      to the deck for contacts above and below. The eye remains on the
      permitted chase orbit with the same clearance and loaded-world
      checks. The previous 126 playtest remained open during recording.
- [x] The new reference capture and 127 both drag right by 96 pixels
      on CAMERA. The game requested yaw −0.36 and pitch 0.30. Before
      the drag the automatic sweep ran on different phases of the
      simulation clocks. The visible hull angles were +7.2° in the demo
      and −5.4° in the game. After the drag the lit hull spanned 527
      and 522 pixels and rose by 4.1° and 1.9° respectively. These
      angles measure the slope of the lit silhouette in the image.
      They do not measure the camera's pitch.
- [x] Recorded 1,619 game frames, played nine paired sections at normal
      and quarter speed and verified 14 review tabs. Whole-ship Disable
      fired 24 shots with 18 hits. The stop took 34.67 s from FIRE.
      The new demo recording shows the stop card after 2.90 s. The
      507 selected tests including seven lens tests passed with no
      skips and clean format, source and bytecode checks.

- [x] Run 126 opened the same badge revision as 125 on the primary
      display at (480, 246), 1600 by 900, focused. The previous world
      saved all dimensions. Automation reached DONE with contact 1 at
      DEEP quality 864, LOCKED, five contacts and no firing or engagement
      order. Compared the main and verification copies of the screen,
      badge tests and combat audio source.
- [x] Run 125 passed 505 tests with no skips and zero findings in the
      format, source and bytecode checks. The final client rerun omitted
      the Horizon and sandbox integration filters already run in 122.
      Playback verified all nine Disable and thirteen POWER sections at
      1× and ¼×. The recordings preserve the original presentation times
      for each of the 1,285 frames of 125 and the 1,459 frames of 124.

- [x] Run 125 used 9d4a4ed4e. The ten assembly samples showed a
      990-face return at 185 and 450 ms and 8,290 faces at 693 ms.
      The initial build ran at 55.1 fps while recording, combat at
      22.0 fps and CAMERA at 18.4 fps. These are capture rates.
      The game sound track measured −44.5 dBFS for the reveal and
      −32.1 for the first 2.9 seconds of fire. The corresponding demo
      measurements were −46.7 and −26.8. No alerts played in the 140
      logged sounds after the screen opened.
- [x] The recorded badge changed from green READY TO FIGHT through
      amber HURT, STILL FIGHTING to red CAN'T FIGHT. The combat-status
      bucket does not distinguish destruction from loss of capability.
      The first handoff moved from reactor slot 21 to 18 at 32.601 s.
      The order stopped after 11 shots and eight hits, 14.50 s from FIRE.
      All five silhouettes were still disclosed on FLEET. The six
      3200 by 900 comparisons use run 125. The 18-chapter video includes
      POWER and HOLD from 124 before the colour change. Verified all
      2,891 video frames and both audio streams, 14 tabs and nine file
      links. The manual orbit comparison remains from run 87.
- [x] Run 122 passed 509 selected tests without skips or failures.
      Formatting and both module boundary checks had zero findings.
- [ ] Owner review remains open. Compare the real firing intervals,
      camera attitude, variable detail during acquisition and the
      mix of station and world sounds. Keep the crew's actual range,
      contact labels, shield charges, damage and permission checks.
      A contact number stays visible until the scanner supplies a name.

- [x] In 122 the server reported the right face at zero. SHIELDS showed
      “1 side is down, charging up”. The recorded pick had 990 faces
      at 193 ms and 8,290 at 466 ms. The first lock transfer from slot
      21 to 20 happened at 33.004 seconds on the capture clock. Disable
      fired 24 times, hit 18 times and ended 32.07 seconds after FIRE.
      Captured 1,384 frames. Compared nine sections at both speeds.
- [x] In 124 POWER fired seven times and hit five times before HOLD.
      The capture has 1,459 frames. No alert tone played in either run
      after OPEN. Both logged internal explosions with a maximum gain
      of 0.05. The 122 assembly measured −46.6 dBFS against −46.7 and
      the 124 POWER interval measured −44.5 against −45.2. Live fire
      was quieter over the sampled windows, −32.8 against −26.8 on
      Disable and −36.6 against −30.7 on POWER. Combat volleys and
      damage sounds follow the actual ship and incoming projectiles.
- [x] Run 123 opened the audio and shield fixes at (480, 246), 1600 by
      900, on the primary display. Five returns, contact 1 at DEEP
      quality 984, LOCKED, no firing or engagement. The lock transfer
      comparison showed a green badge even for a damaged ship. Added
      a separate test for the badge colours and split presentation of
      disclosed combat condition from the state of the lock.

- [x] Compared POWER and HOLD in 115, then widened the real formation.
      The Horizon cruiser is at about 720 m. The torpedo boat sits
      inside the scanner cone on the aft quarter. Run 116 measured
      63.1 fps for assembly and 53.4 for the fight without recording.
      MAP and FLEET project the same live fire. FLEET draws the scale
      from world metres and animates orders from the issuing ship.
- [x] In 117 two remote contacts had no disclosed shell. In 118 the
      seat surveyed those contacts in turn, then selected Strake.
      In 119 the readings at lock and on FLEET were 100 for Strake
      and 16 for all four other ships. No change to sensor permissions
      or the number of shells transmitted per tick was required.
- [x] Checked 1,472 captured frames in 119. The live lock passed from
      reactor 21 to 19. Disable stopped after 20 shots and 15 hits.
      FIRE to combat loss was 36.30 seconds against 3.04 in the demo.
      The viewer aligns FIRE and combat loss separately. Both full
      recordings preserve their own elapsed time.
- [x] On 119 and 121 the only caution tone preceded OPEN. Warnings
      remained visible in the footer. The 119 reveal measured −44.7
      dBFS against −46.7. The first 2.9 seconds of combat measured
      −21.1 against −26.8. Internal explosions still reached full gain.
      SHIELDS showed the translation key when one sector went down.
      Run 121 captured 1,496 frames and confirmed HOLD after six shots
      and four hits. The reveal measured −46.3 against −46.8 dBFS.
      Added tests for the damage mix and both charging messages, then
      corrected the mix and the translation namespace. Run 119 passed
      508 tests with no skips and no format, source or bytecode findings.
      Played the nine Disable sections and the thirteen POWER sections
      at normal and quarter speed.

- [x] Matched the after-Disable state in run 114. The six pairs show
      TARGET at lock, then MAP through FLEET after confirmed combat loss.
      The firing order stopped after 28 shots and 24 hits. Both CAMERA
      views return to PICK WHAT TO HIT. Confirmed the six visible facts
      and heading rules. The game shows a size band and rated watts.
      The shell does not disclose total block count. The visible ship
      attitude, sector charges, contact identifiers and other ships'
      positions still differ. Draw rates without recording were 58.4 fps
      for assembly and 31.9 for combat. Checked all 14 viewer tabs.
      The final panel revision passed 428 focused tests, with no skips,
      formatting findings, source or bytecode boundary violations.

- [x] Run 113 opened build dab7cedf3 on the primary display at
      (480, 246), 1600 × 900, focused. Contact 1 was DEEP and LOCKED
      with quality 896, five contacts, no firing or engagement. The
      previous world logged that all dimensions were saved.
- [x] Run 112 passed 461 selected tests with no skips. Format, source
      boundaries and bytecode boundaries were clean. Played 13 sections
      at normal and quarter speed. From 0.30 to 1.00 s after FIRE the
      mix measured −28.8 dBFS against −29.3 in the demo. The following
      second measured −62.2 against −25.1. Keep the quiet intervals
      between actual events. A global increase would also raise the
      overlapping effects. Updated the panel rules and bottom inset
      after the recorded tour.

- [x] Measured draws with framebuffer capture off, another interactive
      world open and JFR on the smoke client. Run 109 showed 29.9 fps
      during assembly and 18.4 while firing. Reusing the surface buffers
      in 110 gave 36.6 and 17.6. Run 111 also omitted hidden terrain
      layers under the opaque bridge pages and reached 64.3 and 28.8.
      This is one workstation's client performance, independent of server
      tick rate. CAMERA, CLASSIC, overlays, secondary views, Sodium and
      Iris still draw terrain. Run 111 stopped after 28 shots and 21 hits
      with confirmed loss of combat capability. Checked all six pages.
- [x] Run 112 recorded 1,422 frames of POWER and HOLD. The battery was
      unresolved at tick 104 and the next reactor appeared at tick 108.
      The seat reported 12 shots and 9 hits. Decoded 2,987 video frames
      with both soundtracks. FIRE averaged −35.7 dBFS against −30.7 in
      the demo. The readout error was 14.3 / 16.4 early and settled.
      The main tour captures a different stopping point from whole-ship
      Disable. The video keeps the earlier Disable and orbit chapters.

- [x] Run 108 opened build 31478ff66 in a new playable range. The
      focused 1600 × 900 window reported (480, 246) on the primary
      monitor. At DONE the seat held contact 1 at quality 896, DEEP
      and LOCKED with five contacts, no volley and no engagement.
      The paired video for run 107 decodes with both audio tracks.
      The six new page comparisons put the demo on the left.

- [x] Run 105 matched all 95 font masks and checked the inset rims,
      shadow and status badge. A 1,595 ms server stall coincided with
      the focus becoming unavailable at tick 42. The volley disarmed.
      Kept the lock and scan checks unchanged. All 451 selected tests
      passed with zero skips, formatting findings or boundary violations.
- [x] Run 107 recorded a single Minecraft instance after the previous
      test world saved. Contact 1 reached DEEP at quality 896. The
      battery hit zero at tick 96 and the reactor took focus at tick 98.
      The run showed 12 shots, 9 confirmed hits and HOLD. Compared all
      six pages and two cuts. The 11.5 s FIRE window averaged −35.1 dBFS
      versus −30.7 in the demo. Separate Disable and orbit evidence still
      comes from the earlier runs.
- [x] Compared the TARGET readout crop in the three second assembly
      clips, scaled to 488 × 360 per view, x 0–209 and y 151–344.
      Mean absolute channel error on a 0–255 scale for the first 0.5 s
      and final 1.5 s was 24.3 / 36.6 in run 100, 27.3 / 16.7 in run 102,
      and 14.0 / 16.5 in run 107. This includes changing game data.
- [x] Check real presentation speed independently of the recorder.
      Run 107 stored 1,067 samples, averaging 19.2 per second during
      the reveal and 12.9 during firing. The test skips intervals under
      22 ms and copies a full image synchronously. A 60 fps export
      repeats samples and cannot prove smooth gameplay.

- [x] Run 102 recorded 1,224 frames, 17 shots and 14 hits. Verified
      both mode selectors and the sliding readout with actual contact
      rows. The 450-test suite passed, including the 35 ms stagger.
      All three static checks were clean. The loudest 50 ms of FIRE
      reached −20.7 dBFS in each recording. Across the entire sample
      Minecraft averaged −33.7 and the demo −30.7 dBFS.

- [x] Run 96 exposed the forward corvette masking the Strake. In the
      dedicated range, move that ship to the port beam and keep the
      original Endeavour phaser stations at (±8, 4, 2). Ordinary Fleet
      and Tactical scenarios keep their stations. Run 97 confirmed both
      beams hit, then stopped at the reactor because only one gun could
      clear the hull. Count those obstructions when waiting for cooling.
- [x] Run 98 stopped on an expired scan during heavy stalls. The log
      included a warning of 903 ticks behind. Keep the fail-closed rule.
      The 448-test run including Fleet and ScenarioFramework passed with
      no skips, format findings or source or bytecode violations.
- [x] Run 100 filmed 1,187 frames with a DEEP lock on contact 1. At
      tick 124 the battery was unresolved. At 128 the reactor appeared.
      A clear array continued firing while its sibling was obstructed.
      The HOLD sample reported 11 shots and 9 hits. The phaser centroids
      in the 1600 × 900 GUNS comparison were (397, 421) and (598, 445)
      versus (396, 418) and (598, 442) in the demo. The old bow cluster
      was at (377, 537). Reviewed 13 chapters at 1× and 0.25×. The FIRE
      window measured −35.3 dBFS RMS versus −30.7 in the demo.

- [x] Run 94 confirmed the side sensor blocks, thrusters, engines and
      four pink defence marks on GUNS. On SHIELDS the general glow
      cleared and the hit ring travelled across the active sector.
      The recording includes both CUT cycles, 17 shots, 14 hits and
      HOLD. There were 1,244 presented frames. Checked 13 chapters at
      normal and quarter speed, all 14 viewer entries and both audio
      tracks in the 2,987-frame export. The 11.5 s FIRE sample was
      −32.3 dBFS RMS in Minecraft and −30.7 in the demo.
- [x] Run 95 saved the previous world, then opened the interactive
      1600 by 900 range on the primary display at (480, 246). At DONE,
      contact 5 had a DEEP lock at quality 896. There were five contacts
      and no firing or engagement order. The playable build is 6379cdc06.
      The 419-test pre-merge run passed, with zero format findings and
      zero source and bytecode architecture violations.
- [x] Integrated develop through #1077 after launch. Checked the 4,437
      English strings for duplicates and compared them with the union
      of the Tactical strings and the five upstream AX-07 updates.
- [x] The merged tree passed all 528 selected tests with no skips.
      A 121-character comment in EngineFires from develop failed format.
      Shortened only that comment and reran the three static checks below.
      All three passed with zero findings or violations.
- [ ] Verify the live appearance with the owner. The enemy shell has no
      material IDs. Its marks use disclosed functions. Direction uses a
      reported shield sector. The range's formation, camera angle,
      contact identities, reactions and time to disable differ from the
      demo. The viewer includes the separate Disable and orbit runs.

Reproduction from a clean PowerShell session

```powershell
$env:VOIDCRAFT_TACTICAL_RANGE='1'
$env:VOIDCRAFT_TACTICAL_CAPTURE='1'
$env:VOIDCRAFT_TACTICAL_EARLY_CUT='1'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\verification\tactical-holo\playtest.ps1 -Smoke
$env:VOIDCRAFT_TACTICAL_CAPTURE=$null
$env:VOIDCRAFT_TACTICAL_EARLY_CUT=$null
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\verification\tactical-holo\playtest.ps1
```

The range checks use Fleet and ScenarioFramework. For the broader
merged-tree check replace those two filters with the AX-07 and
propulsion selectors below. Run separately from the interactive client.

```powershell
.\gradlew.bat --daemon --console=plain --max-workers=3 :test `
    --tests "*TacticalSegmentTest" --tests "*Tactical*Test" --tests "*Holo*Test" `
    --tests "*ConsoleStatusWidthTest" --tests "*ConsoleScreenLiteralsTest" `
    --tests "*TargetAimStripTest" --tests "*ContactPlotPanelTest" `
    --tests "*Fleet*Test" --tests "*ScenarioFrameworkTest" --tests "*ObfuscationInventoryTest" `
    --tests "*Horizon*Test" --tests "*SandboxScenarioIntegrationTest" `
    --tests "*CombatAudio*Test" --tests "*ShipAlert*Test" `
    checkFormat checkArchitectureSources checkArchitectureBytecode
# Additional merged-tree filters
# --tests "*AxEventTest" --tests "*PersonalWeaponSystemTest" --tests "*ThrusterPlume*Test"
# --tests "*EngineFiresTest" --tests "*ThrusterTrailHistoryTest"
.\gradlew.bat --daemon --console=plain --max-workers=3 checkFormat checkArchitectureSources checkArchitectureBytecode
```

## Earlier playable builds

- [x] Run 91 replaced run 88 after its normal save. The new window
      reached DONE at (480, 246), 1600 by 900 with primary focus. The
      player has five contacts and a confirmed lock on contact 5 at
      quality 896 with a DEEP scan. No volley or engagement was started.
      Rerunning the targeted suite on the same sources passed all 416
      tests with no skips, formatting findings or architecture violations.
      Full visual identity and owner acceptance remain unverified.
- [x] Run 88 reached DONE in the focused 1600 by 900 window on the
      primary monitor at (480, 246). Contact 5 had a DEEP return of
      quality 896 and a confirmed lock. Five contacts were present.
      Automation stopped with no firing or engagement order.
- [x] Review visual, audio and functional differences in the paired recordings.
- [x] Publish local review links and bring the playable scenario to the primary display.
- [ ] Obtain the owner's acceptance.
