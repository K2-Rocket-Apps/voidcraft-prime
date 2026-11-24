# Repair drone fit and animation

The MP4s show the Blockbench 5.2.2 viewport at 30 fps. Each class has a startup recording and a stowing recording
that plays docking approach, capture and shutdown in sequence. The occupied bay recordings play the drone, door,
clamp and lift rigs together inside cutaways of the fitted ship hulls. The short flight above each hatch follows
an illustrative vertical path.

| Bay | Light | Standard | Capital | Occupied cycle |
|---|---|---|---|---|
| Endeavour and Endeavour 3 | [Cradle](blockbench-endeavour-light-occupied.png) | [Cradle](blockbench-endeavour-standard-occupied.png) | — | [Standard](blockbench-endeavour-standard-cycle.mp4) |
| Endeavour 2 | [Shared cradle](blockbench-endeavour-light-occupied.png) | [Shared cradle](blockbench-endeavour-standard-occupied.png) | [Cradle](blockbench-endeavour-capital-occupied.png) | [Capital](blockbench-endeavour-capital-cycle.mp4) |
| Strake | [Cradle](blockbench-strake-light-occupied.png) | [Cradle](blockbench-strake-standard-occupied.png) | — | [Standard](blockbench-strake-standard-cycle.mp4) |
| Bastion | [Lift](blockbench-bastion-light-occupied.png) | [Lift](blockbench-bastion-standard-occupied.png) | [Lift](blockbench-bastion-capital-occupied.png) | [Capital](blockbench-bastion-capital-cycle.mp4) |

| Drone | Startup | Stowing and shutdown |
|---|---|---|
| Light | [Video](blockbench-drone-light-startup.mp4) | [Video](blockbench-drone-light-shutdown.mp4) |
| Standard | [Video](blockbench-drone-standard-startup.mp4) | [Video](blockbench-drone-standard-shutdown.mp4) |
| Capital | [Video](blockbench-drone-capital-startup.mp4) | [Video](blockbench-drone-capital-shutdown.mp4) |

## Asset changes

The outer leaves lift clear of the roof before sliding onto guides supported by the adjacent hull skin. The exposed
edges have a steel web, seal and rubbing strip. Their top faces retain each ship’s plating. The Strake stacks both shutters on the outboard wing to clear the raised inboard skin. Bastion’s inner gate
unseats underneath the deckhead. A break in the vertical rails leaves the gate sweep clear.

[Earlier Endeavour door edges](blockbench-endeavour-door-before.png) · [Revised edges](blockbench-endeavour-door-after.png)

The stowed tools previously extended below the landing pads by approximately 0.40 model units on Light, 0.75 on
Standard and 1.81 on Capital. Extended landing struts leave the tools above the platform. Four grade-specific
clamp adjustments place the pads against the skid rails. Capital sits 2.25 model units aft to center its longer nose
in the Endeavour 2 hatch. Its folded X range is −18.84 to 18.84 units and Z range is −21.88 to 21.95 units.

Light starts in 1.875 seconds, Standard in 2.5 and Capital in 3.25. The rear booms and auxiliary manipulators
follow the leading mechanisms by a fraction of the stroke. Parked skids, clamps and sensors hold steady.
The Capital sensor attends the component work instead of swinging through 150 degrees mid-task.

## Reproduction

Run the tools from the repository root with Blockbench’s local MCP bridge listening on port 8787. The scripts
open the editable models, evaluate the actual Blockbench rigs, and use FFmpeg to encode the viewport.

```sh
python3 verification/repair-drone-fit/capture.py --hulls <fitted-TSVs> endeavour/standard drone/light drone/standard drone/capital
python3 verification/repair-drone-fit/capture.py --hulls <fitted-TSVs> strake/standard bastion/capital endeavour/capital
python3 verification/repair-drone-fit/capture.py --hulls <fitted-TSVs> --stills-only endeavour/standard endeavour/capital strake/standard bastion/capital
python3 verification/repair-drone-fit/measure-flight.py
python3 verification/repair-drone-fit/check-sweep.py <directory-of-fitted-Census-TSVs>
```

For a full source rebuild, run the Stage 3 geometry script first, then `fit_geometry.js` once on the newly
constructed model before texturing. Run the class configuration and `anim_gen.js` for drones or the bay scripts and
`bay_anim.js` for bays. The revised generation retains the original rig names and UV conventions.

The flight report samples all eight transformed corners of each solid cube at 30 Hz, with exhaust flames excluded.
Horizontal radius is yaw independent. Vertical coordinates are relative to the entity’s render center in blocks.
[Flight bounds](blockbench-flight-bounds.json)

## Occupied clearance

`check-sweep.py` reads the fitted ship block coordinates from the census, including both Strake orientations and
the half-cell offset on Bastion. It samples translated and rotated cube bounds every 0.05 seconds through the lift,
gate, authoring flight path, capture and closure. Bounds overlap beyond 0.03 model units fails the check. It also checks
each clamp against its own skid rail and the occupied drone against the doors, coaming and capture-guide pads.

All 29 hull, berth and supported grade combinations passed. The measured gap between the worst-case Z envelopes of
neighboring Bastion iris mechanisms is 4.294 model units. A value of zero in the clamp contact table means the
surfaces coincide. A positive value measures compression of the rubber pad in model units.
[Sweep results](blockbench-sweep.json)
