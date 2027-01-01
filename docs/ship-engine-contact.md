# How a contact works

This page says how two bodies of Voidcraft's own ship engine push each other and break, and why. The rules every part of
the engine keeps are in [ship-engine-rules.md](ship-engine-rules.md). The code is the package
`dev.voidcraft.engine.solver`; [the crash lab](crash-lab.md) judges it.

One solver decides motion and damage in the same step. A block pushes back only as hard as its material can, and then it
breaks. The push that slows the ship is the push that crushes the block. There is no bounce setting, no damage worked
out afterwards, no list of excused contacts and no limit on how many blocks a crash may break.

## One step

1. Every body is flown on without contacts, only to see who would touch whom. Bodies that would touch form a group.
2. A group is solved alone, on copies of its bodies. If a body turns out to reach a further one, both groups are joined
   and done again from the start.
3. The step of a group is cut into parts, so short that no block goes more than a quarter of a block into another in one
   part (an eighth when neither side may break). Slow contacts take one part, a crash at 60 m/s about four to eight. Only
   the speed against each other counts: two ships that fly together at 200 m/s crash as if they stood still.
4. Each part: find the blocks that are in each other half way through it, make patches, solve the pushes, move the
   bodies, take the work off the blocks that gave way, make room. A body that turns by more than 0.05 radians in a part is
   turned bit by bit (`FreeMotion`), or a small wreck that tumbles fast would gain energy from nothing.
