# The look of supercapital and strategic parts

The rules for the models of the 29 graded families in ADR-0174's two new classes. `scripts/five_class_models.py` holds the
materials, casings, checks and previews named here, and `scripts/test_five_class_models.py` enforces every rule marked (T).

**What is wrong today.** Light, standard and capital read as steps on the flak cannon because each has more barrels (1, 2, 3),
a bigger house (8, 10, 12 px wide) and darker steel. The two new classes have no turret at all, 23 more of their families are
the standard cube with a coloured band, and their transport inhibitor and holo projector are smaller than the capital ones.

**Silhouette.** Capital is a flush box. **Supercapital is a jaw**: two armour belts below and a brow above clamp the working
part. **Strategic is a cage**: upright corner rails tied by one belt, with the working part furthest out of all. Cover the
colours and the outline must still say which is which. Each class has more of the working part than the one before (barrels,
tubes, coils, lenses), never the same part scaled up or striped.

| | Supercapital | Strategic |
|---|---|---|
| Belts and rails stand out (front, walls) | 2 px, 1 px | 3 px, 2 px |
| Working part stands out: outside the hull / where crew walk | 4 / 3 px | 6 / 4 px, the limit (T) |
| Block that never turns: every wall (T) | 1 px, working part 2 px | 2 px |
| Plate, steel, dark, recess (T) | `#9698A6` `#4E5060` `#2B3038` `#171A1F` | `#68747A` `#2E363C` `#1E2125` `#0F1215` |
| Mark, mark's dark, lit core | `#C6B0F0` `#583E8C` `#E2CCFF` | `#96E8F0` `#184654` `#ECFFFF` |
| Class mark (T) | two 2 px bands, 1 px apart, from row 9 | one 4 px band, bright seam, dark diamond |

**Class marks.** Keep the bands of the flat textures (`class_band`, `capped`): low on the front and on every wall. Never add a
second accent colour for the class. The greyscale contrast test the plan calls `ComponentClassBandContrastTest` was never
written in Java; the check is `test_the_two_classes_read_apart_from_every_other_in_greyscale` (T).

**Lit parts mean something.** Power and throats are amber `#E8A317`, coolant `#2E9ED6`, danger `#D64545`, and the class core
colour is only for lenses, seams and rails. A part with states (heat, load, glow, condition) lights by state and keeps one shape.

**Pixels.** 16 to a block, 32 for the four transporter families, one size over the whole model (T). Use whole pixels for boxes;
crop, never stretch. One 64 px texture a model (128 px for the transporter families).

**Detail.** Every detail is one of: a plate with an edge you can see, a recess, a trunnion or hinge, a recoil sleeve, a feed or
cable that starts and ends somewhere, fins on what gets hot, bolts at a plate's corners, a warning strip beside what moves or
fires. If it cannot be named, leave it out. Chamfer with a box turned 22.5 or 45 degrees; do not turn anything else.

**Hard rules.** Collision, selection, light and states never change. A block that hides its neighbours' faces stays closed: a
recess opens on one side only and keeps a 1 px rim (T). The pattern buffer breaks this today in every class, so its new model
must close it. Only `flak_cannon`, `power_conduit`, `transporter_inhibitor` and `holo_projector` hide nothing. Proud parts keep
1 px clear of the block's edges (T), and the model sets `"ambientocclusion": false` (T) so that Minecraft lights each face from
the cell its `cullface` names, not from inside the hull. Eleven families never turn (`pod` below): all four walls must match (T).

**Quads.** 110 a block (T) except: spinal, Nullstar, reactor 120; thruster, lift engine, search, survey, transporter core, pattern
buffer 100; flak base, inhibitor 90; conduit 60, because ships lay it in long runs. Flak turret: 260 within 32 m and plain boxes
beyond (the capital turret is 60). The bare casing takes 62 to 70; `walls=False` saves 20 to 32.

