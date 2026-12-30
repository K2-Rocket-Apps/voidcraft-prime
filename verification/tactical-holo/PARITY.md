# Tactical comparison log

Owner approval is pending. An item is checked only after its result has been observed in the real client.

## Comparison setup

- [x] Start isolated Fabric clients without changing the player's saved options or worlds.
- [x] Stage an Endeavour and the actual powered USS Strake, select her by reported position and wait for DEEP.
- [x] Compare ten elapsed times in the Strake reveal, plus stills of all six pages.
- [x] Record the full game framebuffer with presentation timestamps and a game-only audio track.
- [x] Record the demo with the same console viewport and action sequence. Check playback at 1× and 0.25×.
- [ ] Compare equal poses, crop, scale and scan state. Keep telemetry differences visible and explained.
- [ ] Repeat on the smaller layout, check reduced motion and flash, and validate observer isolation and bandwidth.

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

## Handover

- [ ] No unexplained visual, audio or functional differences in the paired review.
- [ ] Publish local review links and bring the playable scenario to the primary display.
- [ ] Obtain the owner's acceptance.
