# Can ships snap in half?

Research for issue #1049, the crash lab of the ship engine. No solver code was changed. All of it ran in a throwaway
copy of the engine as it was at `d1ba5b20a`, with the real blocks of the 29 ships.

## The answer

**Yes, there is a rule that breaks ships in hard crashes and never by lying still.** It is rule G below. Strength
alone can not do it.

- **While they do not crash.** 211 runs of ten simulated minutes each: standing on their keel, on landing feet, on
  legs only at their two ends, lying on their side, with another ship on their back, as a wreck, and towed. The rule
  broke a ship in 0 of them. The closest it came was 3.7% of a break. Strength alone broke a ship in 179 of them, the
  first engine's rule in 149.
- **In crashes.** The rule breaks 29 of the 29 ships in at least one hard crash.

| Ship | Blocks | Own weight, held at her ends | Slowest hit that could ever pay, m/s | Breaks while she does not crash | Breaks in a crash |
| --- | ---: | ---: | ---: | --- | --- |
| Tow drone | 18 | 0.9x | 4.8 | no, in 9 runs of 10 min | yes, in 11 of 22 random crashes at 60 m/s |
| Tow corvette | 49 | 5.6x | 4.0 | no, in 9 runs of 10 min | yes, 40% off (T-bone at 60 m/s) |
| Escape pod | 46 | 0.3x | 2.3 | no, in 8 runs of 10 min | yes, 8% off (on a ridge at 30 m/s) |
| Capture corvette | 119 | 3.2x | 3.6 | no, in 8 runs of 10 min | yes, 41% off (on a ridge at 30 m/s) |
| Tow tug | 106 | 12.7x | 3.3 | no, in 9 runs of 10 min | yes, 47% off (T-bone at 60 m/s) |
| Shuttle | 203 | 0.4x | 12.6 | no, in 9 runs of 10 min | yes, 36% off (on a ridge at 30 m/s) |
| Survey skiff | 299 | 0.4x | 14.2 | no, in 9 runs of 10 min | yes, 41% off (on a ridge at 30 m/s) |
| Fleet corvette | 370 | 1.0x | 7.3 | no, in 9 runs of 10 min | yes, 43% off (on a ridge at 30 m/s) |
| Fleet torpedo boat | 378 | 1.1x | 7.3 | no, in 9 runs of 10 min | yes, 42% off (on a ridge at 30 m/s) |
| Shield gunboat | 508 | 1.1x | 4.6 | no, in 9 runs of 10 min | yes, 39% off (on a ridge at 30 m/s) |
| Halcyon | 691 | 1.9x | 5.5 | no, in 9 runs of 10 min | yes, 47% off (on a ridge at 30 m/s) |
| Target drone | 917 | 2.8x | 5.3 | no, in 9 runs of 10 min | yes, 45% off (on a ridge at 30 m/s) |
| Resolute | 1,279 | 0.5x | 9.7 | no, in 9 runs of 10 min | yes, 48% off (on a ridge at 30 m/s) |
| Shield bastion | 1,598 | 1.6x | 7.1 | no, in 9 runs of 10 min | yes, 45% off (on a ridge at 30 m/s) |
| Tender | 1,722 | 1.2x | 7.1 | no, in 9 runs of 10 min | yes, 46% off (on a ridge at 30 m/s) |
| Endeavour | 2,388 | 7.2x | 2.7 | no, in 9 runs of 10 min | yes, 46% off (on a ridge at 30 m/s) |
| Endeavour 2 | 2,388 | 5.6x | 4.2 | no, in 9 runs of 10 min | yes, 44% off (on a ridge at 30 m/s) |
| Endeavour 3 | 2,388 | 7.2x | 2.7 | no, in 9 runs of 10 min | yes, 46% off (on a ridge at 30 m/s) |
| Endeavour 4 | 2,388 | 8.2x | 3.6 | no, in 9 runs of 10 min | yes, 46% off (on a ridge at 30 m/s) |
| Endeavour 5 | 2,388 | 12.6x | 2.8 | no, in 9 runs of 10 min | yes, 47% off (on a ridge at 30 m/s) |
| Raider | 7,369 | 2.3x | 3.4 | no, in 9 runs of 10 min | yes, 50% off (on a ridge at 30 m/s) |
| Strake | 10,729 | 14.9x | 4.1 | no, in 8 runs of 10 min | yes, 45% off (on a ridge at 30 m/s) |
| Horizon | 16,931 | 6.3x | 3.9 | no, in 9 runs of 10 min | yes, 48% off (on a ridge at 30 m/s) |
| Concordance | 147,283 | 6.1x | 8.2 | no: 10 min towed, 3 s standing | yes, 37% off (on a ridge at 30 m/s) |
| Aeternum | 166,089 | 10.2x | 5.5 | no: 10 min towed, 3 s standing | yes, 42% off (T-bone at 60 m/s) |
| Bastion | 203,415 | 11.7x | 3.3 | no: 10 min towed, 3 s standing | yes, 47% off (on a ridge at 30 m/s) |
| Thessaly | 234,646 | 5.3x | 7.1 | no: 10 min towed, 3 s standing | yes, 42% off (T-bone at 60 m/s) |
| Tempest | 243,709 | 13.7x | 4.3 | no: 10 min standing and towed | yes, 36% off (on a ridge at 30 m/s) |
| Cosco | 1,180,244 | 32.7x | 2.7 | no: 10 min towed, 3 s standing | yes, 35% off (T-bone at 60 m/s) |

