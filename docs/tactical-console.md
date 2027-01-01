# The Tactical console

Issue #162 built this console, and [ADR-0050](decisions/0050-tactical-console-information-design-and-readiness-channel.md)
records its decisions. A Tactical operator uses it to fight the ship. It answers, in this order:
what am I shooting at, can I hit it, what can I shoot with, what is protecting me, and what is going
wrong.

## The holographic console (the default since Issue #505)

The console opens on TARGET. Use a number key or click a tab. V advances one page.
H opens Help. F makes the current view fill the table. I opens the camera and Y returns to TARGET.
J opens the local page selector. O opens the command list for scan, pursue, fight all, centre and
Science mark. Escape closes a panel or full view before it releases the seat.
For a powered ship and opponents, use the [Windows playtest](../verification/tactical-holo/PLAYTEST.md).

| Key | Page | Controls |
|---|---|---|
| 1 | TARGET | T designates the next contact. Drag to orbit, right-drag to pan, scroll to zoom. Click the name to open MAP. |
| 2 | MAP | Drag the holotank. Scroll to zoom. Click an observed contact to designate it. |
| 3 | GUNS | Choose a weapon family, fire a bank or individual mount, or change the fire-control sensor mode. NULLSTAR has its own confirmation. |
| 4 | SHIELDS | Inspect all six faces, charge, boost, colour, power and transport windows. |
| 5 | CAMERA | HER follows the designated track. CHASE shows your own ship. C cycles available views. |
| 6 | FLEET | Review the observed contacts and current designation. Linking and formation controls are unavailable. |

**Choose an aim.** Press T. A question mark means the seat lacks evidence. SCAN requests a survey
array if one is available. Science can take it back. A passing ship can lose its lock or move out of view.
Release with R. A selected system lights when the server returns the new aim.

- SYSTEM groups parts visible in the current report. Shift+1 through Shift+5 select weapons, shields,
  propulsion, power and sensors. Propulsion groups engines and thrusters where the scan only reports a family.
- POWER selects generation and storage. Select a bus by letter to restrict the order to that scanned network.
  Membership is versioned. Select again after a change. The current report holds 16 parts and up to eight buses.
- BLOCK toggles individual parts. The BOX switch changes a drag into a selection of visible marks.
  CUT clips the disclosed shape. It cannot reveal an unscanned room.
- AREA chooses one of six hull regions. Click the hull to preview its region and double-click to designate it.
- SHIP starts at generation, then weapons, remaining power and propulsion. Choose DESTROY and confirm
  a second time for a whole ship. FOCUS concentrates the order and SPREAD divides eligible mounts across
  up to eight points. Target selection alone never fires.

**Fight.** Space fires bearing weapons. G requests a torpedo salvo. E toggles ENGAGE ALL, C opens or steps
the camera and Esc leaves the seat. Check the SHIELDS or FLEET event line. A shot can
fire and miss. The old single-button path still handles the classic controls. Block and network selections
send a bounded mask or versioned label with a menu ID and contact token over `voidcraft:target_set`.
The server checks the menu, ship, session, designation and disclosed entries before changing the order.
A zero mask on MAP requests a fresh centre designation. The station resolves the token in that seat's
observer ledger. Labels for individual enemy shield faces require six disclosed charges in region order.
When the list is shorter there is no reliable mapping between the entries and the faces.

**Listen.** Controls stay silent. A short sound follows a confirmed selection, a lock or a fresh analysis.
The quieter combat sounds follow the station's fire results. Offline feedback requires a previously
working part that now has zero health on the same contact. A missing scan does not count as damage.

**The classic console below is kept for one release.** Open H then CLASSIC for the previous holographic screen.
Its CLASSIC control opens the original panel. H on that panel returns to the new layout, and `-Dvoidcraft.tactical.layout=classic` opens it by default. The harnesses
that look for the classic screen's class or click it by position pass that property (`verification/tactical-banks/`,
`holo-consoles/`, `engage-console/`, `issue-286-viewscreen/`, `combat-fixes/`, `hull-defense/` and
`scripts/moving-endeavour-smoke.py`). Those that press keys by button id through the menu
(`scripts/combat-scenario-smoke.sh`, `scripts/player-usability-live.sh`, `verification/fleet-battle/`,
`scripts/bug-recorder-smoke.sh`) work with either screen, because both are the same menu; the bug recorder's frame
timings now time the holographic screen's frames.

`verification/tactical-holo/capture.sh` is the real-client tour of the holographic console; its README records what
each run showed.

### The same look everywhere else (Issue #505, ADR-0135 Amendment 3 B8)

- **The combat HUD** draws the console's holotank, small, in place of the flat plot, with the plot's contact list
  beside it (`HudHoloTank`). It is still ADR-0094's compact HUD, at most GUI scale 2, cycled with H.
- **A seated pilot's canopy and the main viewscreen** mark the selected contact with the console's own reticle
  (`HoloTargetReticle`): the same fly-in, bracket slam, closing rings, lock flash, degraded shake and shatter.