5. Pieces that hang on nothing any more are taken out of their bodies ([below](#when-a-hull-comes-apart)).
6. The changes of all groups are sorted and handed out: caller's changes first, then by kind, body and cell.

Groups share nothing, so `Workers` solves them on as many threads as `RegionConfig.workers` says, the thread that asks
among them. Which thread takes which group is chance and changes no bit: a group works on copies, and what it found is
put together afterwards by one thread, in a fixed order. The ground is read by several threads at once. Ground never
joins two bodies into one group.

**A step can fail in its middle**, because the ground cannot be read or for any other reason. Everything that can fail
comes before the first thing that is remembered, so the region is then as it was, and the step can be done again with
the same bits. `EngineRegion.tick` hands out the steps it finished before that one.

## A patch

A patch is one open face of one block, cut to the space of one block of the other body.

**Who gives.** Of two blocks that are in each other one holds and one gives. The one with the weaker push gives. A block
that may not break here (`BreakRule`) holds whatever it is made of; when both hold, nothing breaks and the patch pushes
as hard as is needed. Two blocks of one kind: the more worn one gives; then the one whose body has given less work in
this contact so far; then the body that comes first by its state (below). So two equal hulls take turns.

**Normal.** The way the open face of the holding block looks. Faces that another block of the same body covers do not
push: a flat hull stays flat to whatever hits it, whatever the angle.

**Area.** The face of the holder, cut to the space of the giver: its cell, less the face that is pushed in, as far as
that has been paid for with wear. The polygon is cut exactly, for any angle between the two. A face that comes in only
half way through the part counts for half the area. So a box that meets a plate squarely with four blocks has four
square metres, wherever its blocks lie against the blocks of the plate.

**Place.** The middle of that polygon.

**Strength.** For each square metre the larger of the block's static strength and its crush work over one block
([`MaterialTable`](crash-lab.md), columns `static_kpa` and `crush_mj`). Hull plate: 4 MN. It pushes with all of it while
the two close, and only with what is needed when less stops them. It never pushes two bodies apart.

**Work.** What the push took off the motion of the two: newton seconds times the mean of the closing speed before and
after. That is the energy lost, exactly, not an estimate. It goes on the block that gave as `wear`, as a share of its
crush work. A push that stays under the static strength leaves no wear; its work is heat.

**A used up block.** At `wear` 1 the block is gone (`CRUSHED`). What a part takes beyond what is left goes into the
block behind it, along the axis of the push. When there is none, the block can push only as long as its work lasts.

**Sideways.** While two blocks press, they also hold each other back sideways: the mean of their grips times the push,
and never more than the shear strength of the softer one times the area. That is the work of grinding along a hull.
A block of rock or packed soil that lies in the ground has to be torn out, so there it is the tear work over one block
([Soil](#soil)).
This hold follows the push one round later, so in the part in which a push ends a patch can hold sideways and not press.
Its rubbing counts all the same, on the patch and in the sums.

## How the pushes are found

All pushes of a part are found at once. The speeds at its end are the lowest point of one bowl-shaped sum: how much the
bodies resist a change of speed, plus for every patch its strength times the speed at which it still closes. A bowl has
one lowest point, so there is one answer. Drag is part of the sum, taken at the speed of the end. Newton's method finds
the point; three rounds are done, because the sideways hold depends on the push.

A push that stops two bodies before the end of the part acted only for a share of it. The bodies are moved with the time
at which each push acted, so light ones do not stop too late. Only the part of a push that took away what the two closed
with came early, and never more than stops the two by that patch alone. The rest bears a weight or an engine against
them, all the time, and moves nobody: a pile lies still, and one that leans does too.

## Making room

After every part no two blocks may be in each other by more than 0.2 of a block, measured between what is still visible
of them. Where they are, the block that gives makes room:

- A face is pushed in by one, two or three quarters: `depth`. Crushing pushes in the face it comes from, by the quarter
  the wear has got to. A block that has no face in yet and has to make room pushes in the one that needs the fewest
  quarters. Room is made first and paid for after: the push goes on over that part of the block until the wear has
  caught up. Only one face of a block can be in, and it does not come out again.
- When no face can make room, the block goes. With `wear` of 0.9 or more it was crushed and costs what is left of its
  crush work. With less it is torn off and costs its tear work, less the work it has already taken.

**Nothing is broken for free.** That cost is taken off the motion of the two bodies at once, before the block goes: one
blow against the way they still move past each other at that place, just big enough for the cost. When that stops them
there and is not enough, the rest comes off the whole of their motion against each other, sliding and turning by the
same share. When the two have less motion left than the block costs, the block stays. It takes what is left as wear, and
the two are put back to where they lay when their blocks last had room, for they never got as far as this.

**In a pile** those two then lie elsewhere against every other body that touches them. So the whole pile is looked at
again and makes room again, up to four times. If two bodies still have to be put back then, all of the pile lies where
every block of it had room last. Speeds stay as they are, so a pile that is pressed goes on in the next part.

## Weight that leaves

A block that goes leaves with the speed it had on its ship. Her weight, centre and inertia follow, and so does her
motion: she loses exactly the momentum the block had. The body that broke it has to bring it to its own speed at that
place, together with every other block that came loose in that part, in one blow. The energy both lose is thrown blocks
(`DEBRIS`). So a loose block ahead of a hull stops itself and hardly the hull.

When two or more ships press the same hull plate and it comes off in that part, they share its mass in proportion to
their compression work on the plate. Each brings its share to its own speed at the point of impact. A single contact
still reports the cell loss. If a step runs out of room, each contributing contact remembers its work and whether it
reports the loss. The next step collects the shares before removing the plate, including after a save or split.

In the mirror test, two three-tonne noses close on a one-tonne plate at 30 m/s each. The 4 MN push over 1/60 s
leaves 23,333 N s per nose. Each picks up half a tonne. Both now move at 6.67 m/s. Assigning the entire plate to
one of them had left them at 5.83 and 7.78 m/s.

Ground that breaks has weight too (`BROKEN_GROUND`). It has to get out of the way while it is crushed, so its weight is
picked up in step with its wear. When a block is torn off the edge of a hole, what is not crushed of it falls back into
the hole and nobody has to carry it. The depth in soil then does not depend on how a ship lies across the ground's
blocks.

## When a hull comes apart

Two blocks hold each other when they share a face; an edge or a corner holds nothing. After the last part of a step
`LoosePieces` looks whether what went left something hanging on nothing. It starts at every block beside a lost one, and
those searches take turns, one block each. Searches that meet go on as one. When one search is left round a hole, and it
has found more than any other found in all, that is the body and nobody looks at the rest of it. So a small hole in a
big hull costs little, and a part that was loose from the day she was built is left alone. Blocks the caller took out
are looked at in the same way, in the next step.

- **The biggest piece is still her.** Of two as big it is the one with the first cell in cell order.
- **A piece of at least `RegionConfig.blocksPerWreck` blocks (8) is a body**, a `WRECK`, with the next free number. It
  keeps her cell numbers and her pivot, so every block lies where it lay and keeps its wear, its depth and its speed.
  So the two have together exactly the weight, the momentum and the spin that she had. `given` is told for the new
  centre in the same way. A load goes with the block nearest to its centre.
- **A smaller piece is debris** (`Change.Debris`). It leaves the region with its own speed and spin, and its motion goes
  into the ledger as `DEBRIS` and `momentumAway`. No `CellLost` is told of its blocks.
- **A crash makes at most `RegionConfig.wrecksPerCrash` wrecks (32)**, the biggest first; the rest is debris too. Every
  live contact of a group carries the count, and two groups that join go on with the higher one, so a pile does not get
  32 for every touch. When nothing in the group has broken for a second, that crash is over and the count starts again.

What the two numbers do: in the 406 pairs at 60 m/s 3,513 pieces came off, 3,316 of them under 8 blocks. The other 197
are wrecks, in 89 of the pairs. The most in one pair are 12, when `bastion` or `tempest` rams `cosco`, so the limit of
32 had nothing to do. Were 4 blocks enough for a wreck, that would be 39 in the worst pair; with 16 it would be 8.
`ShipPairCrashTest` prints the size of every piece.

**A piece is still in the crash that broke it off.** `Heirs` hands the live contacts of her on to it: the same answer,
so a block that may not break on her may not break on the piece either; the hooks and the marks of its own blocks; and
the count of wrecks.

`Change.Split` names the parent, the new body, who broke it off (the body that broke most of the lost blocks it hung on;
nobody when that was the ground or the caller), its cells, the empty cells that are shut in by it, its speed and spin.

## When a hull snaps

A hull also breaks where no block was hit: across a whole plane of joints, along one of her own three axes
(`Snapping`). How the rule was found is in [the research](design/ship-snapping-research.md). A plane breaks when both of
these are true at the end of a step:

1. **The hit can pay for it.** `LiveContact.hit` starts as the energy the two had against each other at first touch. It
   never grows, and it is never more than the energy they have against each other now. It has to be at least the tear
   work of every joint of the plane, times `RegionConfig.snapWork` (1, and never less).
2. **The two sides really come apart.** The pushes of the crash make all of her faster or slower as one stiff body, so
   every plane has to pass on a push and a twist. Against that stands what its joints hold: pull, shear, bending about
   both axes and twist. While the load is above that, the rest of it adds up as a push and a twist (`Overload`); while
   it is below, that goes down again. The plane breaks when this push and twist would move the two sides against each
   other with at least the same work.

- **Only pushes that take closing or sliding speed away count.** Weight, engines, feet, tow lines, clamps, shields and
  hooks load no plane. So nothing snaps a ship that stands, is towed or docks, however long that lasts.
- **Pressing two sides together does not part them.** Only pull, shear, bending and twist count.
- **Both sides are at least a quarter of her** as she was when she was whole (`EngineBody.whole`). Pieces keep that
  number, so a ship breaks into four parts at most. Smaller parts are left to the rules that crush and tear blocks.
- **One hit pays.** The hits of two contacts do not add up.
- **What cannot break does not snap**: a body whose rule is not `BREAKS` in that contact, a ship that "she drove it"
  protects among them.
- **The work comes off the motion of the two** (`Mover.brake`) and is in the ledger as `TEARING`. Nobody is pushed
  apart. Every block goes on at the speed it had, and `Breakup` hands wear, hooks and loads to the part they are on.
  The part with more blocks is still her. The other one is a `WRECK` like any piece, also when the crash has made all
  the wrecks it may, and `Change.Split` names it.
- Of several planes the one breaks that is furthest beyond what it takes. A hull snaps once in a step at most. In steps
  that only take blocks off no time passes, so a plane holds against nothing in them.

`HullSums` keeps what this needs for each layer and plane of a hull: the weight and where it sits, what the joints hold
and what they take to tear. They are added up the first time a hit could pay for a plane, and from then on every block
that comes or goes changes them. All are whole numbers, so they are the same to the last bit as sums added up anew
(`HullSumsTest`). When more than an eighth of a hull comes off at once they are thrown away and added up again when
somebody asks. A ship that nobody hit never has any.

`SnapTest` has beams whose plane and moment of breaking are worked out by hand.

The work paid to break a whole plane enters the tearing line of the ledger. There is no single struck cell
that represents this fracture. The contact report counts it once in the work left out of the individual
patches. For example, the beam in `SnapTest.theHitPaysForThePlane` contributes 64 MJ even when no contact
patch on the surface tears during that step.

## When there is too much to do

Nothing of a crash is ever skipped. A crash that is too much work goes slower than the rest of the world, and everybody
who is not part of it notices nothing. Work is counted, never timed, so it is slowed alike on every machine. All limits
are in `RegionConfig`, each region has its own, and `WorkShares` keeps the books.

**A crash** is here every body that touches another, with the pieces that broke off. They belong together until nothing
has changed for two seconds and they no longer touch. They wait together and are always at the same moment.

- **Cells a step** (`cellsPerGroupStep`, 2,000). A group takes at most so many blocks off in one step, of hulls and of
  the ground. The others that are finished wait at full push in `LiveContact.waiting`, the last ones in cell order. The
  step ends there; what is left of its sixtieth of a second is `EngineBody.left`. The next step begins with the blocks
  that wait, and no time passes until the last of them is gone. So nothing sinks deeper in meanwhile. A crash that had
  to stop goes on in parts of at most 0.04 of a block.
- **Work a tick** (`workPerGroupTick`, 200,000, and `workPerTick`, 800,000, for the region). Work is contacts, plus cells
  that change. Every crash gets the same share. A crash may begin a step while any of its share is left; what it used
  too much comes off its next ticks. Bodies that only fly are paid first. When fewer whole units remain than there
  are crashes, the longest wait takes priority, then the fewest completed steps and finally the lowest body number.
  This gives another crash a turn even when the first one keeps waiting for terrain.
- **World blocks a tick** (`worldBlocksPerTick`, 4,000). A crash may begin a step when every world block of its last one
  is written. The crashes that wait for that are served in the order of their numbers, each with an equal part, and what
  one leaves goes to the next. Blocks are shared in thousandths. If even those run short, the writers that missed
  the most turns go first, in body order for equal waits.

The solver remembers the two waits independently at the end of the tick. Repeating part of a tick never earns
an extra turn. A wait only changes the order of service. The same limits apply after a save and reload.

`EngineRegion.tick` keeps to the limits and `TickResult.work` says what each crash used; a crash that had to wait is
there with 0 steps, and its bodies are `HeldReason.WORK_LIMIT`. When everybody has to wait there is no step.
`EngineRegion.step` is one step without the limits on a tick. A push of engines counts in the body's own steps, so who
waits gets all of it. A body that is about to touch a crash that waits, waits with it from then on.

`CrashRun.slowMotion` is ticks of server time for each tick of the slowest crash.

**What a tick costs with these numbers**, on one worker, in processor time of a 2.1 GHz Xeon that others used as well
(2026-12-26). The last column is how much slower the crash has to run for 50 ms a tick on that core.

| Crash | Slower now | A tick, mean | Worst tick | For 50 ms |
|---|---|---|---|---|
| `endeavour3` into `endeavour3`, 60 m/s | 1.0 | 17 ms | 110 ms | 1 |
| `aeternum` into `tempest`, 60 m/s | 1.0 | 121 ms | 317 ms | 2 |
| `cosco` into `cosco`, 60 m/s | 1.1 | 1.8 s | 3.7 s | 42 |
| `cosco` into `cosco`, 100 m/s, the first 1.4 s of it | 10 | 1.7 s | 19 s | 350 |

A thousand of work took 4 to 16 ms, so 200,000 is one to three seconds. The numbers are where the owner starts from, not
an answer: for 50 ms the share of a crash would be about 5,000. And no share makes one step shorter: a step that has
begun is finished, and the biggest one of the last crash was two million of work and took 19 s.

## Which bodies break

`ContactAnswer` is settled once, at the first touch, and goes out with every report of that contact until it ends, a
quarter of a second after the last touch. For a body with `HOLDS_UNLESS_SHE_DROVE` it asks whether she brought at least
a quarter of the closing speed herself. Each body keeps `given`: the parts of its speed and of its spin that contacts
with other bodies gave it, and from whom. The closing speed is that of the places that touch, so a stern that swings
into a wall counts for the one who set her spinning.

- Her engines change only what is her own.
- A push of another body is added to what that body gave.
- Weight, air, water, the ground and fixed bodies add to `given` in its own shares, but only while it is not zero. So
  falling after a push is still the pusher's doing, and falling by herself is hers.
- When she gets slower, every part shrinks as her speed does, and in the same way for spin. Below 1 cm/s nobody gave her
  any speed, and below 0.01 radians a second nobody gave her any spin.

The speeds are those of the region. A region that flies along with two ships would give another answer about who drove.

## Soil

Soil, sand and everything else in the ground that holds less than rock gets harder as it is packed. When it is pushed
within 45 degrees of straight down, a cell holds its row `1 + n` times: its push, its crush work, its tear work and its
shear. `n` is how many cells right above it this crash group has broken or pushed in already. It never holds more than
the row of stone in the ground. So a small ship digs a little, and a big one comes to a stop as well.

Its hold sideways is the larger of its shear strength and its tear work over one block, just as a push is the larger of
static strength and crush work over one block. Rock in the ground holds the same way. The shear column alone, 32 to
36 kN, let a big ship that lay a few degrees off level slide along her own keel, on to soil nobody had packed, and so
down through all 64 blocks of it.

That takes soil or rubble on all four sides and below. Where somebody else dug, or where there is a cave below, a cell
holds only what the sides it has carry by shear, and it gives after one block. A lone block that stands on something
holds what one side would. Pushed from the side, soil always holds its plain row.

`n` belongs to the group: a ship that comes down in the hole of somebody else starts at 0. The count is kept with each
cell (`GroundCells.Damage.packed`), and `GroundCells.strength` is the one place that asks for it.

Broken ground has weight. The body that breaks it brings it to its own speed in the same step (line `BROKEN_GROUND`).

## Landing feet and pads

A foot or a pad (`Strut`) is a cell that gives way before it is crushed. Pushed in from the side it points to, within 45
degrees, it holds with a steady push, 7 MN for landing gear, for up to half a block. That work is heat (`FOOT_OR_PAD`)
and wears nothing. A foot that is all the way in is a block like any other and is crushed. From any other side it is one
from the start. `EngineBody.feet` keeps how far each foot is in, and its `depth` shows that in quarters.

A foot comes out again by itself, at most 0.1 m a second and only as far as there is room. What stands on it keeps it
in. So it follows a ship that takes off, and never pushes her up or throws her back.

A foot never pushes harder than what stops the two at the place where they touch, like every other push. When a load is
lighter than the feet can hold she stops in them and rests there.

## Shields and polarized plating

A `FacePool` is a box around a body with six faces, each with the joules it may still spend. The caller gives it with
every step (`StepInput.faces`), and gets back what each face spent (`StepResult.faces`). In a tick the later steps get
what the earlier ones left. The engine never fills a face up again; that is the caller's business.

A face holds everybody out. Where blocks of another body cross it, it pushes straight out at their middle, weighed by
how deep each block is in. The push is one more patch in the same bowl as all contacts, so a hit off the middle turns
her as it should, and the hull behind a shield that gives out feels only what is left. It pushes with as much as is
needed, until its joules are spent: then the push is made smaller, and both solved again, until the work fits what the
face has to one part in a million. What it takes is told as `SHIELD` or `POLARIZATION` in the ledger. It wears nothing
and never hooks.

- **Who is inside already is let be.** A block that is deeper behind a face than its own size does not cross it.
- **A face that ran out stays down** while any ship is in the box, even when the caller gives it joules again. It comes
  back in the step after the last one left (`RegionSolver.shieldsDown`). Wrecks and the ground do not count for that.
- **Whoever may pass** a shield, because she docks or is a friend, is a pair with `PairRule.noShieldContact`. Polarized
  plating holds her all the same.
- **Shields do not push shields**, and not the ground.
- Nobody goes to sleep against a shield, for it can go off at any moment.

A crash is slower in slow motion, but it is the same crash: the joules are the same to the last bit.

## Tow lines and clamps

A `Joint` ties one place on one body to one place on another. The caller gives all of them with every step
(`StepInput.joints`); one that he leaves out is gone. Bodies that are tied are solved as one group, also when they do
not touch, so what pulls one of them pulls the other in the same step.

- **`TOW`** pulls and never pushes. It does nothing until the two places are as far apart as the line is long. Then it
  holds them there with as much as is needed and never with more than its strength; what is beyond that lets it slip.
- **`CLAMP`** holds the two places together every way, but the two may turn about it. To hold them stiff takes
  three or more that are not in one line. A clamp whose places are apart brings them together with at most 0.1 m a
  second; one that is more than a block away does not reach.

A joint is one or two patches in the same bowl as everything else. What it takes when it slips is `HEAT`. It holds only
as long as the blocks at both its ends are there. When a joint comes or goes, whoever sleeps at its ends wakes
(`CHANGED`). Who lies on nothing but holds on by a joint to something that is fixed may go to sleep too. The two still
touch as usual and can damage each other.

## Ground that is not known yet

A cell of the ground can be `BREAKABLE`, `RIGID` (solid, and nothing breaks it) or `UNKNOWN`. An unknown cell is neither
solid nor empty. A body that would touch one in the next step does not take that step: she stays where her last finished
step left her and keeps her speed, and nothing pushes her and nothing breaks. `BodyView.held` says why. The same goes
for whoever touches her, and for whoever would run into her while she waits. She does not use up the frames of her
engines meanwhile, and a push at once is kept for her. When the ground is there she goes on with the same bits as if it
had always been there. Her own count of finished steps stands still while she waits.

A step looks for unknown cells only where it looks at ground anyway, so it costs nothing where all is known
(`RegionSolver.holdBeforeUnknown`). `GroundSource.maybeSolid` has to say yes for a section with unknown cells in it.

When the world changes a cell of the ground, `EngineRegion.groundChanged` forgets the wear that crashes left there, so a
new block is whole.

## Lying still

A body goes to rest (`Activity.RESTING`) when it lies on something solid and no corner of it has come further than 2 mm
in one second (`Rest`). The way it came is counted, not its speed, so a tall ship that slowly tips over is never put to
sleep half way. What touches goes to rest as one group in one step, or not at all. The little motion that is left is
heat in the ledger. A resting body has no speed, forgets who gave her any, and is not worked on: no group, no change, no
ledger, whatever number of ships are parked.

Water can bear a ship too. An `OutsideForce` that says so (`supports()`) counts as something to lie on. Water never lies
quite still, so there it is 5 cm in two seconds.

She wakes with everything that lies against her, and says why (`Change.Woke`):

| Cause | When |
|---|---|
| `CONTACT` | somebody runs into her, or into what lies against her |
| `FORCE` | her engines push otherwise than when she went to rest, or give a push at once; or weight, air or water do |
| `CHANGED` | a block or a load of hers came or went, or a tow line or clamp did |
| `SUPPORT_LOST` | the body she lay against was taken out, or `EngineRegion.groundChanged` names a cell under her |
| `ASKED` | the caller asked, once (`EngineRegion.wake`) or for as long as he likes (`StepInput.keepAwake`) |

Engines that push steadily do not keep her awake, and a body that only flies past wakes nobody.

**What she stands on.** A ground cell bears a body when it pushes her within 45 degrees of straight up. `Change.OnGround`
tells it once for each cell, and `Change.OffGround` once, when she has been off it for a quarter of a second or when the
cell is gone. A wall beside her is not told.

## Coasting

In space a wreck never comes to rest, so there it coasts instead (`Activity.COASTING`). It is not stepped: its place
follows from where it began to coast, its speed and the time (`Coasts`), and it keeps turning about the axis it had.
There is no group, no change and no ledger for it, and it costs what a body at rest costs. The way it began is kept, so
nothing adds up over hours.

A body begins to coast when all of this holds:

- the caller says nobody is near (`StepInput.nobodyNear`) and does not keep it awake;
- nothing pushes it, and no drag would: no engines, no weight, no air;
- it does not touch the ground and has no marked overlap, and its crash is over (two seconds without a change, nothing
  owed);
- its landing feet are all the way out, and it has no shield, no polarized plating, no tow line and no clamp;
- its way is clear for the next two seconds: no body and no ground is on it, as everybody moves now.

It wakes when one of the first three ends (`ASKED`, `FORCE`, `CHANGED`), and with `CONTACT` before anything can touch
it. A body that is awake is tested against it in every step, as against a body at rest, so it finds the wreck where the
wreck is however late it swerves. For ground and bodies that are not stepped either, its way is looked at again once a
second, and at once when somebody comes to rest, when a body is added or changed, and when the ground is changed.

**Clumps.** Two hulls whose hooks hold never come apart. When no block of them moves faster than 1 cm/s against the
rest, they coast as one body round their common centre, and wake together. So do bodies that only lie against each other,
as the wrecks in and on a big ship do, but only while the clump turns so slowly that the turning would give none of them
1 cm/s in two seconds. What lies loose on a hull that turns faster stays awake until it has flown off.

A body that turns round another is half a step behind at the end of a step, and that much more is allowed
(`Coasts.together`). Two that turn as one lose a little speed at their hooks in every step that is taken, which wears
blocks, but their crash still counts as over (`GroupStep.hangs`). So while somebody is near them, and they are stepped,
hooks that hold two hulls turning fast wear out in minutes; while they coast, nothing wears.

## Overlap that no motion caused

A block that appears inside another (a ship is spawned, a door closes, ground loads late) is marked at the start of the
step. Marked blocks do not push, slow or damage anything against that one body until they are out of everything of it.
`EngineRegion.cellUse` tells a caller what is in a cell, before he puts a block back.

## Why the order of the bodies does not matter

- Bodies are ordered by their state (cells, weight, place, speed), never by their number or by who was added first.
- Which side gives, which body's blocks are gone through first and every other tie goes by that order.
- The pushes of a part have one answer (the bowl), and all of them are found before anything moves or breaks.
- Loose blocks of a part are picked up in one blow.
- Only finished steps go out, and their changes are sorted by body and cell.

Two bodies whose states are the same to the last bit are the same body in the same place, so there is nothing to order.
The crash lab runs each pair twice, with the ships named the other way round, and compares every bit.

## Torn hulls hold each other

No push is ever stronger than what stops the two at the place where they touch, so nothing is thrown back there. But a
hit off the middle sets both spinning, and a corner that turns past would push the other hull away, as it does with two
tumbling boxes. Real hulls do not come apart like that: plating that was driven into other plating is stuck in it.

So where a contact between blocks of two hulls leaves wear, the two blocks are **hooked** at that place (`Hook`):

- **It only holds back.** While the two move apart there, against the way the face was driven in, the hook pulls back.
  What it has left over holds them sideways, so two hooked hulls do not slide off each other either. While they close
  there it does nothing.
- **Its strength** is the shear strength of the softer block times the size of the place, for the pull and the sideways
  hold together. When both are as soft, the block that was crushed tears.
- **It never makes speed.** In `PushSolve` a hook is a patch that is turned round: it pulls with all it has while the
  two still part at the end of a part of a step, and with just what is needed when that is enough. Sideways it holds
  like the grip of a patch. So it is one more term of the same bowl, and both orders of a pair give the same bits.
- **It ends** when it has taken the tear work of the softer block, in the share of its size, or when the place has moved
  out by as much as it was driven in, whichever comes first. Out is every way but deeper in.
- **What it takes** goes on the softer block as wear and into the ledger as tearing. A block whose wear is full comes
  off as torn, and its hook is out. A hook that holds two hulls still under a steady pull lets them creep by less than
  0.1 mm a second; that work is heat and wears nothing.

A plate under a second press can move farther than the work of crushing has driven it in. For example, a
square metre of plating resists with 4 MN. A press spending 4,000 J can bury that area another 1 mm. If the face
advanced 10 mm, it can travel back 9 mm before the buried plate pulls on it again. Four sample points track
their own gaps as the hulls turn. A point that has pulled clear cannot carry a share of the tearing load.
The solver saves those distances and the released points with the contact.

The footprint can grow as an edge drives into a face. The solver divides crush work by the pressure of the
giving block to find the volume it paid for. A narrow bite of 0.01 square metre at 0.1 m depth accounts for
0.001 cubic metre. A further 40 kJ at 4 MN per square metre pays for another 0.01 cubic metre. At 0.11 m
depth this is a total effective area of 0.1 square metre. The hook retains the existing anchors while the
middle advances. When a corner advances instead, the new area is still bounded by the paid volume.

When one block breaks, the hook can pass to a plate directly behind it. A gap in the hull ends that continuous
contact. If the tooth crosses the gap and strikes another plate, crushing that new plate starts a new bite.

Docking, resting and gentle landings leave no wear and form no hooks. Neither do a block that HOLDS, a pair
marked "no shield contact", natural ground, a foot that gives way or a shield face.
Hooked hulls are solved together also while no block of one is in the other, so engines, tractors and a third ship can
pull them free when they are strong enough. When a hull splits, a hook goes with the piece its block is on.

What a hook can hold back is small next to a crash: 0.18 MN and at most 1.6 MJ for a square metre of plating, against
4 MN and 4 MJ to crush it.

### Earlier pair runs

These counts came from older versions of the solver and the ship designs. The [current lab procedure](crash-lab.md)
measures separation for each pair and distinguishes the speed caused by common rotation while still held.
The 5% check applies to the resulting speed. After release it applies to all of the separation speed.

In the original 406-pair run at 60 m/s, 17 pairs exceeded 5% without hooks and 13 with hooks. In all 13 the
off-centre impact converted some spin to separation.

- Eleven tear loose. When `endeavour4` and `aeternum` begin to part, their hooks can take about 14 MJ, and the two still
  have over 800 MJ of spin. They come apart at 10.7 m/s, which is about 200 MJ.
- Two never come apart: `endeavour` with `endeavour3`, and `fleet_torpedo_boat` with `halcyon`. They stay hooked and
  turn round each other as one body. The lab measures the speed along the line on which they met, and that speed
  changes as the two turn, while their middles part with less than 1 m/s.

`endeavour` with `endeavour3` passed at 60 m/s without hooks, with 3.4%, and reached 17.4% with them.
Without hooks it also failed at 59, 61 and 62 m/s.

A later run included breakup and changes to how the solver handles orientation. These 12 of the 406 exceeded 5% in that run.
`endeavour4` from `endeavour5` (29%) and `aeternum` (19%),
`aeternum` from `tempest` (16%) and `strake` (10%), `endeavour3` from `bastion` (10%), `fleet_torpedo_boat` from
`halcyon` (12%) and `cosco` (5%), `endeavour` from `tempest` (7%) and `raider` (6%), `survey_skiff` from `bastion` (7%),
`tender` from `tempest` (6%) and `resolute` from `cosco` (5%). That run reported no other refusals.

## The sums

`StepLedger` closes for every group and step: motion before, plus the work of weight, engines, air and water, less
motion after, is what was spent on crushing, tearing, rubbing, heat, thrown blocks and broken ground. Momentum closes in
the same way, with what thrown blocks took along. Damage that slowed nobody is its own line, `unpaid`. Every sum is made
from what was really done to the bodies, none from what was meant.

`FirstTouch` keeps the closing speed and the energy of the two against each other at first touch. That energy is what a
hit can snap a hull with. `PlaneSums` tells a caller how many blocks each whole plane of a body still has, and decides
nothing.

## What is remembered from one step to the next

| What | Where | Kind of value |
|---|---|---|
| Place, attitude, speed and spin of a body | `EngineBody.motion` | point, turn, directions |
| `wear` and `depth` of each cell | `EngineBody` | plain; the face is in the ship's axes |
| `given`, a speed and a spin for each giver | `EngineBody.given` | directions |
| Live contacts: number, answer, steps since the last touch, work each side gave | `ContactBook` | plain |
| Hooks of a contact: the two blocks, the place and its way, where it went deepest, its size, how far it was driven in, what it has taken | `LiveContact.hooks`, written by `HookMemory` | plain, and in the axes of the two ships |
| Wrecks the crash of a contact has made, and steps in which it broke nothing | `LiveContact` | plain |
| What is left of the hit of a contact, to snap a hull with | `LiveContact.hit` | plain |
| What a hull weighed when she was whole, also for every piece of her | `EngineBody.whole` | plain |
| The push and twist each plane of a hull could not pass on | `EngineBody.overloads` | in her own axes |
| Finished blocks that have to wait for the next step, and whether blocks are still too deep in each other | `LiveContact` | cells, plain |
| How much of its step a body has still to do | `EngineBody.left` | plain |
| Work a crash did beyond its share, world blocks still to write, steps since anything changed, and which bodies are one crash | `WorkShares` | plain |
| How many contacts two bodies have had | `ContactBook` | plain |
| Steps in which a body has not moved, and how far it crept in them | `EngineBody` | plain |
| How many cells above a broken or pushed in cell of the ground were packed into it | `GroundCells.Damage` | plain |
| Whether a body rests, and what pushed it when it went to rest | `EngineBody`, `EngineRegion` | plain, directions |
| Where a body began to coast and how it moved then, the middle it turns round and its speed, the steps since, and the steps to the next look | `EngineBody.coast` | point, turn, directions, plain |
| The ground cells a body stands on, and steps since it last touched each | `Stands` | cells of the ground |
| How far each landing foot is in | `EngineBody.feet` | plain |
| Which shield faces ran out while a ship is still in the box | `RegionSolver.shieldsDown` | plain |
| The tow lines and clamps of the last step | `RegionSolver.joints` | in the axes of the two ships |
| Marked cells, against whom, and since which step | `Marks` | cells |
| Pairs of cells that motion pressed into each other while neither may break | `Marks.driven` | cells |
| Wear and depth of ground cells, who did it, and how many cells above were packed into each | `RegionSolver` | cells of the ground, plain |
| Which bodies the caller added or changed since the last step, and which blocks he took out | `EngineRegion` | plain |
| What a body carries besides her blocks | `EngineBody.loads` | in her own axes |

Nothing else is carried over. The solver starts every step without a guess from the one before, so a step can be thrown
away and done again.

### Saving a crash in its middle

`EngineRegion.remember(body)` writes all of this down for the whole crash a body belongs to: the bodies that touch, that
touched in the same crash, that are tied together, or that have a block marked against each other.
`EngineRegion.start(body)` gives each of them with her blocks, loads and landing feet. Add them to another region, or to
the same one later, hand the memory to `recall`, and the crash goes on to the same last bit as one that was never saved
(`SavedCrashTest`).

- Each value is marked: a plain number, a value in a ship's axes, a direction, a point, or how a body lies.
  `GroupMemory.moved(turn, shift)` turns and shifts all of them, so a crash can go on in another place. Then it ends the
  same but for rounding. Ground cells are points in the middle of the cell and only fit again after a shift by whole
  blocks or a quarter turn.
- The other ship is named by her number. When she is not there, all that was between the two is left out. A block that
  is gone by then is left out as well.
- `recall` refuses what it cannot read, or what was written with another table of blocks, and then nothing has changed.
- Left out on purpose: blocks of other crashes that still wait to be written to the world (`WorkShares.leftBehind`),
  which belong to the region.

## For whoever adds to this

- Whatever the solver remembers from one step to the next goes into the table above, into `CrashMemory` (or
  `EngineRegion.write` and `read`), and into `RememberedFieldsTest`, which is red when a field is added and nobody said
  so. Add a crash that needs it to `SavedCrashTest`.
- A new kind of push is a patch with its own strength, or a holding one, as a foot (`Giving`), a shield (`Faces`)
  and a joint (`Ties`) are. Put it into the bowl of `PushSolve`; do not push a body a second time after the solve.
- A push that takes closing speed away has to be noted for the planes of both hulls as well (`Mover.strain`). A push
  that does not may not be, or a ship snaps while she stands.
- A new way to lose energy is a line of `EnergyLine`.
- A step works on copies (`EngineBody.fork`, `LiveContact.copy`), and what all groups share is written in
  `RegionSolver.outcome` only, after the last thing that can fail. So a step that fails leaves nothing behind. Ask the
  caller's `GroundSource` and `OutsideForce` before that.
- Groups are solved on several threads at once. `GroundSource`, `OutsideForce` and the tables have to stand that.
- A body can end a step with time left (`EngineBody.left`), because the limits cut it short. Count seconds or finished
  steps, not calls.
- Never measure along the axes of the region how far a body goes or how big it is, or the crash depends on which way it
  faces. `Reach.travel` takes the ship's own box.
- Whatever pushes a body from afar has to keep it from coasting and wake it (`Coasts`).
- What names a block has to hear when the block goes: broken (`Hooks.lost`), off with a piece (`Heirs`), off with debris
  (`GroupStep.breakUp`), or taken by the caller.
- Never order anything by a body's number, by a hash or by the time it was added.