| Family | Supercapital | Strategic |
|---|---|---|
| flak_cannon | low, wide sloped house; 4 barrels, two over two, in recoil sleeves; a drum each side | caged tall house; 5 barrels, three over two, in one jacket; feed tower, tracking dish |
| beam_mount | 6 px barrel, two cooling collars, lit lens | 8 px barrel, four fins, stepped muzzle ring |
| spinal_mount | two heavy rails with a lit slot between | four rails round a deep bore, capacitors between |
| phaser_array | two amber strips under one hood | three strips, each further out |
| nullstar_launcher | eight-sided breech door, four clamps | open iris, lit throat, eight clamps |
| launcher_mount | two tubes side by side, hinged doors | four tubes, two over two, blast lip |
| launcher_magazine (pod) | two racks behind slots, roof hoist | three racks, hoist ring and blast rails |
| pointdefense_mount | one four-barrel cluster in a ball | two clusters, one over the other, eye between |
| thruster | square bell in three steps, four rams | wider bell in four steps, cross vane, rams |
| main_engine | 12 px bell with heat ribs | 14 px bell, inner ring, coolant pipes |
| lift_engine | three thick turned vanes | two layers of vanes, lit from under |
| reactor_core (pod) | amber slots between coolant ribs | full-height amber column, bolted roof plug |
| power_storage (pod) | two cells a wall, charge bars | three cells, bus bars over the roof |
| power_conduit (pod) | 8 px trunk, a collar on each arm | 10 px trunk, collars and a caged hub |
| shield_emitter (pod) | one-ring dish on each wall | two-ring dish, four prongs |
| search_array | one bar antenna on a yoke | two crossed bars and a feed horn |
| survey_array | one hooded lens, two finders | three hooded lenses round a finder |
| life_support_unit (pod) | two strapped blue tanks a wall | three tanks, pump block, roof fan |
| jammer_array (pod) | six short spikes a wall | twelve spikes round a lit core |
| decoy_launcher (pod) | six tube mouths a wall | twelve mouths, warning strip |
| gravity_generator (pod) | one lit collar round the waist | two collars, gyro cap on the roof |
| warp_coil | four winding ribs round its axis | six ribs, double end rings |
| tractor_emitter | three-prong claw round the lens | four-prong claw, second focus ring |
| hull_field_emitter (pod) | blue facet in a clamp | taller facet, four clamps |
| cloaking_device (pod) | its own violet core behind a cross brace | core behind three nested frames |
| transporter_core | two coil stacks beside the column | four stacks, heavy head and foot |
| pattern_buffer | closed cabinet, one tall window, two tanks | three tanks, ringed window |
| transporter_inhibitor | four coils, larger than capital's | five coils, double bracket, full width |
| holo_projector | wide table, braced posts | widest table, four projector towers |

`TransporterEquipmentRenderer` draws on the core's front at x 4 to 12, y 1 to 14: let nothing stand out there. It
also draws the core's lights on these two pattern buffers, because its `isBuffer` names only the two older ones: fix it with them.

**Overlap with pull request 459.** It gives light, standard and capital new sculpted meshes in 17 of these families (not flak,
Nullstar, life support, gravity, warp coil, tractor, hull field, cloak or the transporter four) and a `condition` state. It has no
model for these two classes. If it lands first, their blockstates need that state, and any of the 17 without its own model must
get one, because the flat generator cannot recolour a mesh. Its meshes also stop at the block's edge, so ours stay element models.

**Making one.** Write `scripts/render-five-class-<group>.py`: build with `casing` (a block with a front) or `pod` (one that never
turns), add the working part with `box`, `sided` and `around`, collect `family_files`, and end with `run`. The flak turret is
`Model(..., moving=True)`, previewed with `posed`; its inventory picture is `family_files(..., item=...)`. Add the family to
`OWN_MODELS` in `scripts/render-five-class-textures.py` and `git rm` the flat textures its `--check` then lists. Preview
with `model_sheet`; `python3 scripts/five_class_models.py sheet DIR` draws all five classes side by side.
