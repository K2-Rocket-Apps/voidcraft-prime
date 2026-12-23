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
   part (an eighth when neither side may break). Slow contacts take one part, a crash at 60 m/s about four to eight.
4. Each part: find the blocks that are in each other half way through it, make patches, solve the pushes, move the
   bodies, take the work off the blocks that gave way, make room.
5. The changes of all groups are sorted and handed out: caller's changes first, then by kind, body and cell.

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

## How the pushes are found

All pushes of a part are found at once. The speeds at its end are the lowest point of one bowl-shaped sum: how much the
bodies resist a change of speed, plus for every patch its strength times the speed at which it still closes. A bowl has
one lowest point, so there is one answer. Drag is part of the sum, taken at the speed of the end. Newton's method finds
the point; three rounds are done, because the sideways hold depends on the push.

A push that stops two bodies before the end of the part acted only for a share of it. The bodies are moved with the time
at which each push acted, so light ones do not stop too late. Only the part of a push that took away what the two closed
with came early. The rest bears a weight or an engine against them, all the time, and moves nobody: a pile lies still.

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

Ground that breaks has weight too (`BROKEN_GROUND`). It has to get out of the way while it is crushed, so its weight is
picked up in step with its wear. When a block is torn off the edge of a hole, what is not crushed of it falls back into
the hole and nobody has to carry it. The depth in soil then does not depend on how a ship lies across the ground's
blocks.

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

## Nothing bounces, and yet two ships can drift apart

No push is ever stronger than what stops the two at the place where they touch, so nothing is thrown back there. But a
hit off the middle sets both spinning. When two hulls that spin lie against each other, a corner of one that turns
past pushes the other away, as it does with two tumbling boxes, and the crash's own spin becomes speed apart. No energy
is made: every joule comes out of the spin, and part of it is lost again as damage. The crash lab counts this as
`BOUNCED` when it is more than 5% of the closing speed, and a ship that falls on her stern, pitches over her keel and
rises on her nose counts as well. Nothing in the engine holds two hulls together once they are in each other.

## The sums

`StepLedger` closes for every group and step: motion before, plus the work of weight, engines, air and water, less
motion after, is what was spent on crushing, tearing, rubbing, heat, thrown blocks and broken ground. Momentum closes in
the same way, with what thrown blocks took along. Damage that slowed nobody is its own line, `unpaid`. Every sum is made
from what was really done to the bodies, none from what was meant.

`FirstTouch` keeps the closing speed and the energy of the two against each other at first touch, and `PlaneSums` the
sum of the blocks in each whole plane of a body. Both are there for the research on ships that snap, and decide nothing.

## What is remembered from one step to the next

| What | Where | Kind of value |
|---|---|---|
| Place, attitude, speed and spin of a body | `EngineBody.motion` | point, turn, directions |
| `wear` and `depth` of each cell | `EngineBody` | plain; the face is in the ship's axes |
| `given`, a speed and a spin for each giver | `EngineBody.given` | directions |
| Live contacts: number, answer, steps since the last touch, work each side gave | `ContactBook` | plain |
| How many contacts two bodies have had | `ContactBook` | plain |
| Marked cells, against whom, and since which step | `Marks` | cells |
| Pairs of cells that motion pressed into each other while neither may break | `Marks.driven` | cells |
| Wear and depth of ground cells | `RegionSolver` | cells of the ground |
| Which bodies the caller added or changed since the last step | `EngineRegion` | plain |
| What a body carries besides her blocks | `EngineBody.loads` | in her own axes |

Nothing else is carried over. The solver starts every step without a guess from the one before, so a step can be thrown
away and done again.

## For whoever adds to this

- Whatever the solver remembers from one step to the next goes into the table above, into `GroupMemory` and into
  `RememberedFieldsTest`, which is red when a field is added and nobody said so.
- A new kind of push (a shield, a foot, a strut) is a patch with its own strength, or a holding one. Put it into the
  bowl of `PushSolve`; do not push a body a second time after the solve.
- A new way to lose energy is a line of `EnergyLine`.
- Never order anything by a body's number, by a hash or by the time it was added.