The six capital ships could not be tried standing for as long as the others. See [Capital ships](#capital-ships).

It is built since 2026-12-26: [When a hull snaps](../ship-engine-contact.md#when-a-hull-snaps) says what the engine
does. Two things are not as in the research. One hit has to pay alone, what is left of several hits is not added up.
And only planes that leave a quarter of the ship on both sides are looked at, so the slowest hit that can pay is
faster for some ships than in the table above, which counts planes that leave a twentieth. `./gradlew crashLabPrint`
prints it for every ship. What the owner still has to choose is listed below.

## Why the first engine broke ships that only stood there

It compared the load on every whole plane across a hull with what the blocks there hold, and broke the hull when the
load stayed above that. A weight never goes away. So the sum went up until the ship broke.

Strength can not decide this. Held at her two ends, 24 of the 29 ships overload a plane by their own weight, the Cosco
33 times over. Held in the middle, 21 do. Nobody wants a ship to break on her landing legs. So the question is not "is
the load too high" but "did a hit happen that pays for tearing her apart".

## The rule

For every whole plane across the hull, along each of the three axes. A plane breaks when both are true in one step:

1. **A hit can pay for it.** What is left of the closing energy of the hit is at least the tear work of the plane. It
   starts as `FirstTouch.closingEnergy`. From then on it is the smaller of what it was and the motion the two still
   have against each other. Tear work of a plane: for each block and the block behind it, the smaller `tear_mj` of the
   two, added up.
2. **The two parts really come apart.** While the load on the plane is above what it holds, the part of the push it
   can not pass on is added up. While the load is below, the sum goes down again. The plane breaks when that push
   would move the two parts against each other with at least the tear work.

What counts as load makes it safe:

- **Only pushes that take closing speed away count.** Weight, engines and tractor beams never do. The solver knows
  this share of each push already.
- **Pressing two parts together does not part them.** Only pull, shear, bending and twist count.

Then the tear work is taken from the motion of the two that hit, the smaller part becomes a body of its own, and every
block keeps the speed it had.

**Why no length of time can break a ship at rest.** Lying still, being towed or running the engines never raises what
is left of a hit. Only a new touch brings a new hit, and it brings no more than the motion it had. The table above
has, for each ship, the slowest hit that could pay for her weakest plane. It is above 2 m/s for all 29. So docking and
landing at 2 m/s can not break any whole ship, however long she stays.

## What was compared

All rules watched the same runs at the same time. Watching changes nothing: all 253 pairs of the 23 smaller ships gave
the same steps, depth, separation and lost blocks as without it.

| Rule | A plane breaks when | 211 runs of ten minutes at rest: breaks in | 253 random crashes at 60 m/s: breaks someone in |
| --- | --- | ---: | ---: |
| A | the load is above what it holds | 179 | 253 |
| B | as A, for long enough. This is the first engine's rule | 149 | 251 |
| C | the hit can pay for it, whatever the load | 0 | 251 |
| D | A and C | 0 | 251 |
| E | the parts come apart and the hit can pay, all loads | 0 | 236 |
| F | E, but only pushes that take closing speed away | 0 | 236 |
| **G** | F, and pressing does not count | **0** | **234** |
| H | G, but the hit does not have to pay | 29 | 238 |

- C to G are all safe at rest, because in all of them a hit has to pay. H shows that this is what does it: without it
  the same rule breaks ships that lie still.
- C and D break too easily. They break an Endeavour that comes down flat at 3 m/s.
- E and F break small solid ships by squeezing them. That is crushing, and the solver does that already.
- G breaks most ships somewhere between 6 and 80 m/s, by how the ship is built and hit. It picks a plane near the
  middle when she is bent, and the bow when she is only pushed from ahead.

## Ships that do not crash

Each run is 36,000 steps, which is ten minutes. Every ship is tried:

- on her keel, or on lab feet when her keel can not carry her;
- on landing feet;
- on legs only under her bow and her stern, the worst way to stand;
- on her side;
- with the heaviest ship on her back that stays there;
- as a wreck, after a T-bone at 60 m/s, on her keel and on legs at the ends of what is left;
- towed: a tractor beam of 1.5 and of 12 MN pulls one block of her bow sideways all the time. In the game a beam pulls
  at the centre of mass, so this is worse than anything a crew can do.

After ten minutes less than 0.1 J is left of the hit of setting her down. The weakest plane of any ship needs 130,000
J.

| Ship | Runs of ten minutes | A breaks her in | B breaks her in | G breaks her in | G came nearest |
| --- | ---: | ---: | ---: | ---: | ---: |
| Tow drone | 9 | 7 | 2 | 0 | 0 |
| Tow corvette | 9 | 9 | 9 | 0 | 0.2% |
| Escape pod | 8 | 6 | 3 | 0 | 0 |
| Capture corvette | 8 | 8 | 7 | 0 | 1.5% |
| Tow tug | 9 | 9 | 9 | 0 | 1.1% |
| Shuttle | 9 | 3 | 1 | 0 | 0 |
| Survey skiff | 9 | 4 | 1 | 0 | 0 |
| Fleet corvette | 9 | 8 | 7 | 0 | 0.1% |
| Fleet torpedo boat | 9 | 8 | 7 | 0 | 0.1% |
| Shield gunboat | 9 | 8 | 4 | 0 | 0.1% |
| Halcyon | 9 | 7 | 5 | 0 | 0.6% |
| Target drone | 9 | 8 | 8 | 0 | 0.5% |
| Resolute | 9 | 8 | 6 | 0 | 1.5% |
| Shield bastion | 9 | 8 | 4 | 0 | 0.4% |
| Tender | 9 | 7 | 5 | 0 | 0.2% |
| Endeavour | 9 | 9 | 9 | 0 | 3.7% |
| Endeavour 2 | 9 | 9 | 9 | 0 | 1.5% |
| Endeavour 3 | 9 | 9 | 9 | 0 | 3.7% |
| Endeavour 4 | 9 | 9 | 9 | 0 | 2.0% |
| Endeavour 5 | 9 | 9 | 9 | 0 | 3.1% |
| Raider | 9 | 7 | 7 | 0 | 1.3% |
| Strake | 8 | 7 | 7 | 0 | 1.4% |
| Horizon | 9 | 8 | 8 | 0 | 1.6% |

"Breaks" means a part of at least 5% of the weight comes off. "G came nearest" is how close G came to that: 100% is a
break.

### Capital ships

One step of a standing capital ship takes 0.03 to 1 s, so ten minutes of all six, standing in every way, would take
about 26 hours. What was run is below. Towing was run for the whole ten minutes, with the strongest beam there is, 240
MN.

| Ship | How she stands | Seconds | A | B | G came nearest |
| --- | --- | ---: | --- | --- | ---: |
| Concordance | on her keel, or lab feet | 3 | holds | holds | 0 |
| Concordance | on legs at her ends | 3 | breaks | breaks | 0.4% |
| Concordance | towed at the bow, 240 MN | 600 | holds | holds | 0 |
| Aeternum | on her keel, or lab feet | 3 | breaks | breaks | 0.9% |
| Aeternum | on legs at her ends | 3 | breaks | breaks | 0.8% |
| Aeternum | towed at the bow, 240 MN | 600 | holds | holds | 0 |
| Bastion | on her keel, or lab feet | 3 | breaks | breaks | 0.1% |
| Bastion | on legs at her ends | 3 | breaks | breaks | 2.0% |
| Bastion | towed at the bow, 240 MN | 600 | breaks | breaks | 0 |
| Thessaly | on her keel, or lab feet | 3 | breaks | holds | 0 |
| Thessaly | on legs at her ends | 3 | breaks | breaks | 0.4% |
| Thessaly | towed at the bow, 240 MN | 600 | holds | holds | 0 |
| Tempest | on her keel, or lab feet | 600 | breaks | breaks | 1.9% |
| Tempest | on legs at her ends | 3 | breaks | breaks | 1.4% |
| Tempest | towed at the bow, 240 MN | 600 | breaks | breaks | 0 |
| Cosco | on her keel, or lab feet | 3 | breaks | breaks | 5.8% |
| Cosco | on legs at her ends | 3 | breaks | breaks | 4.5% |
| Cosco | towed at the bow, 240 MN | 600 | breaks | breaks | 0 |

### Piles that fell

A pile whose lower ship gives way is not at rest, because the upper one falls. This happened in three piles of the
first try, which lasted 25 s. G broke the ship that fell in all three:

| Pile | What happened | G |
| --- | --- | --- |
| Escape pod on a capture corvette | the pod rolled off, 3.7 blocks down | an 8% piece of the pod |
| Endeavour 3 on a raider | the raider stands on stone legs, they were crushed. The Endeavour fell 22 blocks and hit at 12 m/s | the Endeavour in half |
| Strake on a strake | the upper one slid off, 7 blocks down, 5.7 m/s | a piece of 5 to 25% of the one that fell |

In a fourth pile, a shuttle on a shield gunboat, the shuttle fell and nothing broke. So these are crashes, and the
rule treats them as crashes. That the legs of a raider give way is a question of blocks, not of this rule.

### A parked ship that is hit

Six ships stood on legs at their two ends, which is the most their own weight can load them, and a shuttle of 203 t
came down on them at 15, 20, 30 and 50 m/s. With G:

- Strake, Horizon and Tender stay whole at every speed.
- Halcyon loses a piece at 50 m/s, Endeavour 5 from 20 m/s, Endeavour 3 at every speed.
- Each piece is 5 to 25% of the ship. No ship breaks in half, and none breaks before the shuttle touches her.

## Ships that crash

Two crashes were made to bend ships: a fall at 30 m/s across a ridge of rock two blocks high, and a ship flying nose
first into the side of her twin at 60 m/s. And there are the random crashes of the crash lab.

| Ship | Falls at 30 m/s on a ridge | T-bone with her twin, 60 m/s | Random crashes, 60 m/s: broken in | a quarter or more off in |
| --- | ---: | ---: | ---: | ---: |
| Tow drone | holds | holds | 11 of 22 | 8 |
| Tow corvette | 35% | 40% | 21 of 22 | 19 |
| Escape pod | 8% | 8% | 21 of 22 | 12 |
| Capture corvette | 41% | 33% | 19 of 22 | 18 |
| Tow tug | 46% | 47% | 22 of 22 | 21 |
| Shuttle | 36% | holds | 16 of 22 | 14 |
| Survey skiff | 41% | holds | 14 of 22 | 14 |
| Fleet corvette | 43% | 16% | 19 of 22 | 14 |
| Fleet torpedo boat | 42% | 15% | 17 of 22 | 13 |
| Shield gunboat | 39% | 18% | 19 of 22 | 15 |
| Halcyon | 47% | 32% | 19 of 22 | 14 |
| Target drone | 45% | 31% | 14 of 22 | 9 |
| Resolute | 48% | 32% | 6 of 22 | 6 |
| Shield bastion | 45% | 28% | 10 of 22 | 7 |
| Tender | 46% | 10% | 10 of 22 | 9 |
| Endeavour | 46% | 45% | 18 of 22 | 14 |
| Endeavour 2 | 44% | 32% | 15 of 22 | 9 |
| Endeavour 3 | 46% | 45% | 15 of 22 | 12 |
| Endeavour 4 | 46% | 45% | 12 of 22 | 5 |
| Endeavour 5 | 47% | 36% | 9 of 22 | 0 |
| Raider | 50% | 38% | 5 of 22 | 5 |
| Strake | 45% | 30% | 11 of 22 | 10 |
| Horizon | 48% | 48% | 5 of 22 | 3 |
| Concordance | 37% | 37% | not run | not run |
| Aeternum | holds | 42% | not run | not run |
| Bastion | 47% | 37% | not run | not run |
| Thessaly | holds | 42% | not run | not run |
| Tempest | 36% | 36% | not run | not run |
| Cosco | holds | 35% | not run | not run |

A number is the share of the weight in the smaller part, when a plane breaks. "Random crashes" are the seeded pairs of
the crash lab: each of the 23 smaller ships against the 22 others.

### How fast it has to be

Speeds in m/s at which a part of 5% / of 25% comes off first. Steps tried: 1 to 60 flat, 1 to 30 on the ridge, 5 to
100 for the T-bone. "no" means not up to the fastest.

| Ship | C, flat on rock | G, flat on rock | G, on a ridge | G, T-bone |
| --- | ---: | ---: | ---: | ---: |
| Tow drone | 6 / 6 | no / no | no / no | no / no |
| Tow corvette | 10 / 10 | 15 / 20 | 8 / 8 | 20 / 20 |
| Escape pod | 15 / 40 | no / no | 30 / no | 25 / no |
| Capture corvette | 6 / 6 | 10 / 15 | 8 / 8 | 20 / 20 |
| Tow tug | 10 / 10 | 10 / 10 | 6 / 6 | 15 / 15 |
| Shuttle | 30 / 30 | no / no | 30 / 30 | 50 / 100 |
| Survey skiff | 40 / 40 | no / no | 30 / 30 | 80 / 80 |
| Fleet corvette | 8 / 15 | 60 / 60 | 30 / 30 | 40 / 80 |
| Fleet torpedo boat | 8 / 15 | 60 / 60 | 30 / 30 | 50 / 80 |
| Shield gunboat | 5 / 15 | 30 / 60 | 30 / 30 | 50 / 80 |
| Halcyon | 30 / 30 | 60 / no | 15 / 15 | 20 / 40 |
| Target drone | 6 / 15 | 30 / 60 | 30 / 30 | 50 / 50 |
| Resolute | 15 / 15 | 60 / 60 | 20 / 20 | 50 / 50 |
| Shield bastion | 8 / 8 | 30 / 40 | 20 / 30 | 50 / 50 |
| Tender | 30 / 30 | 60 / 60 | 20 / 20 | 60 / 100 |
| Endeavour | 3 / 6 | 15 / 40 | 8 / 8 | 15 / 30 |
| Endeavour 2 | 5 / 10 | 30 / no | 15 / 15 | 20 / 40 |
| Endeavour 3 | 3 / 6 | 15 / 40 | 8 / 8 | 15 / 30 |
| Endeavour 4 | 4 / 10 | 30 / 60 | 15 / 15 | 20 / 40 |
| Endeavour 5 | 3 / 10 | 30 / 60 | 10 / 15 | 15 / 50 |
| Raider | 3 / 4 | 60 / 60 | 1 / 1 | 20 / 20 |
| Strake | 10 / 15 | 15 / 15 | 8 / 8 | 15 / 20 |
| Horizon | 5 / 6 | 30 / 30 | 8 / 8 | 10 / 20 |

## A real cut

The last test let rule G really cut the ship in the trial copy, and the crash lab's judge looked at the result.

When every plane with 5% of the weight behind it may break, one crash crumbles a ship. Two raiders broke 42 times in
one T-bone. At 100 m/s small pieces of an Endeavour 3 went through each other. That is no good.

So the smaller part has to be **at least a quarter of the ship as she was whole**, for every later piece of her too.
Then a ship breaks into two or three parts, and the judge passed all 11 crashes:

| Crash | Cuts | Parts, blocks | Tear work paid | Depth, with no cut |
| --- | ---: | --- | ---: | --- |
| Endeavour 3 nose to nose, 60 m/s | 0 | | | 20.3, the same |
| Endeavour 3 nose to nose, 100 m/s | 1 each | 1103 and 788; 1103 and 766 | 41 MJ each | 27.6, 27.8 |
| Endeavour 3 into the side of her twin, 60 m/s | 1 | 1236 and 1000 | 33 MJ | 17.4, 16.6 |
| Endeavour 3 nose into rock, 60 m/s | 1 | 1103 and 531 | 41 MJ | |
| Endeavour 3 on a ridge, 30 m/s | 1 | 1258 and 1057 | 28 MJ | |
| Strake into the side of her twin, 60 m/s | 3 | rammer 6988 and 2998; rammed 4386, 2836 and 2788 | 351 MJ | |
| Strake on a ridge, 30 m/s | 1 | 5834 and 4797 | 361 MJ | |
| Raider into the side of her twin, 60 m/s | 1 each | 4322 and 2433; 5099 and 1444 | 250 MJ | |
| Horizon on a ridge, 30 m/s | 1 | 8572 and 8356 | 330 MJ | |

The rest are Endeavour 3 nose to nose at 200 m/s and the T-bone at 100 m/s, one cut each ship. The energy sums stayed
closed: 0.0% unpaid. The two pass marks of depth for Endeavour 3 nose to nose, 15 and 25 blocks, still hold.

The same real cut in the 253 random pairs of the 23 smaller ships, at 60 m/s: 250 pass every rule of the judge, and a
ship snaps in 167 of them, 213 cuts in all. Three pairs come apart too fast: Halcyon into Horizon 9.7%, Endeavour into
Raider 12.3%, Endeavour 4 into Endeavour 5 17.6%. In that copy torn hulls did not hook into each other yet, and the
judge looked at the biggest part of each ship only.

## What a builder needs

- `FirstTouch` has what the rule needs: the closing energy of each pair at first touch. The live contact has to keep
  one number more, what is left of it.
- `PlaneSums` is not enough. It counts blocks. The rule needs for each plane, over the joints across it: the tear
  work, the strength against pull and against shear, and where that strength sits (its first and second moments). And
  for each layer of blocks its weight and where that sits. Kept up to date block by block they were the same as built
  anew after each of 1144 steps with a loss.
- The solver has to hand out each push with its place, and with the share of it that took closing speed away.
- The rule runs at the end of a step, for the bodies with a live hit only. A ship at rest costs nothing.

## Limits of this research

- The engine copy is from before torn hulls hook into each other, before resting bodies sleep and before landing gear
  springs. A ship "on landing feet" stands on armour blocks.
- Only whole planes along the three axes of the hull are looked at. A wing or a mast that tears off at a slant is not
  found.
- A ship that tips over while she still touches the ground makes no new first touch. When she slams down, no hit is
  there to pay, and she does not break. This errs on the safe side.
- When several hits come at once, what is left of each is added up. Many ships that land on one back in the same
  moment could pay together. That was not tried.
- All speeds here come from three columns of the block table: `tear_mj`, `static_kpa` and `shear_kpa`. When the owner
  changes them, the speeds change. Rest stays safe as long as the slowest hit that could pay is faster than a landing.
- **Not run:** ten minutes standing for the capital ships other than the Tempest, and ten minutes of the Strake with
  another ship on her back. A second Strake slides off, and the next smaller ship was stopped after a quarter of an
  hour. On her keel, on feet, on legs at her ends, on her side, as a wreck and towed G broke her in none of eight runs
  of ten minutes.
- **The Raider breaks on the ridge even when she starts at 1 m/s, and that is a real fall.** She starts a block above
  the ridge, so she touches it at 4.5 m/s and not at 1: that hit is worth 110 MJ. She stands on stone legs that hold a
  twentieth of her weight. They are crushed, 494 blocks go, and she comes down 15 blocks. Only then, 69 steps after
  the touch, does a plane part, and the 110 MJ can pay its 61 MJ. The Horizon does the same at 1 and 3 m/s, loses no
  block and stays whole. So what breaks the Raider is the fall through her own legs. Set down where she touches at 2
  m/s or slower she has 22 MJ, and her weakest plane needs 60.

## What the owner has to choose

1. **How often.** With G someone breaks in 234 of 253 random crashes at 60 m/s, and 203 lose a quarter or more. One
   factor on the tear work makes it rarer. It can only make rest safer.
2. **How small a part may be.** A quarter of the whole ship is what worked here. Smaller pieces are the work of the
   crush rule and the loose pieces.
3. **Whether to build it now.** It needs the split event, and power, air and crew that can live in two halves. Those
   come in Phase 5.

## How it was run

A throwaway copy of `modules/voidcraft-engine` at `d1ba5b20a`, with one class that watches the pushes of each part of
a step, one that keeps the sums of each plane, and small main programs. All 29 hulls come from the crash lab's ship
files. Nothing of it is in the repository.

| What | Command, in the copy | Log |
| --- | --- | --- |
| Sums of all ships | `Ships all` | static |
| At rest, 25 s | `Rest small keel,feet,ends,stack,side,tow1 1500` | rest-first |
| At rest, ten minutes | `Rest <ship> keel,feet,ends,side,stack,wreck,ewreck,tow1,tow2 36000` | ten-1, ten-2a, ten-2b, ten-3 |
| Capital ships | `Rest <ships> keel,ends,tow4 200`, `Rest <ships> tow4 36000` | captime, ten-captow, ten-cap-tempest |
| Crashes | `Crash ridge:<ship>:30 tbone:<ship>:60` | crash-ridge, crash-first, cap-<ship> |
| Random pairs | `Crash list small253.txt 60` | pairs253 |
| Speeds | `Crash sweep small <scene>:@ <speeds>` | sweep-flat, sweep-ridge, sweep-tbone |
| Real cuts | `Crash <scenes>` with `-Dcut=6 -Dleast=0.25 -Dwhole=true -Dcheck=true` | whole-cuts |
| Real cuts, random pairs | `Crash list small253.txt 60` with `-Dcut=6 -Dleast=0.25 -Dwhole=true -Dboth=true` | pairs253-whole-first, pairs253-whole-rest |
| A parked ship that is hit | `Rest <ships> nudge5,nudge10,nudge20,nudge40 600` | nudge |
| The Raider, slowly on the ridge | `Crash ridge:raider:1 ridge:raider:2 ridge:raider:4 ridge:horizon:1 ridge:horizon:3` | ridge-slow |

The load on a plane is the push and the twist that the blocks in front of it must give to the blocks behind it, so
that the hull speeds up as one stiff body. Weight pulls on every block alike and drops out. What the plane holds, from
its joints: pull is the sum of the weaker static strengths, shear the sum of the weaker shear strengths. Bending is
0.866 times the root of pull times the second moment of that strength, about each of the two axes. Twist is found the
same way from shear. The load is the sum of the five shares.
