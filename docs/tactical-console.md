# The Tactical console

Issue #162 built this console, and [ADR-0050](decisions/0050-tactical-console-information-design-and-readiness-channel.md)
records its decisions. A Tactical operator uses it to fight the ship. It answers, in this order:
what am I shooting at, can I hit it, what can I shoot with, what is protecting me, and what is going
wrong.

## Layout

The panel is 476×266 scaled pixels. At the GUI scale a 1080p display picks automatically, that fits
on one screen with no scrolling.

```
┌ Tactical console   Condition !! CRITICAL ──────────────────────────────── [Shields: BLUE ▸] ─┐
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
submits `voidcraft:weapon.request_bank_fire` and `voidcraft:pointdefense.set_mode_all`.

**Pages.** The view selector on the designation row (the Plot button's place) steps what shows over
the section boxes: **Sections → Plot → Banks**, then back to Sections. Its label names the page a
press shows next, and its tooltip names the page showing. Choosing a page sends nothing to the
server. The pages are `TacticalPage`'s constants in order, so the tractor beams' Tractor view
(Issue #276) is one more constant after Banks.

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
| Ordnance | Status (ARMED / CYCLE / OVERHEAT / MAG EMPTY / NO MAG / OFFLINE / MAG OFF) | TR `launchers[i].blocking`, `cooldownSeconds`, `magazine.operational` |
| Ordnance | Mag | TR `launchers[i].magazine` (`rounds`, `capacity`, `reloadSeconds`) |
| Ordnance | Heat | TR `launchers[i].heatPermille` + `alarm` |
| Point defense | Array mode and counts | SR `pointDefense` (`off`, `auto`, `manual`) |
| Point defense | Engaging | TR `pointDefense[i].engaging` |
| Point defense | State (offline / short of power / running hot) | TR `pointDefense[i].operational`, `power`, `alarm` |
| Own shields | Charge, collapsed, offline | BR `tactical.regions[r].chargePermille`, `collapsed`, `enabled` |
| Own shields | Pwr | BR `tactical.regions[r].feed`, `feedPermille` |
| Own shields | OC | BR `tactical.regions[r].overchargeTargetPermille` |
| (title row) | Shields colour control | BR `tactical.colour` |
| EWAR | Interference | SR `interference` |
| EWAR | Jammed | SR `locks[*].cause` grouped as `LockIndicatorPresentation.CauseKind.JAMMED`, out of the live locks |
| Alerts | Condition | BR `alerts.shipLevel` |
| Alerts | Each entry | BR `alerts.entries[*]` (`region` or `source`, `causeKey`, `level`) |
| (chrome) | Bound / border alert | `TacticalConsoleMenu` status slots `IDX_PRESENT`, `TAC_IDX_SHIP_ALERT` |

## UNKNOWN

When the seat has not earned a value, the console shows `UNKNOWN (reason)`. It never leaves the
value blank and never shows zero. The reasons are:

- `no report`: nothing has arrived for that section yet.
- `scan`: the seat's tier does not disclose the field; a deeper scan would.
- `role`: the field is gated to a domain Tactical does not hold; no scan would help.
- `none`: the field is disclosed at this tier, but the report carried no value for it.

The disclosure matrix decides which reason applies. `TacticalConsolePresentationTest` covers the
negative case for every section.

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
`inspect` output; its README lists the beats and what they do not prove.

## Firing feedback

The line under the weapons table (`»`) is the server's answer to this seat's last fire or launch
press, from `voidcraft:fire_result` and nothing else — never from the tracer the client drew. It is
coloured by outcome for six seconds, then dimmed, with its age at the right, and gone after a minute;
hover it for the whole line when the row cuts it short.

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
| `L1 DUD (hit unarmed)`, `L1 INTERCEPTED`, `L1 MISSED (out of range)` | how a round ended without detonating on anything |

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

## Declared absent

| Control or value | Why | Follow-up |
|---|---|---|
| Setting one point-defense mount other than slot 1 | The command bar's mode keys set the primary mount; the Banks page sets every mount at once | #211 |
| Firing a mount numbered beyond W64 or L16 from the mount list | A container button id is one signed byte; such a mount is fired with its bank | — |
| Numeric shield allocation weights | These are `POWER`-domain detail and belong on Engineering (ADR-0047 D3); Tactical is shown whether each region is fed | — |
| An engaged seat inside ADR-0003 p95 at the widest | The Science report re-sends its whole knowledge set on each structural change | #210 |

## Accessibility

- **`textAlternatives`** (on by default): every non-normal value is prefixed with its state's cue
  (`!`, `!!`, `~`, `#`, and so on), so no state is carried by colour alone.
- **`colorSafePalette`**: switches every state colour through `ConsolePalette.stateArgb`.
- **`flashReduced` and `motionReduced`**: reach the panel border and the embedded lock indicator
  through their existing paths.
- Every button has a tooltip. The small overcharge buttons (`N`, `B`) name the region and the
  preset in theirs.
- The shield colour control shows its colour as a word (`BLUE`, `GREEN`, `AMBER`, `VIOLET`), so the
  setting never depends on seeing the colour.