- **The Science console** leads each contact row with the console's relation mark and shows a target card: the
  seat's own designation, or otherwise the ship's Tactical target, with its hologram, lock, range and closing rate
  (`ScienceTargetCard`). A long-range array (ADR-0184 D9) adds contacts to the same picture: heard all round from
  their emissions, never better than BASIC, so a contact only it holds shows no class until another array scans it.
  The survey log of space objects is not on this console yet (Lumen's `survey_log`, `inspect survey`).
- **The Tactical console's monitor face** wears the holographic style; its words are unchanged.

## Layout (classic console)

The panel is 476×266 scaled pixels. At the GUI scale a 1080p display picks automatically, that fits
on one screen with no scrolling.

```
┌ Tactical console   Condition !! CRITICAL ─────────────────── [ENGAGE ALL] [Shields: BLUE ▸] ─┐
│ Port !! collapsed   Fore ! overcharge stress   +2 more                          (alert band) │
│ TARGET                                     │ WEAPONS                    Cap        Heat      │
│  Tgt 7   Scan classified 99%               │  W1 spin  ~ CYCLE 3s       ! 100% low  !! 200%   │
│  Sol 100% shield emitter stale             │  W2 spin  !! OVERHEAT      ! 100% low  !! 200%   │
│  Rng 16/16   Brg 338°–360°                 │  W3 beam  !! NO PWR        !! 15% cut  ! 65%     │
│                                            │ » W1 HIT SHIELD Tgt 7 aft held -250        2s  │
│  Size 16/16   IFF 4/4                      │ ORDNANCE                   Mag        Heat      │
│  Mot moving   Conf ~ 30% 60s               │  L1 torp  ~ CYCLE 5s       3/4 +10s   !! 200%   │
│  Plot vague                                │  L2 msl   ! MAG EMPTY      ! 0/12 +3s  !! 100%   │
│ LOCK                          +1 other     │ POINT DEFENSE                                   │
│  (shared lock indicator: ring, meter,      │  Array ! mixed 2/3/1                            │
│   state, quality, reason, jamming)         │  Engaging ! 1 of 2   State !! 1 offline         │
│ TARGET SHIELDS                             │ OWN SHIELDS          Pwr        OC              │
│  Shields ! raised                          │  Fore   100%   ! low 95%  > 130%       [N][B]  │
│  Str 16/16                                 │  Aft    !! DOWN  fed      100%         [N][B]  │
│  Faces ~ UNKNOWN (role)                    │  ...one row per region...              [N][B]  │
│  Freq ~ UNKNOWN (role)                     │                                                │
│ EWAR                                       │                                                │
│  Intf !! severe   Jammed ! 1 of 2          │                                                │
│ [Next target] [Release]                    │ [Fire W1][▸][All][Launch L1][▸][off][auto][man]│
└────────────────────────────────────────────┴────────────────────────────────────────────────┘
```

**Tables.** Weapons, ordnance and own shields are tables, with one row per mount or region and
column headings on the section's heading row.

**No wrapping.** No line ever wraps. Text that does not fit its place is cut short with an ellipsis,
so a row is always where its box puts it. Each own-shield row is level with its own overcharge
buttons.

**Overflow.** A list with more lines than its box shows `+N more`.

**Commands.** Every button submits a command through ADR-0018's pipeline. Issue #162 added no
command kind; the shield colour control (below) submits `voidcraft:shield.set_colour`, and the
Banks page (below, [ADR-0071](decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md))
submits `voidcraft:weapon.request_bank_fire` and `voidcraft:pointdefense.set_mode_all`, and the
Tractor page (below, [ADR-0072](decisions/0072-tractor-beam-simulation.md)) submits
`voidcraft:tractor.set_mode` and `voidcraft:tractor.set_strength`. The ENGAGE ALL key (below,
[ADR-0087](decisions/0087-engage-all-ship-automation.md)) submits `voidcraft:weapon.set_engage_all`.

**Pages.** The tabs on the alert band (ADR-0119) and the number keys 1 to 4 choose Combat, Plot, Banks and Target.
The rest of this paragraph is history: before ADR-0119, the view selector on the designation row (the Plot button's place) steps what shows over
the section boxes: **Sections → Plot → Banks → Tractor**, then back to Sections. Its label names the
page a press shows next, and its tooltip names the page showing. Choosing a page sends nothing to the
server. The pages are `TacticalPage`'s constants in order. While any of this hull's tractor beams
holds a hull, the selector's label carries `TOW` after the page name (`Sections TOW`) on every page,
and its tooltip says why, so a beam left holding is never out of sight behind another page; the cue
is text, not only colour. The selector is 70 px wide, the designation row's Next target and Release
keys 64 and 48, so the widest cued label (`Sections TOW`) fits whole.

## Target page

Number key 4, or the fourth tab on the alert band, shows the designated target as a turning hologram
([ADR-0135](decisions/0135-tactical-v3-target-page.md) and its Amendment 1, plan Phase 4b). Everything on the page
comes from this seat's own sensor report, locks, silhouette store and eye, folded once by `TargetPageModel`; the page
sends nothing.

- **Left, 65% of the page:** the projector (`TargetProjector`, the command seat's pen).
  - Once the server has sent the contact's own exterior shell ([ADR-0134](decisions/0134-hull-silhouette-knowledge-field.md)),
    it shows that shell, captioned **SHAPE RESOLVED**.
  - Until then it shows the class glyph, captioned **CLASS GLYPH - SHAPE NOT RESOLVED**.
  - Otherwise it is empty, and the caption agrees with the read-out: **TARGET LOST**, **NO TARGET DESIGNATED** or
    **NO SENSOR PICTURE**. The caption sits at the projector's top left.
  - Colour is the disclosed relation, size the disclosed size band. The model turns slowly about its own vertical,
    because no orientation is disclosed, and it dims while the report is stale. Every edge carries a soft glow pass.
  - **Shields:** while `SHIELD_PRESENCE` is disclosed, an even bubble round the model, as bright as the disclosed
    strength band, with that band as a segmented arc over it (`SHIELDS`). Raised with no band disclosed, the bubble is
    at its dimmest and the arc is not drawn. No face is lit apart from another: the per-face charges name no face.
  - **Hull:** the disclosed hull integrity band as segments along the ground ring (`HULL`); a plain ring when none
    is disclosed.
  - **Holo dressing:** faint scanlines; when the target changes or its shape resolves, the frame traces in and the
    model assembles from the top over 0.6 s; a scan sweep passes over the model every few seconds.
- **Right:** in large type, the lock (its word, its progress or quality, a bar), the range and the closing rate.
  - The range is in metres from the operator's eye, rounded no finer than the fix's own error, or the disclosed band.
  - The closing rate is labelled **OPENING** when it is negative, and **RANGE RATE: STEADY** under half a metre a
    second.
  - Under them, one labelled row each: SHIELDS, FACES (`N raised, weakest x%`, while shields are up), HULL, WEAK PTS,
    MOUNTS and SUBSYS. A value that was not told reads UNKNOWN with its reason.
  - Under a rule, smaller and dimmer, the full read-out every Tactical surface shows, then this seat's locks while they
    fit whole (`+N more` beyond). Nothing is drawn under the command bar.
- **Damage is counted, not placed.** Weak points (`STRUCTURAL_WEAKNESS`), located mounts (`WEAPON_MOUNT_CELLS`) and
  resolved subsystems with how many read zero points (`SUBSYSTEM_INVENTORY`, `SUBSYSTEM_HEALTH`) are listed as counts.
  Their cells are in the target's own block frame and the shell's placement over it is not disclosed, so they are not
  marked on the model (ADR-0135 Amendment 1). On a Tactical seat the subsystem fields are Science's and read UNKNOWN
  (role).

## Plot page: 2D plot or radar

The Plot page draws the 2D contact plot by default ([`tactical-plot.md`](tactical-plot.md)). Its **Radar** key, in
the designation row's third place, draws the same report on a flat radar disc instead
([ADR-0135 Amendment 2](decisions/0135-tactical-v3-target-page.md#amendment-2-2026-10-16-the-plot-pages-radar)),
and **2D plot** turns back. The choice is local to the screen and sends nothing. The radar has the look of the
command seat's Sensor Radar (`CockpitDash`); it is drawn by `RadarProjector` from `PlotRadar`'s picture.

- **Left: the disc.** It is centred on the operator and heading up: up is her heading, the Helm's own, read off the
  transform the client renders her with, and right is her heading plus 90 degrees. It lies on the world's level and
  ignores her pitch and roll, because a bearing is a compass bearing on the level. So every contact stands where the
  Helm's heading-up plot (`NavPlot`) puts it. The caption says `RADAR 250 M · HEADING UP`.
  - Her ship is the one that owns the console block. Her last heading is held while her bow points nearly straight up
    or down, and for a few frames without her transform.
  - Off a ship, or with no heading to hold, it is north up instead and the caption says `NORTH UP`.
  - Four range rings; the half-range and full-range rings are labelled. The range is the smallest of 250 m, 500 m,
    1, 2, 5 and 10 km that holds every positioned contact, at one scale on both axes.
  - Rim ticks every 10 degrees, longer every 30; a small amber triangle on the rim, labelled `N`, marks north.
  - Her own mark at the centre: a dart pointing up her heading (a dot when north up).
  - A sweep turns clockwise once every 4 s. It is presentation, not when the sensors looked.
- **Contacts:**
  - A contact with a disclosed estimated position stands at its horizontal place. A tick rises from it when it is
    above her and falls when below, up to a quarter of the radius.
  - A contact further than 10 km stands on the rim at its bearing with an outward chevron, never at a range it was
    not told. One nearly straight above or below her stands at the centre with an up or down chevron.
  - A contact with a bearing sector but no position is a strobe on the rim at the sector's middle, over a faint arc of
    the whole sector, whether or not a range band was told. A band is not a distance, so it is never drawn at one,
    and the frame's corner says `Rim strobe: bearing only`.
  - A contact with a range band alone, or a LOST track, is not drawn (the 2D plot draws a band-only ring).
  - At most 64 are drawn, the designated and then the locked first. The corner counts the report's contacts the disc
    does not draw (`+N not on disc`) and says `Target not on disc` when the designated one is among them.
  - Shape and colour are the disclosed relation: hostile a triangle, friendly a square, neutral a diamond, unknown a
    circle, in the console's palette (colour-safe when that setting is on). A decoy reported as a contact is drawn
    exactly as a contact with the same fields.
  - An aged observation fades as on the 2D plot, and a degraded or stale track is drawn with broken edges.
  - The designated contact is ringed. A lock is marked by its state: a turning lock ring when `LOCKED`, the same in the
    warning colour when `DEGRADED`, one arc while `ACQUIRING`, and nothing when `BROKEN`.
  - With no sensor report the disc is drawn empty and dim, with no sweep, and reads **NO FEED**. A report older than
    two seconds dims the disc and the corner says `Stale report`.
- **Accessibility.** Reduced motion stands the sweep still, pointing ahead, and stops the lock ring turning. Reduced
  flashing steadies the acquiring arc's pulse. Every cue that colour carries is also carried by a shape or a word.
- **Right:** the contacts as rows, the designated and the locked first, each with its relation, its range (or range
  band) and its lock's state by name: `ACQ n%`, `LOCK`, `LOCK DEGRADED`, `LOCK BROKEN` or `NO LOCK`. A row that would
  not fit whole is counted as `+N more`.

## Where every value comes from

The console reads four per-observer projections, and nothing else:

- **SR**: `voidcraft:science_report`, the `ScienceProjection` type.
- **BR**: `voidcraft:bridge_readout`, the `BridgeReadoutProjection` type.
- **TR**: `voidcraft:tactical_readiness`, the `TacticalReadinessProjection` type.
- **FR**: `voidcraft:fire_result`, the `FireResultProjection` type: this seat's own press results.

It never reads server state directly, even on an integrated server.

| Section | Value shown | Projection field |
|---|---|---|
| Target | Tgt | SR `solution.contact` (the seat's own designation), shown as `> #7`: the same label every tag, plot entry, lock row and viewscreen uses |
| Target | Contacts held (no designation) | SR `knowledge.contacts` joined with `progress` (`ScienceHudPresentation.rowsOf`) |
| Target | Scan tier and progress to next | SR `knowledge.contacts[token].tier`, `progress[token].progressPermille`, `deepestReachable` |
| Target | Size / IFF / Motion | SR contact field `SIZE_BAND` (band) / `IFF_RELATION` (the relation word, ADR-0052's bucket order; UNKNOWN when not disclosed) / `MOTION_STATE` |
| Target | Range / Bearing | SR contact field `RANGE_BAND` / `BEARING`; the bearing is shown as that bucket's sector |
| Target | Confidence and age | SR contact `confidence`, `ageTicks` |
| Target | Plot uncertainty | SR `progress[token].uncertaintyBand` / `uncertaintyBandCount` |
| Target | Solution | SR `solution.qualityPermille`, `subsystemClass`, `staleSubsystem` |
| Lock | On | SR `solution.contact`: which contact the lock line is about, `> #7`; with no designation, `NO TARGET — N contacts held; press Next target` |
| Lock | State, progress, quality, reason | SR `locks[contact == target]` (`state`, `progressPermille`, `deliveredQualityPermille`, `cause`, `interference`), via the shared `LockTracker` |
| Lock | +N other (heading row) | SR `locks`: live locks (every state except `RELEASED`) other than the target's |
| Target shields | Shields | SR contact field `SHIELD_PRESENCE` |
| Target shields | Strength | SR contact field `SHIELD_STRENGTH_BAND` |
| Target shields | Faces (weakest, as a percentage) | SR contact field `SHIELD_REGION_CHARGE` (gated to `SENSORS`, so always UNKNOWN for Tactical) |
| Target shields | Freq | SR contact field `SHIELD_FREQUENCY_EXACT` (gated to `SENSORS`, so always UNKNOWN for Tactical) |
| Weapons | Status (READY / CYCLE / CHARGE / NO PWR / OVERHEAT / OFFLINE) | TR `weapons[i].blocking`, `cooldownSeconds`, `power` |
| Weapons | Cap (charge and feed) / Heat | TR `weapons[i].capacitorPermille` + `power`, `heatPermille` + `alarm` |
| Weapons | Firing feedback (`»` line) | FR `voidcraft:fire_result` latest result (ADR-0067) |
| Ordnance | Status (ARMED / CYCLE / CHARGE / NO PWR / OVERHEAT / MAG EMPTY / NO MAG / OFFLINE / MAG OFF) | TR `launchers[i].blocking`, `cooldownSeconds`, `power`, `magazine.operational`. Since Issue #239 a tube launches only once the last allocation served it its whole launch power (`UNPOWERED`): CHARGE while it is coming off its cycle or short, NO PWR when no network reaches it, as for a capacitor |
| Ordnance | Mag | TR `launchers[i].magazine` (`rounds`, `capacity`, `reloadSeconds`) |
| Ordnance | Heat | TR `launchers[i].heatPermille` + `alarm` |
| Point defense | Array mode and counts | SR `pointDefense` (`off`, `auto`, `manual`) |
| Point defense | Engaging | TR `pointDefense[i].engaging` |
| Point defense | State (offline / short of power / running hot) | TR `pointDefense[i].operational`, `power`, `alarm` |
| Own shields | Charge, collapsed, offline | BR `tactical.regions[r].chargePermille`, `collapsed`, `enabled` |
| Own shields | Pwr | BR `tactical.regions[r].feed`, `feedPermille` |
| Own shields | OC | BR `tactical.regions[r].overchargeTargetPermille` |
| (title row) | Shields colour control | BR `tactical.colour` |
| Own shields heading | Shield ON/OFF key | BR `tactical.regions[r].enabled` |
| EWAR | Interference | SR `interference` |
| EWAR | Jammed | SR `locks[*].cause` grouped as `LockIndicatorPresentation.CauseKind.JAMMED`, out of the live locks |
| Alerts | Condition | BR `alerts.shipLevel` |
| Alerts | Each entry | BR `alerts.entries[*]` (`region` or `source`, `causeKey`, `level`) |
| (chrome) | Bound / border alert | `TacticalConsoleMenu` status slots `IDX_PRESENT`, `TAC_IDX_SHIP_ALERT` |
| Tractor | State (IDLE / ENGAGING / HOLDING / PULLING / PUSHING / OVERHEATED / OFFLINE) | TR `tractors[i].operational`, `engaging`, `linkMode`, `alarm` |
| Tractor | What it holds | TR `tractors[i].relation` + `contact`: this seat's own contact token, or `UNKNOWN (no contact)` |
| Tractor | Range / strain / strength / power / heat | TR `tractors[i].beamMetres`, `strainPermille`, `strengthPermille`, `power`, `alarm` |
| Tractor | Last | TR `tractors[i].lastFault` |
| Tractor | `+N more`, and how many of them hold a hull | TR `omittedTractors`, `omittedTractorsHolding` |
| (selector) | `TOW` cue | TR `tractors[*].linkMode` present on any row, or `omittedTractorsHolding` > 0 |

## UNKNOWN

When the seat has not earned a value, the console shows `UNKNOWN (reason)`. It never leaves the
value blank and never shows zero. The reasons are:

- `no report`: nothing has arrived for that section yet.
- `scan`: the seat's tier does not disclose the field; a deeper scan would.
- `role`: the field is gated to a domain Tactical does not hold; no scan would help.
- `none`: the field is disclosed at this tier, but the report carried no value for it.

The disclosure matrix decides which reason applies. `TacticalConsolePresentationTest` covers the
negative case for every section.

## Fire-control arrays (ADR-0192)

A **fire-control array** (`voidcraft:fire_control_array`, in all five classes) is a narrow, short, fast sensor that
serves the guns: 800 m over 20 degrees, a sweep every 4 ticks, 90 W, never deeper than BETTER. It sees nothing the
search array does not. What it earns is a position estimate a quarter as wide on the contact in its cone, so a shot
laid on the believed position falls on a smaller box (ADR-0087 found small targets missed for want of this). A
coarser look from another array does not undo that estimate for 10 ticks, and an analysis Science already holds keeps
its depth and takes the tighter estimate.

Its mode is Tactical's (plan rule R3): the holographic console's **Weapons** page has a **FIRE CONTROL** row under
point defense with three keys, **PASSIVE**, **ACTIVE** and **FOCUSED** (buttons 52 to 54). A press sends
`sensor.set_fire_control_mode` for every fire-control array the ship carries, and the lit key is the mode they share
(none lit when they disagree). With no array fitted the keys are drawn unlit and their tooltip says so. Science's
`sensor.set_mode` refuses a fire-control array, and Science's console no longer lists one. The classic layout and the
command seat do not carry these keys yet. Lumen's `fire_control_mode` presses the same keys.

The **structural scanner** (`voidcraft:structural_scanner`) is the opposite instrument and Science's: 400 m over 30
degrees, a sweep every 40 ticks, very hot, 400 W, DEEP at best. Its signal falls to nothing at 400 m, so it analyses a
silent hull only once brought within about 140 m. Its effects inside a regional analysis (more entries, deeper
interior reach) wait for that analysis (ADR-0192 D6). `/voidcraftdev inspect sensors <ship>` shows every array's
mode, heat and served watts, and which console sets it.

## Fire and Launch

**Fire W1** and **Launch L1** aim their mount along the axis it was built facing, and **Launch**
names the ship behind the seat's current designation as the round's target (Issue #235,
`TacticalFirePresets`). A beam fires along its mount's facing whether or not anything is designated
or locked — blind fire — and strikes whatever its line meets.

**Every mount can be fired** (ADR-0067). The `▸` beside **Fire** selects the next weapon slot (W1, W2,
...) and the `▸` beside **Launch** the next launcher; the key's own label says which it will fire.
**All** fires every weapon that is ready now, one command per mount (or every mount, when none is
ready, so each says why). The keys send a slot (`BUTTON_TACTICAL_WEAPON_SLOT_BASE + slot - 1`,
`BUTTON_TACTICAL_LAUNCHER_SLOT_BASE + slot - 1`, `BUTTON_TACTICAL_FIRE_ALL`), and the server resolves
it through `ArmamentSlots` — the one numbering the readiness rows use, ordered by component key — so
the key labelled W2 fires the row labelled W2, before and after a restart. The firing keys — and every
other key on a bridge console that sends the ship a command (Next target, Release, point defence,
overcharge, shield colour, every Helm key including Emergency Stop, Engineering and Science) — answer
the mouse only (`ConsoleButton`): a vanilla button kept focus after a click and pressed itself again on
Space or Enter, which re-sent the last Launch, or the last Emergency Stop, while the console was open.
Tab, the arrow keys, `E` and `Esc` behave as before. Every key on the command bar is as wide as its
widest label needs in Minecraft's own font (a label wider than its button scrolls inside it, which is
how Launch once lost its first letter); `TacticalConsolePanelTest` measures each label against its key
with the glyph widths of the game's own `ascii.png` (`VanillaFontWidths`).

## Weapon banks

Issue #272 ([ADR-0071](decisions/0071-phaser-arrays-weapon-banks-and-own-hull-interlock.md)) groups
every weapon mount into a **bank**: its family (PHASERS, BEAMS, SPINAL, TUBES) and the side it faces
(BOW `+Z`, AFT `-Z`, PORT `+X`, STBD `-X`, DORSAL `+Y`, VENTRAL `-Y`, by the dominant axis of the
mount's facing, as ADR-0062 names the sides). The Banks page fires them.

```
┌ Tactical console   Condition ! CAUTION ────────────────────────────────── [Shields: BLUE ▸] ─┐
│ Port ! overcharge stress                                                    (alert band)    │
│ Target  TARGET #7 hostile                     LOCK LOCKED · quality 82% good                 │
│         +1 lock(s) held on other contacts                                                    │
│ [   FIRE ALL BEARING   ][  TORPEDO SALVO  ][ PD AUTO ][ PD OFF ]                              │
│ Last  6 FIRED, 4 HIT · 2 NOT BEARING · 1 OWN HULL IN LINE                                     │
│ Weapon banks              Ready    Bear  Status                 │ Mounts +2 more     [1/2 ▸] │
│ C PORT PHASERS            4/4      > 4   READY          [FIRE] │ C W12 phsr  READY    [FIRE] │
│ S STBD PHASERS            4/4      ! 0   ! NOT BEARING  [FIRE] │ C W13 phsr  READY    [FIRE] │
│ C BOW TUBES               !! 0/2   > 2   ! RELOADING 9s [FIRE] │ S W1 beam   ! NOT BEARING [FIRE]│
│ C VENTRAL SPINAL          1/1      ! 0   ! NOT BEARING  [FIRE] │ C L3 torp   ! MAG EMPTY  [FIRE] │
│ [Next target] [Release] [Sections] [View]      │ [Fire W1][▸][All][Launch L1][▸][off][auto][man]│
└──────────────────────────────────────────────────────────────────────────────────────────────┘
```

**Target.** The top rows say what this seat has designated and the lock on it, from its own Science
report, exactly as the view's read-out does; range and bearing are left to the sections and the view.

**Whole-ship keys.** **FIRE ALL BEARING** fires every energy mount whose arc holds the target;
**TORPEDO SALVO** launches from every tube within 45° of it. Both need a designation: without one
they are greyed and say so. **PD AUTO** and **PD OFF** set every point-defense mount on the ship.

**The answer row** (`Last`) is the server's answer to this seat's newest press: its last bank fire,
counted per reason — `FIRED`, `HIT`, `NOT BEARING`, `COOLING`, `RELOADING`, `NO POWER`,
`OWN HULL IN LINE`, `OFFLINE`, `HELD (salvo limit)`, `NO TARGET` — or, when a Fire or Launch key on
the command bar was answered after it, that answer, as the firing-feedback line words it.

**Bank rows.** One per bank the hull has: the class glyph of its largest mount (`L`, `S`, `C`), its
name, ready mounts over mounts, how many bear on the target (`–` with none designated), and one word:

| Word | Means |
|---|---|
| `READY` | a mount of the bank would fire now: at the target if one is designated, along its facing if not |
| `NOT BEARING` | a target is designated and no mount's arc holds it |
| `COOLING 3s` | the mounts are cycling or recharging; the soonest is ready in 3 s |
| `RELOADING 9s` | the tubes' magazines are empty; the soonest round is 9 s away |
| `NO POWER` | the capacitors are charging on less than they asked for, or on nothing |
| `OVERHEATED` / `OFFLINE` | too hot to fire / destroyed, disabled or unusable |

A bank's **FIRE** key is live exactly when its word is `READY`; a greyed key's tooltip says why. It
fires the bank at the seat's target when one is designated (the mounts that bear) and along the
mounts' facings when none is. Tubes always need a target.

**Mount list.** Every mount the readiness report carried, bearing ones first, eight to a page, each
with its own key: it fires that one mount as a one-mount bank fire, so it is planned, aimed and
interlocked exactly as its bank would be. The list's keys reach W64 and L16; a mount numbered beyond
that is fired with its bank.

**Nothing is fired through the ship's own hull.** Every bank fire, and every phaser array press,
traces the shot's line through the firing ship's own blocks first and refuses it as
`OWN HULL IN LINE` when it meets one — or when the line cannot be read. A torpedo's line is traced
only out of the tube: a guided round that later turns is not path-planned around its own ship.

**Where the aim comes from.** Nothing on this page sends a point or a direction. A phaser array and
every bank key are aimed by the server at this seat's own designation, as this seat's sensors
believe it lies; a seat cannot aim at another seat's designation.

**Button ids** (pinned by `TacticalButtonIdTest`): `-1..-64` fire weapon slot W1..W64, `-65..-80`
launch from L1..L16, `-81..-104` fire bank 0..23, `-105` fire all bearing, `-106` torpedo salvo,
`-107` point defense auto on every mount, `-108` off on every mount.

**Live check.** `verification/tactical-banks/capture.sh` drives this page from a real development
client on the Endeavour and asserts every answer from the server's own fire-result lines and
`inspect` output; its README lists the beats and what they do not prove. It passed live on
2026-09-29, and its README records what the first runs found.

## Tractor beams

> **Moved (ADR-0119).** The Tractor page described below is now the
> [Operations console](decisions/0119-operations-console.md)'s whole screen, laid out the same way, with its own
> **Next target** and **Release** keys. Tactical's pages are **Combat**, **Plot** and **Banks**, each on a tab at the
> right end of the alert band and chosen with the number keys 1 to 3; the view selector key is gone.

Issue #276 (tractor T4, [ADR-0072](decisions/0072-tractor-beam-simulation.md) D8 and
[ADR-0073](decisions/0073-tractor-beam-presentation.md)) is the Tractor page: every emitter the
readiness report carries, and its keys. Issue #289
([ADR-0081](decisions/0081-tractor-classes-tow-and-dock.md) D4) added Tow, Dock and the tow length
keys, and the readiness rows that carry them.

```
┌ Tactical console   Condition ! CAUTION ────────────────────────────────── [Shields: BLUE ▸] ─┐
│ Port ! overcharge stress                                                    (alert band)    │
│ Target  > #7 hostile                          LOCK LOCKED · quality 82% good                 │
│ Aim  Hold, Pull and Push aim at your designation, #7 (a guiding lock is needed)              │
│ C T1 tractor  TOW 60 m     > #7 (designated)                               63 m              │
│   Strain 30%    Strength 60%    Power low      Heat warning                                  │
│   Last: nothing refused or let go                                                            │
│   [Hold][Pull][Push][Release ][-10%][+10%][Tow ][Dock][-5 m][+5 m]                           │
│ S T2 tractor  IDLE         holding nothing                                 no beam           │
│   Strain -      Strength 100%   Power idle     Heat nominal                                  │
│   Last: this ship has no dock point for her                                                  │
│   [Hold][Pull][Push][Release ][-10%][+10%][Tow ][Dock][-5 m][+5 m]                           │
│ [Next target] [Release] [Sections TOW] [View]  │ [Fire W1][▸][All][Launch L1][▸][off][auto][man]│
└──────────────────────────────────────────────────────────────────────────────────────────────┘
```

**Aim.** The row under the target says what Hold, Pull and Push will aim at: this seat's own
designation when it has one (the server also needs this seat's guiding lock on it), and straight down
the emitter's axis when it has none. It is the choice the server makes for the press
(`TractorPresets`), read here only to say it; a key's tooltip says the same.

**Emitter blocks.** One per emitter, T1 and T2 (the report's first two, in component-key order), with
`+N more` under the second when the hull has more. Each block reads its class glyph and name, one
state word, what the beam holds and the beam's length; then its strain (against the limit it breaks
at), its strength setting, its power and its heat; then `Last:`, the reason it last refused or let go,
in the fault's own words. A held hull is named only as this seat knows it: `> #7 (designated)` when it
is this seat's designation, `#4` for another contact this seat holds, `UNKNOWN (no contact)` for a hull
it holds no contact on. Another seat's designation is never shown here.

| Word | Means |
|---|---|
| `IDLE` | holding nothing and not reaching for anything |
| `ENGAGING` | a Hold, Pull or Push is waiting to latch at the next resolve |
| `HOLDING` / `PULLING` / `PUSHING` | the beam holds a hull in that mode |
| `TOW n m` | the beam tows a hull on a tether n metres long (ADR-0081 D2) |
| `DOCK n m` / `DOCKED` | the beam is leading a craft to this ship's dock point, n metres to go (rounded up), or holds her there aligned and at rest (ADR-0081 D3) |
| `OVERHEATED` | too hot to engage; the mode keys are greyed until it cools |
| `OFFLINE` | destroyed, disabled or unusable |

**Keys.** **Hold**, **Pull**, **Push**, **Tow** and **Dock** engage (or, when the beam already holds a
hull, change what it does to it: retargeting needs a Release first). **Release** lets go of whatever it
holds or is reaching for. **-10%** and **+10%** step the emitter's strength by a tenth, from 10% to 100%.
**-5 m** and **+5 m** step the tow length by five metres, within the class's 12 m standoff and its range
(64, 96 or 160 m); a TOW beam reels its tether to the new length at 2 m/s. Every step is applied by the
server at the drain to the setting it holds then (or, for a length with none set, to the tether a TOW
holds, else the standoff), so two presses before a drain move two steps. **Dock** needs a dock point:
on a ship with none (every hull but the *Tender* today) a held beam's press answers `TARGET_UNAVAILABLE`
and `Last:` reads `this ship has no dock point for her`; a hull that is not the craft of one of her bays
reads `she does not fit the bay`. A greyed key's tooltip says why. Whether a beam latches, and why not,
is the server's answer, shown on `Last:` when it comes back. Nothing on this page sends a ship, a point, a
strength or a target: a key sends its id and the server decides the rest for the pressing seat.

**Authority.** A key is a WEAPONS command under the seat's own lease: a seat without the lease is
refused `NO_CONTROL_LEASE`, a client-origin call `UNAUTHORIZED_ORIGIN`, and a forged designated engage
from a seat that designated nothing is refused on resolution as `no designation to aim at`
(`TacticalTractorKeysAuthorityTest`).

**Button ids** (pinned by `TacticalButtonIdTest`): T1's `-109` Hold, `-110` Pull, `-111` Push, `-112`
Release, `-113` -10%, `-114` +10%; T2's `-115` to `-120` in the same order. T1's `-121` Tow, `-122`
Dock, `-123` -5 m, `-124` +5 m; T2's `-125` to `-128` in the same order. Tow and Dock send
`voidcraft:tractor.set_mode`; the length keys send `voidcraft:tractor.set_length` as a relative step
(an ACTION, like `voidcraft:tractor.set_strength` since Issue #289).

**Emitters past T2.** A hull with more than two emitters shows `+N more emitters` under T2, and how
many of them hold a hull; the selector's `TOW` cue counts them too. They have no keys here: operate them
with `/voidcraftdev tractor` ([`tractor-beams.md`](tractor-beams.md)).

**Live check (Issue #289).** Not yet run. In `/voidcraftdev scenario capture`, open the Endeavour's
Tactical console on Tractor while her scripted gunner works (it holds the lease, so this seat watches).
She carries three keel beams, so the page shows two of them, in component-key order, and `+1 more
emitters`. The light beam reads `HOLDING` and then `Last: overstrained: the beam broke`; a capital beam
reads `TOW n m`, with n climbing to 60 while she turns; and the selector reads `… TOW` on every page while
the corvette is held. The Tender's Tactical console, beside her bay beam, reads `DOCK n m` counting down
and then `DOCKED`.
From a seat with its own lease, press Tow and the length keys and compare with `inspect tractor`'s
`towLength=` and `towTo=`.

**Live check (Issue #276).** No client has drawn this page yet, and no harness drives it. A live run
should, with `-Dvoidcraft.bridgeDiagnostics=true`: in `/voidcraftdev scenario tow`, open the Tug's Tactical console and
step the selector to Tractor while her scripted gunner works (it holds the lease, so this seat watches:
its own presses are refused `NO_CONTROL_LEASE`). Three emitters read T1, T2 and `+1 more emitters`; the
port beam's `Last:` reads the Bastion's shield blocking it, the forward beam's `overstrained: the beam
broke`, and the stern beam `HOLDING` then `PULLING` with the Drone named `UNKNOWN (no contact)` or by
this seat's own token; the selector reads `… TOW` on every page while the Drone is held (also when the
stern beam is the unkeyed third: the `+1 more` line then says one of them is holding), and the Tug's
Helm reads `Tow: TOWING`. Then, from a seat that holds its own lease — the crewless Endeavour in
`scenario sandbox` with a `voidcraft:tractor_emitter` placed beside a powered conduit — press Pull with
nothing designated (it aims down the emitter's axis), designate and lock the drone and press Pull again
(the aim line and the tooltip say it aims at the designation; the sandbox drone's raised shield
refuses it as `the target's shield blocks the beam`, and an unshielded hull latches and is named
`> #N (designated)`), step -10% and +10% and watch Strength move, and Release (`Last: released by the
crew`). Compare every row with `/voidcraftdev inspect tractor <ship>`.

**The wire.** The rows ride `voidcraft:tactical_readiness` version 4, to WEAPONS seats only: six bytes
each plus an eight-byte token when the held hull is one this seat knows, at most two rows, an omitted
count and how many of those hold a hull. The sixth byte is a TOW's tether length, a DOCK's distance to
go, or else the crew's tow length setting; the strength byte's high bit is a third mode bit, so TOW and
DOCK ride; the fault byte's spare bits say DOCKED and whether this seat's engage keys aim at its
designation, which is the server's own choice for the press (`TractorSeatRows`), so the Aim line and
every tooltip read it rather than guess from the target read-out. Version 3 is refused. The widest
report is 817 bytes, 4,085 B/s at the interval gate (`TacticalBandwidthBudgetTest`).

## Firing feedback

The line under the weapons table (`»`) is the server's answer to this seat's last fire or launch
press, from `voidcraft:fire_result` and nothing else — never from the tracer the client drew. It is
coloured by outcome for six seconds, then dimmed, with its age at the right, and gone after a minute;
hover it for the whole line when the row cuts it short. In the View mode, where the panel is hidden, it is
the last line of the read-out at the bottom left, just above the View's one row of keys.

| Line | Means |
|---|---|
| `W1 HIT SHIELD Tgt 7 aft held -250` | the shot struck contact 7's aft face, which absorbed 250 and held |
| `W1 HIT SHIELD Tgt 7 aft DOWN -180` | the same, and that shot collapsed the face |
| `W1 HIT HULL Tgt 7 via aft (-40): 2 gone 3 hit 1 sys` | through a face that gave way: blocks destroyed, damaged, systems struck |
| `W1 HIT HULL Tgt 4 NOT DESIGNATED ...` | it struck a contact other than the designated one |
| `W1 HIT HULL unknown hull ...` | it struck a ship this seat holds no contact on |
| `W1 HIT OWN HULL ours: ...` | the mount faces into its own ship |
| `W1 MISS faces port, Tgt 7 38° off axis` | the line met nothing; the mount faces port, and the seat believes its target is 38° off that axis |
| `W1 MISS faces bow, Tgt 7 260 m > 128 m reach` | the designated target is beyond the beam's reach |
| `W1 NOT AUTHORISED (claims protect it)` | the struck ship's damage claims refuse this player; nothing on it changed ([`damage-protection.md`](damage-protection.md)) |
| `W1 REFUSED: OUT OF ARC`, `NO POWER`, `NO CHARGE (capacitor charging)`, `OVERHEATED`, `MOUNT OFFLINE`, `NOT AT THE CONSOLE` ... | nothing fired, and why |
| `W1 NOT READY: cycling 1s` | still cycling from the last shot |
| `L1 REFUSED: NO TARGET DESIGNATED` / `LOCK REQUIRED` | a guided round needs a target |
| `L1 LAUNCHED Tgt 7` → `L1 HIT SHIELD Tgt 7 ...` | a round in flight, then how it ended |
| `L1 DUD`, `L1 INTERCEPTED`, `L1 MISSED (out of range)` | how a round ended without detonating on anything (since 2026-11-21 a dud means only an unloaded chunk; a round no longer duds on another ship at close range) |

A torpedo or missile goes off on the first face it meets that is up. If it breaks that face, what it has left
strikes the hull where its own path meets it, in the same hit: when that blast costs her a block, a cell or a
system the press is answered once, `HIT HULL` through that face, and when it costs her nothing (her polarization
took it all, say) it is `HIT SHIELD ... DOWN`. If the face holds, it is `HIT SHIELD ... held`, and nothing goes
through to the hull behind it, but a round whose frequency is close to the shield's still slips part of its power
past the face: that part goes off at the bubble, and when its blast opens outer armour the press reads `HIT HULL`
though the face still stands.
This is a rule change of 31 December 2026 ([ADR-0108](decisions/0108-shield-contact-and-world-block-impacts.md)
Amendment 2): before it, what was left went off at the bubble and mostly reached nothing.

A struck ship is named only by this seat's own contact token (the number the target section and lock
indicator show), and only when the seat holds a contact on it. The face's remaining charge is not
shown: it is Science's knowledge (ADR-0031), not the gunner's. Press-time refusals that used to go to
the action bar, under the open console, now appear here too. Designate with **Next target** first: a launch with nothing designated, or
with a designation whose contact the seat has lost, is refused on the console as `NO_DESIGNATION`
and nothing is sent. Whether the round then steers well is the lock's business, not the button's:
guidance quality comes from the best lock the ship's crew holds on that target. A launcher with
nothing blocking it still reads **ARMED** rather than READY, because that word describes the tube,
and the tube cannot know whether this seat has designated anything.

## Designating and locking

**Selected is designated.** There is no separate selection cursor: **Next target** asks the server to
designate the seat's next contact, and the lock follows the designation (`LockSystem` opens a lock on
the designated contact the next tick). So what the console calls the target, what the overlay emphasises
with doubled corners, what the plot rings and what the main viewscreen names are all the same field,
`solution.contact`, under the same contact number (ADR-0066 D4).

- **Order.** Next target steps to the next higher contact number, wrapping to the lowest: the numbers
  printed on every tag and read-out, so the order is visible and does not depend on list position. Only
  plotted contacts classified beyond presence can be designated.
- **Nothing to designate.** The press says `NO TARGET: this seat holds no classified contact to
  designate` on the action bar, and the lock section reads `NO TARGET — N contacts held`.
- **Refused.** A refusal is worded, not an enum: a designation the server will not accept reads `target
  unavailable — that contact is no longer held, not classified, or not this seat's to designate`. The
  three are deliberately indistinguishable: `TargetSelectionHandler` collapses them so a refusal cannot be
  used to probe contacts the seat does not hold.
- **Acquisition.** Within one report the lock section shows the lock on that contact acquiring, with its
  percentage; then locked with its quality and a word; or, when it will not hold, the reason (jammed,
  contact lost, not classified — scan deeper, track too weak, not designated), from the lock component.
- **Everywhere else.** The View mode's read-out box, the main viewscreen's status strip and its
  full-screen view show the same `TargetStatus` read-out: target and relation, lock and acquisition or
  quality, range (metres or kilometres to the believed position, or the disclosed band), bearing (rounded
  no finer than the fix allows, or the disclosed sector), closing rate, and the reason.

## Shield colour

The button at the right end of the title row reads `Shields: BLUE ▸`. It is the ship's shield
colour: the colour everyone near the ship sees its shield bubble in when a hit lights it. It is a
setting of the ship, held by the server and saved with the ship's shields, not a preference of the
player looking at it ([ADR-0063 D13](decisions/0063-shield-balance-impact-localization-and-combat-presentation.md)).

- **What it shows.** The colour this seat's bridge readout reports (BR `tactical.colour`). A new ship
  is `BLUE`. Until a readout has arrived it reads `Shields: UNKNOWN ▸` and does nothing.
- **What a press does.** It asks for the next colour: `BLUE` → `GREEN` → `AMBER` → `VIOLET` → `BLUE`.
  The press is `voidcraft:shield.set_colour` (SHIELDS domain, aimed at the ship), so it needs this
  console's lease like every other Tactical button, and a seat without SHIELDS cannot change it. The
  label changes when the server's readout reports the new colour, and the next hit on the ship's
  shields is drawn in it, over the whole bubble, for everyone.
- **Colour-safe viewers** see the chosen colour through the Okabe–Ito set (sky blue, bluish green,
  orange, reddish purple) instead of the default blue, green, amber and violet. The severity colour
  at the point of each hit does not change with the ship's colour.
- It stays live while the plot view is open, and hides with the rest of the panel in the overlay
  view. Its tooltip names the current colour and the one a press changes it to.

## Shield ON/OFF

The key at the right end of the Own shields heading row stands the ship's whole shield
down and raises it again. While any face is raised it reads `SHD OFF`; once every face is down it
reads `SHD ON`. It decides from this seat's own bridge readout (`tactical.regions[r].enabled`) and is
inert until one arrives.

- **What a press does.** Button id 74 (off) or 75 (on): an explicit desired state, not a toggle, so two
  quick presses coalesce to the last. The press is `voidcraft:shield.set_enabled` (SHIELDS domain, aimed
  at the ship), so it needs this console's lease and a seat without SHIELDS is refused.
- **What it means.** A stood-down face holds nothing up and asks the power network for no recharge
  power. Anything it holds above nominal (overcharge, its stress and its commanded target) is vented at once,
  so an OFF shield cannot keep heating or collapse. Base charge, collapse state and the other commanded
  levels are kept, so `SHD ON` resumes from them at nominal. The server
  decides; a client origin is refused.
- Covered by `ShieldStationHandlersTest`, `TacticalShieldPowerButtonTest` and `ShieldPowerControlTest`.

## ENGAGE ALL

The key left of the shield colour control, on the title row, hands the ship to her own automation
([ADR-0087](decisions/0087-engage-all-ship-automation.md)): it takes the Helm and this console as two
server seats and fights every contact her sensors hold that is not friendly (weapons free,
[ADR-0096](decisions/0096-console-engage-all-weapons-free-and-screenless-server-seats.md) D1), one after another,
until none is left, then holds station. A target whose weapons her sensors no longer show is set aside while
another still shows one, and fought again once nothing armed is left (ADR-0096 D2). It uses this console's own
commands — designate, each energy family's bank fire, the torpedo salvo, point defense AUTO — and the Helm's
autopilot ORBIT, so readiness, arcs, the own-hull interlock and fire results apply to it as to a person's press.
Its seats have no screen: this console keeps showing the seat that pressed it, its own target and lock, and the
firing line answers that seat's presses only (ADR-0096 D3).

- **The press.** Button id `108` submits `voidcraft:weapon.set_engage_all` (WEAPONS, aimed at this seat's
  own ship), so it needs this console's lease and a Tactical seat. The seat that pressed it hands its lease
  to the automation and stays open, watching. It refuses to start (`the Helm is crewed (…): stand the pilot down first`, `another Helm console is crewed: …` or
  `the Tactical console is crewed (…)`) while another crew member holds the Helm, or holds the flight token at any of
  her Helm consoles (ADR-0100).
- **The label.** `ENGAGE ALL`, or `DISENGAGE` while the ship's ENGAGE ALL runs, on every Tactical console of
  her. The key sends what the label says: it engages while it is off and disengages while it runs, whichever
  console, and whether or not this seat holds its console's lease (ADR-0100). A DISENGAGE press
  takes the console back and stands it down. Any other control pressed here, except the main viewer's
  keys, does the same from a seat that sat down after it started, and so do All Stop, Emergency Stop and any
  Helm key.
- **Clicking out.** Closing the console leaves ENGAGE ALL fighting: it holds the Helm and Tactical through its
  own seats. Opening any Helm or Tactical console of the ship again, on either bridge of a ship with two, seats you to
  watch it, with `ENGAGE ALL has the controls: press DISENGAGE, or any control, to take them back` on the action
  bar; it does not stand it down (ADR-0096 D5, ADR-0100). A seat that already held a second Tactical console when it
  was ordered keeps it, and turns it off with DISENGAGE.
- **Fire at everything (ADR-0106).** It tracks every contact its rules allow, so each is locked, and every press is
  spread: the guns are shared evenly over every target in reach, and each tube launches at a locked target on its
  own side. It still designates, flies round and counts one target at a time.
- **PURSUE & DESTROY (ADR-0106).** Button id `39`, on the weapon-banks page under the target header: designate a
  ship with Next target, then open the banks page and press PURSUE & DESTROY.
  It is ENGAGE ALL under `PURSUIT` rules: it chases that one ship and fires only at it, keeps fighting when you click
  out. When the ship is destroyed it stands down `TARGET DESTROYED, holding station`; when it is only gone from her
  sensors for 10 s, `target lost from her sensors`. It reads `DISENGAGE` while a pursuit runs. With nothing
  designated it submits nothing and says `Nothing to pursue: designate a target with Next target first`. Pressed while ENGAGE ALL fights everything, it takes the console back and orders the pursuit instead.
- **Return fire (ADR-0106).** A ship nobody is fighting from, shot at by another, answers it on her own from her
  first Tactical console until it has stopped shooting for 10 s or is gone. Sitting down here, or ordering ENGAGE
  ALL, takes the console from it.
- **The line.** While it runs, or after it has stood down, its state leads the alert band, in words:
  `ENGAGE ALL: taking station`, `ENGAGE ALL: searching, 2 target(s) held`, `ENGAGE ALL: engaging at 62 m, 1
  done, 2 held`, `ENGAGE ALL: complete, 2 done, holding station`, `ENGAGE ALL ended: a crew member took the
  Helm`. The alerts follow it on the same row. It names no contact: the automation's target is its own
  seat's contact number, which means nothing here; the range does. A ship that never engaged shows nothing.
- **Status words.** Six, from `TAC_IDX_ENGAGE` (index 2): phase, last end (ordinal plus one), targets
  fought, hostiles held, range in whole metres (-1 with none) and rules (`EngageAllWords`).
- **Taken back.** A player who sits down at a console a kept course holds (ADR-0091), and so takes it back,
  is told `ENGAGE ALL stood down: you have the controls` only when an ENGAGE ALL ended with it.
- **Developer command.** `/voidcraftdev engage <ship> on|off [hostile|all]` and `/voidcraftdev inspect
  combat <ship>` ([dev-commands.md](dev-commands.md), "ENGAGE ALL from the console").

## Declared absent

| Control or value | Why | Follow-up |
|---|---|---|
| Setting one point-defense mount other than slot 1 | The command bar's mode keys set the primary mount; the Banks page sets every mount at once | #211 |
| Firing a mount numbered beyond W64 or L16 from the mount list | A container button id is one signed byte; such a mount is fired with its bank | — |
| Numeric shield allocation weights | These are `POWER`-domain detail and belong on Engineering (ADR-0047 D3); Tactical is shown whether each region is fed | — |
| ENGAGE ALL from the Captain's console | ADR-0019 D3 keeps the Captain's console presence, not authority; its first command is the owner's call (ADR-0087 D8) | — |
| An engaged seat inside ADR-0003 p95 at the widest | The Science report re-sends its whole knowledge set on each structural change | #210 |

## Accessibility

- **`textAlternatives`** (on by default): every non-normal value is prefixed with its state's cue
  (`!`, `!!`, `~`, `#`, and so on), so no state is carried by colour alone.
- **`colorSafePalette`**: switches every state colour through `ConsolePalette.stateArgb`.
- **`flashReduced` and `motionReduced`**: reach the panel border and the embedded lock indicator
  through their existing paths. On the Target page, `motionReduced` stills the hologram's turn, the scanlines' drift
  and the scan sweep, and the boot-in fades the model in instead of assembling it; `flashReduced` removes the sweep and
  the boot-in's flicker.
- Every button has a tooltip. The small overcharge buttons (`N`, `B`) name the region and the
  preset in theirs.
- The shield colour control shows its colour as a word (`BLUE`, `GREEN`, `AMBER`, `VIOLET`), so the
  setting never depends on seeing the colour.
