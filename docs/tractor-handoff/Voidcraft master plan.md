# Voidcraft Prime: the master plan

Written Saturday, December 26, 2026, about 9:20 PM Central.

This is the one file with everything: what you asked for, what got added, what Claude Code planned, what is built, what is running, and what is left.

- **Part 1 is for you.** Short and plain.
- **Part 2 is for the builder.** Exact names, numbers, files and rules.
- **Part 3 is the checklist.** Every ask of yours, with the date and where it stands.

---

# PART 1: THE PLAN IN PLAIN WORDS

## 1. The short version

- **The goal:** find a ship, scan it, pick what to break, and chase it into warp if it runs.
- **Sensors:** six new space sensors and two new fight sensors. Seven of the eight have code. The warp scanner does not.
- **Tactical:** sees everything the sensors find. You pick a part, a system, a power network or the whole ship. Then you pick Disable or Destroy.
- **Science:** runs the sensors on one map that zooms from your ship out to the galaxy.
- **Warp:** factors 1 to 9, and a chase where you ride a slipstream into their bubble.
- **State:** some of it is coded on GitHub. None of it is in the real game yet. 10 tests fail and the full build has never finished.
- **The big build is stopped.** It waits for your word.

**Still yours to pick:**

1. What happens to Boreshot, the extra warp look (section 9). You already said all three warps go in.
2. If the new Tactical and Science screens are right (section 10).
3. If anything is missing from this file.

## 2. What the marks mean

| Mark | Meaning |
|---|---|
| **BUILT** | The code is written and on GitHub. It is not merged and not in your game yet. |
| **PARTLY** | Some of it is written. The rest is listed. |
| **NOT STARTED** | It is planned, with no code. |
| **DEMO ONLY** | You can play with it on the demo page. It is not in the mod. |
| **IDEA ONLY** | Somebody said it. It is not in the build plan. |

Where each thing came from is in brackets, like *(you, Dec 25, 11:35 PM)*. "Claude's plan" means the plan file that Claude Code wrote.

## 3. What is running right now

**Working now:**

- **Merging the demo's screens:** the exact Voidcraft screens plus the best parts of the older demo, with better holograms and all the new targeting easy to see *(you, Dec 27, 12:06 AM)*.

**Stopped:**

- **The big build.** The old session pushed everything to pull request #1064 and stopped at 7:41 PM. You said no new agent until the plan is hammered out *(you, Dec 26, 7:28 PM)*.
- **The new ship engine.** That is a different job. It is paused until you say "resume" (section 17).

**Ready, not sent:**

- **The start prompt for the big build,** as one MD file that works for Codex or Claude Code: `Voidcraft build start prompt.md`, in this folder, with `voidcraft-build-handoff.zip` to hand over with it. It goes to a builder only when you say *(you, Dec 27, 11:42 AM)*.

**Finished pages:**

- **Voidcraft ship power:** all 15 ships in 3D with their real power. The wrong line about the Strake's breaker is fixed.
- **Resolution ship design:** the new sister ship in 3D, both floors, live power and all the specs *(you, Dec 26, 9:18 PM)*. https://claude.ai/artifact/1oVXRrwGu5HrcDqY7tkwd6
- **Voidcraft breakers:** all 15 ships with a picker, missions, "why does this help" tests, and Auto against flipping by hand.
- **Voidcraft bridge demo:** Tactical, Science, Warp chase and the Movie. Tactical and Science now run the game's own screen code, with the new targeting and sensors on top (Dec 26, 10:00 PM). You want them merged with the older version and made better (Dec 27, 12:06 AM). Being made.

## 4. The scoreboard

| Piece | State | What is left |
|---|---|---|
| ENGAGE ALL circles close enough to hit the Cosco | **BUILT** | The gain showed in the simulated fight, but not clearly in the real one |
| Tactical sees every scan fact | **BUILT** | It sends too much data, so that needs a decision |
| Aim at a system, a hull area or one part | **PARTLY** | Torpedoes, the lock-on show, clicking on the hologram |
| Science marks a part for Tactical | **BUILT** | Docs |
| Pick many parts, networks or the whole ship | **NOT STARTED** | All of it |
| Disable or Destroy | **NOT STARTED** | All of it |
| Scan big ships one region at a time | **NOT STARTED** | All of it |
| ENGAGE ALL picks weapons, engines and power | **NOT STARTED** | All of it |
| Big detailed holograms | **NOT STARTED** | All of it |
| Fire-control array | **BUILT** | On its own branch, needs joining |
| Structural scanner | **PARTLY** | Its best parts wait for region scans |
| Close-up planet scanner | **PARTLY** | Radiation and temperature, ships in orbit, a screen to see it on |
| Far planet scanner | **PARTLY** | Scanning while in warp, a screen |
| Solar system scanner | **PARTLY** | Star heat readings, scanning while in warp, a screen |
| Space sensor | **PARTLY** | A screen to see it on |
| Long-range ship scanner | **PARTLY** | Counting ships in other solar systems |
| Warp scanner | **NOT STARTED** | All of it |
| Intercept | **NOT STARTED** | All of it |
| Warp factors 1 to 9 | **NOT STARTED** | All of it |
| Slipstream and the warp chase | **NOT STARTED** (you can try it in the demo). Sent to the warp session Dec 28, 2:15 PM, with a Helm chase screen | All of it in the game |
| Three warp drives, each with its own perk, in all five sizes | **LOOKS BUILT in the game** (PRs #1066 and #1067, not merged, live tests passed Dec 28). Drive cores, perks and all five sizes sent to the warp session Dec 28, 2:15 PM | Drive core blocks, perks, five sizes, Endeavour refits |
| Batteries save life support on a wrecked ship | **NOT STARTED** | All of it (section 14) |
| A second galaxy that only Transwarp reaches | **NOT STARTED** | All of it (section 9) |
| Science's zooming map | **NOT STARTED** (you can try it in the demo) | All of it in the game |
| Endeavours get all the sensors | **NOT STARTED** | All of it, and a power problem (section 11) |
| More power for the Endeavour, with no lost space | **NOT STARTED** | All of it (section 11) |
| A new sister ship to the Endeavour | **NOT STARTED** | All of it (section 11) |
| Breaker blocks that show if they are open or closed | **NOT STARTED** | A new picture for the open one |
| Batteries worth having | **NOT STARTED** | All of it (section 14) |
| Power and ship fixes | **NOT STARTED** | The fix list (section 14) |
| Sound design in the real game | **NOT STARTED** | All of it |

## 5. Tactical: picking what to break

**1. Tactical sees everything. BUILT.**
Shield frequency, the charge on each shield side, reactor power, power networks, every part and its health, and crew count.
*(you, Dec 25, 11:41 PM: "I want tactical all")*

**2. System keys. PARTLY.**
One press each for weapons, shields, engines, power and sensors, like Star Trek. The keys work in code. The cool lock-on show is not built.
*(you, Dec 25, 11:31 PM)*

**3. Hull areas. BUILT as keys.**
Front, middle or back, upper or lower. That makes six areas. Clicking an area on the hologram is not built.
*(Claude's plan)*

**4. Pick anything. NOT STARTED.**
One block, a box of blocks, a whole system, one power network, an area or the whole ship. "All" means all that your scans know about, and new finds join in.
*(you, Dec 25, 11:35 PM)*

**5. Only what you picked lights up. NOT STARTED.**
The rest of the ship goes dark on the hologram. Destroyed parts turn into dark cinders. Each power network gets its own color.
*(you, Dec 25, 11:35 PM)*

**6. Disable or Destroy, for each target. NOT STARTED.**

- **Disable:** your guns stop once it can't do anything.
- **Destroy:** they keep going until it is gone.
- **Whole-ship Disable hits the reactors first.** *(you, Dec 26, 7:43 PM)*
- Destroying the whole Cosco takes hours of fire. Disabling it is much faster.

*(you, Dec 25, 11:42 PM)*

**7. Focus or Spread. NOT STARTED.**

- **Focus:** every gun hits one part until it breaks, then they move to the next. Best against thick armor. This is the normal setting.
- **Spread:** the guns share out over all the parts you picked. Best against light ships.

*(Claude's plan. You asked what Spread does on Dec 26, 8:54 PM.)*

**8. The lock-on show. NOT STARTED in the game.**
The reticle flies in, snaps shut, says what it locked, and jumps to the next part when one is destroyed.
*(you asked for "cool, futuristic, tactical targeting stuff"; the steps are Claude's plan)*

**9. Scan Target. NOT STARTED.**
One key points a survey array at Tactical's own target, so it does not wait for Science.
*(Claude's plan, from your "tactical is powerful" ask)*

**10. Torpedoes steer to the part you picked. NOT STARTED.**
Today they steer to the middle of the ship.
*(Claude's plan)*

**11. Kept from the demo. DEMO ONLY.**
A slider that cuts the ship open, and a live camera that follows the part you are hitting. You said to add on "all your stuff" *(you, Dec 26, 8:50 PM)*.

## 6. Hitting and scanning big ships like the Cosco

**Why the Endeavour could not hurt the Cosco.** It circled the box around the Cosco, and that box is mostly empty space. So it was often out of beam range.

**The fix. BUILT.** It now circles the real shape of the hull.

- **Simulated fight:** 0 blocks cut before, 27 blocks and 1 part after.
- **Real Minecraft fight:** both ways cut the hull. The new way set off fewer breach alarms (1, not 5). So the real gain is not proven yet.
- Claude's first idea was to hold the aim on one spot. It was tested and it did not help, so it is out.

**Region scans. NOT STARTED.** Today a deep scan of the Cosco lists only 16 of its 41,293 parts. The plan scans one of six regions at a time, most important parts first, until every part is known. It shows how deep the scan went and how old it is.
*(you, Dec 25, 11:05 PM and 11:35 PM)*

**Big holograms. NOT STARTED.** Detailed enough to zoom in and pick one block on a million-block ship.
*(you, Dec 25, 11:05 PM)*

**ENGAGE ALL gets smarter. NOT STARTED.** It goes for weapons, then engines if they run, then power. It moves its aim when shots stop landing. It still circles.
*(Claude's plan)*

## 7. The sensors

Every sensor is a block that needs power. Each comes in five sizes: light, standard, capital, supercapital and strategic. **Bigger ones reach further and unlock something new.**

### The six space sensors

*(you, Dec 25, 11:38 PM to 11:40 PM. You asked for one separate sensor for each job.)*

**1. Warp scanner. NOT STARTED.**
Reads another ship's warp drive: how full it is, how fast it can go and where it is pointed. Bigger ones follow the trail it leaves. This is what sets up intercepts and the chase.

**2. Close-up planet scanner. PARTLY.**
For the planet you are at. It finds landing sites and hazards. Reading radiation and temperature, and showing ships in orbit, are not built.

**3. Far planet scanner. PARTLY.**
For planets far away. The two biggest sizes reach planets in other solar systems.

**4. Solar system scanner. PARTLY.**
Stars and whole systems. It works out solar flares 5 to 60 minutes early. Showing a star's heat and the heat along your route is not built.

**5. Space sensor. PARTLY.**
Asteroids, stations, wrecks and hidden anomalies. When it finds an anomaly, the whole crew aboard learns it.

**6. Long-range ship scanner. PARTLY.**
Listens for ships from 50 to 6,000 kilometers away. It only tells you something is there. You fly closer to scan it. Counting ships in other solar systems is not built.

**What all of them still miss:** no screen shows what they find. The finds are saved in a survey log, but you can't see that log on a console yet.

### The two fight sensors

*(Claude's plan)*

- **Fire-control array. BUILT.** Short range. Makes the aim about four times tighter, so you hit small ships more. Tactical runs it.
- **Structural scanner. PARTLY.** Very short range. Does deep scans up close. Its two best parts, scanning twice as many parts and seeing deeper inside, wait for region scans.

### Rules you already settled

- A ship with no warp scanner gets **no warning** that somebody is coming in. You said "Leave it" *(you, Dec 26, 5:56 PM)*.
- Sensors never see a cloaked ship, and never see through to loot or rooms from far away.

## 8. Science's job and its map

**Science runs the sensors. Tactical shoots.** *(you, Dec 25, 11:42 PM: "Science still has a job, but tactical is powerful")*

Science picks what gets scanned next, spots decoys and fakes, explores planets and systems, and watches for warps. If nobody sits at Science, Tactical still works at full power.

**The map. NOT STARTED in the game, DEMO ONLY for now.** One map that zooms out *(you, Dec 25, 11:44 PM)*. Each level opens when the ship has the sensor for it:

| Zoom level | What opens it |
|---|---|
| Your ship | Always open |
| The battle around you | Search and survey arrays |
| Nearby space | Space sensor |
| Long range | Long-range ship scanner |
| A planet | Close-up planet scanner |
| A solar system | Solar system scanner, plus the far planet scanner to pick planets in it |
| The galaxy | A supercapital or strategic solar system scanner |
| Warp, on top of any level | Warp scanner |

A locked level says which sensor to fit. A level you have shows what the next size would add.

## 9. Warp

### Warp factors. NOT STARTED.

*(you, Dec 25, 11:45 PM: warp 1 to 9, light only 1 to 3. The other four rows are Claude's picks.)*

| Coil size | Top warp |
|---|---|
| Light | 3 |
| Standard | 5 |
| Capital | 7 |
| Supercapital | 8 |
| Strategic | 9 |

Each size's top warp is as fast as that size is today. Lower warp is slower, but cheaper and cooler.

### The chase. NOT STARTED in the game, DEMO ONLY for now.

*(you, Dec 25, 11:45 PM and 11:46 PM)*

1. Your warp scanner reads them. When they jump, they leave a trail.
2. Press SLIPSTREAM. It works out if you can catch them. Your warp has to be higher than theirs, and you have to catch them before their trip ends.
3. Pick **behind, above or below**. You come out 400 meters away.
4. You ride a slipstream into their bubble.
5. Inside, both ships can fly and shoot.
6. Break their warp coils and you both drop out into normal space.

If you can't catch them, INTERCEPT takes you to where they will come out.

**You stay inside your ship the whole time.** You see it through your windows and the viewscreen. *(you, Dec 25, 11:46 PM)*

### What got added tonight. NOT STARTED in the game.

*(you, Dec 26, 5:59 PM to 7:27 PM)*

- A **group** of ships can break in together.
- The **bubble wall rips open** where they come in.
- The ship they break into **shakes**.
- **Red alert lights** come on aboard it.
- It has to look **cinematic** from three places: inside your ship, inside theirs, and from outside.
- Every ship travels in **its own bubble**.

### Three warp drives, and a ship can have all of them. NOT STARTED in the game.

*(you, Dec 26, 9:33 PM: "allow ships to have all three, make each one have a benefit", "make it really hard to get all", "Make sure it supports all five classes.")*

You gave the idea and said Transwarp could be the long-distance one. **The other perks, the downsides and the numbers are Claude's picks.**

| Drive | Best at | Its perk | The catch |
|---|---|---|---|
| **Warp** | Chasing and quick jumps | Charges in half the time. In a chase it counts as one warp number higher | Normal speed on long trips |
| **Transwarp** | Going really far | 1.5 times as fast on trips over 3 light-years, and twice as fast over 10 | Takes twice as long to charge. No perk on short hops |
| **Riptide** | Sneaking | Its trail fades in a quarter of the time. Warp scanners only see it from half as far. Half the damage from hazards on the way | Uses half again as much power and runs hotter |

- **All five sizes:** each drive comes in light, standard, capital, supercapital and strategic. The top warp for each size stays the same as in the table above.
- **You pick at the Helm** before you jump. You can't switch in the middle of a trip.
- **How a ship carries them:** the coils it has now give it Warp. Transwarp and Riptide each need one extra block, a drive core.
- **Every Endeavour gets all three,** in its own size. The five Endeavours cover all five sizes.
- **Hard to get:** in survival, a Transwarp core needs a rare material from the third ring of star systems. A Riptide core needs one from the fourth and farthest ring. That puts all three deep in the endgame. Survival crafting for ship parts isn't built yet, so this part goes into the survival plan. In creative you can just place them.
- **A second galaxy** goes in, and only Transwarp can reach it (next part).

### A second galaxy. NOT STARTED.

*(you, Dec 26, 9:36 PM: yes to adding one for Transwarp to reach. The details are Claude's picks.)*

- **Name:** Andromeda, for now. It's the real big galaxy nearest to ours.
- **Getting there:** one very long lane from Vael, the farthest system on the map today. Only Transwarp can fly it.
- **The trip:** about 10 minutes with standard Transwarp and about 5 with strategic. Bigger ships also charge longer first.
- **What's there first:** two star systems with three planets, all unmapped when you arrive. So your sensors and Science have something new to find.
- **If Transwarp breaks over there,** you can fix or replace the core and fly home. Nobody gets stuck for good.
- **The star map** gets a zoom level that shows both galaxies.

### How each warp looks

These three are in the demo's Movie, and all three go in the game. Each has its own way in and its own way out. *(you, Dec 26, 8:22 PM and 9:33 PM)*

1. **Warp:** each ship has its own bubble. A net of light strings pulls tight, then snaps.
2. **Transwarp:** one shared tunnel. Space cracks into blocks. Other ships drill into your tunnel while you fly in it.
3. **Riptide:** you dive in like water. Other ships splash in and melt into the stream. No round bubbles. *(you, Dec 27, 12:30 AM)* Light wraps tight around each ship's hull and streams off behind it like a comet *(Claude's pick)*.

**One thing still open.** The new ship engine session already made a brand new warp look for the real game, called **Boreshot**. It is a gun barrel of big dark glass blocks that fires your ship. Its notes say you approved the prototype. It is **BUILT** on its own branch, with no pull request yet. The plan and the demo don't mention it.

You haven't said what to do with it. It could become the look for plain Warp, or stay out. **Until you say, it stays out** and the three demo looks get built.

## 10. The screens and the demo page

- **What you want now:** the demo's Tactical and Science must match the real Minecraft screens "Exactly. To the code level". Then the new stuff goes on top. *(you, Dec 26, 8:50 PM)*
- **State:** the exact copies are on the demo page (Dec 26, 10:00 PM), but you want more. The redo before them was "still not it".
- **Now** *(you, Dec 27, 12:06 AM)*: "merge them so it looks like the original Minecraft, but like it's better." Keep the real screens as the base, bring back the best pieces of the older demo, make the holograms better, and show the new features: single blocks, and a system being taken out. You didn't name the old pieces. Claude's reading: the solid ship, the slider that cuts her open, the systems round the table, and the camera that follows the hit.
- **Full redesign of Voidcraft's holograms** *(you, Dec 27, 12:07 AM: "fully redesign ... and make it completely better")*. Tactical and Science get the new look on the demo first. Once you like it, every hologram in the game gets it. NOT STARTED in the game. You asked for a plan first at 12:08 AM, then said "Start it. Unpause it." at 12:09 AM. **Being built overnight.** The checklist is `hologram-redesign-inventory.md`, in this folder.
- **One hologram system for the whole game** *(you, Dec 27, 1:16 AM and 1:23 AM)*. NOT STARTED in the game. The consoles share the engine, not the look. Shared: how ships are built from blocks, lit, cut open and tapped. The Captain's console never changes *(you: "I love how the Captain's Console look")*. The transporter keeps its look. Tactical is made for finding a part and breaking it. Science is made for scanning. The Tactical upgrade goes on the demo first.
- **Easier and cooler** *(you, Dec 27, 12:09 and 12:10 AM)*: "I need it more intuitive", "It's not cool enough either", "slick animations, man. Like AAA game style." This goes for the demo and the real game screens.
- **Buttons at the top** of the demo for each piece, and the old version kept to look at *(you, Dec 27, 12:06 AM)*. The old version is up: https://claude.ai/artifact/NuAt2gThVqgYpErBQJFfzT Everything is on one page now: Tactical, Science, Warp chase, Movie and Old. https://claude.ai/artifact/F6x2iFCFzuBmdojeE4upkG
- **After that:** the game's new screens get built to match what you approve.
- **Warp chase screen:** it comes off the demo *(you, Dec 27, 2:04 AM)*. Flying it yourself moves into the Movie: pick your warp speed and your side, and if you are too slow she gets away. Done in the demo, 2:19 AM, not tried on a real phone. Shooting her warp coils is only in the old view now, so the builder should look at it there. Copy the look only: its shooting speeds and hit counts were made up for the demo, so use the real game numbers. The chase in the game itself (section 9, B10) does not change.
- **Movie:** leave it as it is. You did ask for new warp animations in it, and those are done.
- **In the Movie you can pick:** the warp type, the ships, how many break in (1 to 5) and the view.
- It has never been tested on a real phone by Claude. Your own screenshot shows it runs on yours.

## 11. The Endeavours

*(you, Dec 25, 11:44 PM: the Endeavours get all the new sensors)*

**NOT STARTED.** All five get all six space sensors, each in its own size.

| Ship | New sensor size | Top warp |
|---|---|---|
| Endeavour 1 | Standard | 3 (it has light coils) |
| Endeavour 2 | Capital | 7 |
| Endeavour 3 | Standard | 5 |
| Endeavour 4 | Supercapital | 8 |
| Endeavour 5 | Strategic | 9 |

**A problem I found while checking.** The plan says Endeavour 1 makes 4,096 watts, so the new sensors are an easy fit. The game's code caps it at **1,800 watts**, and it already uses about 1,632 with everything on. The six sensors want about 730 more. **It can't run all of them at once as planned.** Endeavour 3 likely has the same problem. The builder has to solve this before fitting them.

**All three warp drives. NOT STARTED.** *(you, Dec 26, 9:33 PM)* Every Endeavour carries Warp, Transwarp and Riptide in the size of its coils: light, capital, standard, supercapital and strategic, for Endeavour 1 to 5. That is two extra blocks each, set into the nacelles or walls so no room is lost.

**Your fix: more power. NOT STARTED.** *(you, Dec 26, 9:12 PM, and "Yes, add it now" at 9:13 PM)*

- **What you asked for:** more power, and **no less space inside**.
- **How:** swap its four reactors for capital ones, in the same four spots. Each reactor is one block, so no room is lost.
- **What it gives:** up to about 16,384 watts, up from 1,800. Endeavour 2 already runs this way. That covers all six new sensors and all the guns at once.
- You said "the endeavor". Claude reads that as Endeavour 1, the one that runs short. Endeavour 3 has the same four reactors, so it gets the same swap.

**A new sister ship. NOT STARTED.** *(you, Dec 26, 9:12 PM. At 9:14 PM you had nothing to add and said "Just build it.")*

You asked for one that is "not exactly the same", "bigger in some ways" and "just different". **Everything in this table is Claude's pick, so change any of it.** Her full design is on the [Resolution ship design](https://claude.ai/artifact/1oVXRrwGu5HrcDqY7tkwd6) page. She is only a design, not in the game.

| | Endeavour | The sister |
|---|---|---|
| Working name | Endeavour | **Resolution** |
| Job | Patrol cruiser | Explorer. It finds things first |
| Length | 48 blocks | 55. At 64 the game would refuse to land her on planets at some angles |
| Size | | 29 wide, 14 high, 3,809 blocks. The limit is 4,096 |
| Decks | One | Two, with ten rooms. The lower deck has the science lab, the airlock and mess, two cabins and a second engine room |
| Look | Nacelles level with the saucer | Same family, with a wider saucer and the nacelles hung below it |
| Reactors | Four in one plant | Eight capital ones in two plants |
| Breaker | Does nothing | One between the two plants that really splits the power. She flies with it closed |
| Sensors | Six space sensors | All eight. The three that see farthest are supercapital, the rest capital |
| Torpedo tubes | One | Two, plus a capital beam, three phasers and two point defense guns |
| Shields | 6,000 | 24,000 |
| Warp | All three drives | All three. Eight capital coils, top warp 7, and a core block each for Transwarp and Riptide |
| Air with both plants dead | | About 7 minutes, with the new batteries |
| The catch | Turns faster | Heavier, so it turns about 30% slower (estimate) |

## 12. Sound and feel

- **Real sound design in the real game,** not only visuals. NOT STARTED. *(you, Dec 26, 7:27 PM)*
- You judge the sounds by ear. No number can prove a sound is right.
- **What you taught us from the demo** *(you, Dec 26, 8:07 PM)*: not too loud, not annoying, and every sound has to make sense.
- The demo's sounds were redone after that. They are about a quarter as loud, buttons are silent, and each sound means one thing.
- **Make it cool.** *(you, Dec 26, 5:43 PM)*

## 13. How it gets built: your rules

1. **No new build agent until you say go.** *(Dec 26, 7:28 PM)*
2. **Stay inside Voidcraft's own rules.** Build on the systems that exist. Don't invent new ones that fight with them. *(Dec 25, 11:04 PM)*
3. **Everything in one big pull request,** #1064. *(Dec 26, 5:43 PM and 7:16 PM)*
4. **Build it all without stopping** for CI or testing between phases. *(Dec 26, 5:43 PM)*
5. **At the end:** a code review by subagents, fix what they find, then test it in Minecraft. *(Dec 26, 5:43 PM)*
6. **Strict TDD.** Write the failing test first, then the code. *(Dec 25, 11:46 PM)*
7. **Use Claude Code** for it. You picked Opus 5.5 for the new session. *(Dec 26, 7:13 PM)* Newer: you might use **Codex** instead, so the start prompt works for both *(Dec 27, 11:42 AM)*.

**Putting it on your server is a separate step.** It wipes the world and starts a fresh one, so you get asked first.

## 14. What is left, in order

1. You say the plan is right.
2. Join the fight sensor branch into the big pull request.
3. Fix the 10 failing tests and get the full build to finish once.
4. Finish Tactical aiming: torpedoes, the lock-on show and docs.
5. Region scans of big ships.
6. Pick many targets, Disable and Destroy.
7. Smarter ENGAGE ALL.
8. Big holograms.
9. Finish the space sensors and give them a screen.
10. Warp scanner and intercept.
11. Warp factors, the three drives and the chase, with tonight's four adds.
12. Science's map, then the second galaxy.
13. Give the Endeavour more power without losing space, then fit the Endeavours with the sensors. Build the new sister ship.
14. Batteries worth having, and the whole fix list (below).
15. Sound design through all of it.
16. Code review, fixes, then Minecraft testing.

**The breaker fix. NOT STARTED.** In the game, an open breaker looks exactly like a closed one, because both blocks use the same picture. So you can't tell which ones popped. The open one needs its own look.
*(Found on Dec 26 while making the breakers page. At 9:09 PM you said "All of it fixed" on a call. Putting this fix in the big build is Claude's reading of that.)*

### Batteries worth having. NOT STARTED.

*(you, Dec 26, 9:29 PM: "Update the master plan to account for making batteries worth it.")*

**Why they are useless today:** one standard battery holds 32 watt-ticks. The game runs 20 ticks a second and one Endeavour reactor makes 450 watts, so a full battery covers one reactor for less than a tenth of a second.

**The plan.** The numbers are Claude's starting picks and get tuned in testing.

- **Much bigger:** one battery runs as long as one same-size reactor at full power for about **5 seconds**. The Endeavour's two batteries hold enough to run the whole ship for about 5 seconds, plus a part saved for life support. If every reactor is dead, all of it goes to life support instead.
- **Three real jobs:**
  1. **Lose some of your reactors:** the ship stays up long enough to fix it or flip a breaker.
  2. **Big fights:** guns and shields can pull more than the reactors make for a few seconds.
  3. **Last reserve:** the last fifth is kept for air and life support.
- **A wrecked ship saves its air first** *(you, Dec 26, 9:33 PM: "it diverts everything to life support")*. When a ship is badly damaged and has any battery left, all the battery power goes to life support. Guns, shields and engines get none of it.
  - **When it kicks in** *(Claude's pick)*: the ship is beaten, all its reactors are gone, or it's critical and life support is losing power.
  - **How long it lasts:** one full standard battery runs one standard life support unit for about three and a half minutes.
  - **The crew knows:** an alert says it happened, and Engineering shows the time left.
  - **You can take it back:** the Captain or Engineering can turn it off, for one last shot or an escape.
  - It turns off by itself once the reactors can carry life support again.
- **Slow to fill:** about 50 seconds from empty, using only spare power. So you have to choose when to spend it.
- **You can see it:** the Engineering screen shows how full they are and how many seconds are left.
- **More batteries, more time:** a big ship with a battery room can run a cut-off section for much longer.

### The fix list. NOT STARTED.

*(you, Dec 26, 9:29 PM: "Add all fixes to the master plan.")*

| Fix | What is wrong today | What the build does |
|---|---|---|
| Batteries | They last less than half a second | The battery plan above |
| Auto breakers | Full batteries trick Auto into cutting a rescued section off again, about every 10 seconds | Auto only cuts it off if the reactors alone can carry it |
| Auto and draining batteries | Auto drops its rescue if a battery drained while it was deciding, so with big batteries it would never step in | A draining battery no longer cancels the rescue |
| The Bastion's 20 breakers | Wires go around all of them, so they do nothing | Rewire it so each one really cuts something |
| The Endeavours' breaker | Wires go around it on all five | Rewire it so it splits the ship |
| Open breaker | Looks the same as a closed one | Give it its own picture |
| Flipping a breaker | You can only ask Lumen or set a rule | Add a breaker switch to the Engineering screen |
| The Endeavour's power | Guns want 2,374 watts and it makes 1,800 | The bigger reactors in section 11 |
| The Thessaly and the Concordance | They have top shield emitters, but the game counts them as another side, so the top has no shield | Move those emitters up to where they count as the top |

**Do the Auto fix with the batteries, not after.** Bigger batteries make that bug worse.

The switch, the top shields and the two rewires are Claude's answers to "all fixes". You named the batteries yourself.

## 15. Choices that have a default

These were open in Claude's plan. You were told on December 26 that the build uses the plan's answer and you can change any of them later.

| Question | What the plan does |
|---|---|
| Do Tactical and Science get the detailed hologram of big ships? | Yes |
| Does the hologram turn when the enemy turns? | Yes, once decoys can turn too |
| Should ENGAGE ALL stop circling a ship that isn't shooting back? | No, it keeps circling |
| Who learns about a found anomaly? | The whole crew aboard |
| Can space sensors see ships on a planet's surface? | No |
| Can the far planet and solar system scanners work during warp? | Yes, maps only, never ships |
| Can a big planet scanner confirm a suspected find? | Yes |
| Can the long-range scanner count ships one or two systems away? | Yes, counts and sizes only |
| Top warp for the four bigger sizes? | 5, 7, 8 and 9 |
| Can ships fly and fight inside a shared bubble? | Yes. Tractors and transporters stay off |
| A ship with mixed coils? | It uses the lowest size it has |
| Give Endeavour 1 better coils? | No, it stays at warp 3 |

**Set aside:** a device that yanks ships out of warp. The chase took its place.

**Also settled:** your shields stay how they are. They hold their charge with the power out, and only need power to fill up. *(talked through Dec 25, 4:17 PM)*

## 16. What can't work

- Somebody floating between two stars **won't see you fly past**. Minecraft can't load the world that fast. They see it where you leave and where you come out.
- Warp is already off in Fleet Battle matches, so there is **no warp chase in a match**.
- You **can't watch parts die live**. You learn what broke by scanning again.

## 17. Other Voidcraft work, not part of this build

This is so nothing gets lost. All of it is separate from pull request #1064.

- **Your own ship engine, replacing Valkyrien Skies.** Ten phases, approved December 22. Paused until you say "resume". Phase 1 is in pull requests #1050, #1060, #1061 and #1062. Phase 2, the crash solver, is partly done.
- **World fixes** from when you saw snow in space. Weather and sky are in #1063. Water and seals, people aboard, and repair drones are on their own branches.
- **Boreshot,** the new warp look (section 9). On its own branch.
- **Heat and radiation through the real ship systems.** Draft #1056.
- **Distant ships and terrain.** Draft #1054.
- **Crash damage on the old engine.** Draft #996. It stays where it is, and its useful parts get copied to the new engine.
- **Faster engine on many cores.** A wish list is written. It waits on the engine plan.

**IDEA ONLY:** screen effects like Veil or Satin for a big-budget warp look *(talked about Dec 11)*. Nothing was started, and Boreshot does the job another way.

**Problems found in your ships** are now fixes in this build. See the fix list in section 14.

## 18. Where the sources disagree

The newest word from you always wins.

| What | Older | Newer, and what to use |
|---|---|---|
| Whole-ship Disable order | Claude's plan: guns first | **Reactors first** (you, Dec 26, 7:43 PM) |
| Pull requests | Claude's plan: one for each phase | **One big one** (you, Dec 26, 5:43 PM) |
| When to test in Minecraft | Claude's plan: every phase | **At the end** (you, Dec 26, 5:43 PM) |
| What fixes the Cosco fight | The plan's summary: hold the aim on one spot | **Circle the real hull.** The first idea was tested and failed |
| Cosco result | First report: 108 blocks and 3 parts | **27 blocks and 1 part**, after review fixes |
| Anomalies | First answer: sensors don't find them | **They do** (you, Dec 25, 11:39 PM) |
| Long-range scanner reach | First report: 12 to 120 km | **50 to 6,000 km**, in the plan and the code |
| Failing tests | First handoff note: 9 | **10**, from the last note |
| Tactical and Science look | Plan: copy the demo's design | **Copy the real game exactly, then add on** (you, Dec 26, 8:50 PM) |
| Endeavour 1's power | Plan: 4,096 watts | **1,800 watts**, from the game's code |
| Ships in one bubble | Plan: 4 at most | The Movie lets up to 5 break in. **Not settled** |
| Own bubble or shared | You: each ship has its own bubble | The chase puts them in one bubble once they break in. Transwarp and Riptide work this way by design |
| The Strake's breaker | Ship power page used to say it does nothing | **It cuts the front half,** 69 of 121 parts. The page is fixed |
| Which builder | Claude Code, Opus 5.5 (Dec 26, 7:13 PM) | **Codex or Claude Code.** The start prompt works for both (you, Dec 27, 11:42 AM) |
| Warp look | Plan: the tunnel the game has now | **All three demo looks go in** (you, Dec 26, 9:33 PM). Boreshot is still open |

## 19. What I couldn't confirm

- **Your very first targeting talk** (December 25, about 2:30 PM). I read the recap of it, not your exact words. The recap also had an idea where a light sensor sees only an outline. You had that taken out at 11:04 PM.
- **If the Cosco fix helps in real Minecraft.** The live fights didn't show it clearly.
- **If all the code works together.** The full build has never finished.
- **If Endeavour 3 has the same power problem.** It shares Endeavour 1's layout. I didn't find its number written down.
- **How long it takes to disable a ship as big as the Cosco.** In the demo's stand-in fight she lasted over 10 minutes when parts were shot one at a time, out of about 2,200. The demo now lets each hit reach nearby parts, which gets it under 2 minutes. That is a demo trick, not the mod's damage. The builder has to time it in real Minecraft.
- **If you want Boreshot kept.** I only have the branch's own notes saying you approved it.
- **If strict TDD still counts after "no stopping for testing".** I read it as yes: tests get written first, but nothing waits on CI or Minecraft. You never took TDD back.

---

# PART 2: FOR THE BUILDER

"The owner" is Robert. State is as of December 26, 2026, about 9:15 PM Central (December 27, 03:15 UTC). Check anything that may have moved before you rely on it.

## B1. Sources, and which one wins

Newest word from the owner wins. After that: the code, then this file, then the plan file, then the pull request notes.

| Source | Where |
|---|---|
| Repository | `K2-Rocket-Apps/voidcraft-prime`, base branch `develop` at `cccf5c93` |
| Plan file, revision 8, 1,663 lines | `docs/superpowers/plans/2026-12-26-targeting-scanning-and-sensors.md` on `claude/beautiful-pasteur-arb4p9` |
| Pull request | #1064, draft, open. Three handoff comments: 01:38, 01:41 and 02:19 UTC on December 27 |
| Demo | The page "Voidcraft bridge demo" (private to the owner) |
| Short plan | The Claude Doc "Voidcraft: the whole plan" |
| Agent rules | `AGENTS.md` in the repository |

The plan file still holds the full test lists for each phase. Read the matching section before you build a phase. This file changes the plan where B3 and B4 say so.

## B2. Branches

| Branch | Head | State |
|---|---|---|
| `claude/beautiful-pasteur-arb4p9` | `977dac4d` | The PR head. Plan, ADR-0095 Amendment 1, Phase 2, Phases 7 and 7b merged in |
| `claude/phase6-new-sensors-handoff` | `30f8067c` | Not merged. Fire-control array, structural scanner, ADR-0183 |
| `claude/phase7-survey-log-handoff` | `a23b5b18` | Merged into the PR at `76c0c25f`. Kept as a record |
| `claude/warp-boreshot` | `05669413` | Not in this PR and has no PR of its own. Boreshot warp look and warp crew fixes. 591 commits past `develop`, because it contains the ship engine Phase 1 branches |

Nothing is merged into `develop`. Nothing is deployed.

**Phase 6 merge.** Two files conflict. Keep both sides of each:

- `modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/adapter/fabric/computer/ConsoleTools.java`
- `modules/voidcraft-adapter-fabric/src/test/java/dev/voidcraft/adapter/fabric/bridge/TacticalButtonIdTest.java`

Button ids do not collide: Phase 2 uses Tactical 1 to 15 and Science 122 and 123. Phase 6 uses Tactical 52 to 54.

**Boreshot merge.** A dry run of merging it into the PR branch conflicts in two docs only: `docs/decisions/0171-warp-drive-state-machine-transit-and-hazards.md` and `docs/lumen.md`. That says nothing about whether the result compiles.

## B3. The owner's rules for this build

1. Start nothing until the owner says go.
2. Everything goes on PR #1064. One big PR. This replaces "one issue and one pull request" for each phase.
3. Do not stop between phases for CI or live testing.
4. At the end: an independent code review by subagents, fix what they find, then live Minecraft testing.
5. Strict TDD: a failing test first (red), then the code (green), committed in pairs. The owner never took this back. They did say to skip fixing tests during the old session's handoff only.
6. Plan around how Voidcraft works. No new systems that disagree with existing ones.
7. Whole-ship DISABLE hits reactors first.
8. A ship without a warp scanner gets no warning before a break-in.
9. Nobody leaves their own ship's view during a chase.
10. Sound is designed and heard in the real game. The owner judges it by ear.
11. All three warp looks from the demo go in. Do not merge Boreshot unless the owner says so. Do not pick the final Tactical and Science look for the owner. Where a phase needs one, say so and stop.
12. Deploying to the server wipes its world. Ask the owner first, every time.
13. Every new console action is also a Lumen tool, through `ConsoleActionTool` (`AGENTS.md`, owner's rule of 2026-11-28).

## B4. Corrections to the plan file

Fold these in before building.

| Plan section | Change | Why |
|---|---|---|
| 3.3 and Summary item 1 | Holding the aim in the target's frame is **refuted**. Its code is not merged. Anything built on it (3.8.2 FOCUS, 5.1, 5.3, the kept crater points in 3.6 and 7.2) must be measured again first | Plan section 0 |
| 3.8.5 | Whole-ship DISABLE order starts with **reactors**. The owner did not reorder the rest. Keeping the plan's order after that gives: reactors, weapons, the rest of the power networks, engines. The owner's answer was about Disable. The order for DESTROY SHIP was not discussed | Owner, Dec 26, 7:43 PM |
| 8.15 | Add: group break-ins, the bubble wall ripping, the invaded ship shaking, red alert lights, cinematic from three viewpoints | Owner, Dec 26, 7:26 PM |
| 8.15.4 and 8.15.5 | They describe the ADR-0171 Amendment 6 tunnel. Boreshot deletes `WarpTunnel`, `WarpHud` and `WarpPalette`. Rewrite for three drives, each with its own look (B10) | `claude/warp-boreshot`, ADR-0171 Amendment 8 |
| 8.15.6 and rows R11 to R15 | Amendments 7 to 10 of ADR-0171 are taken on `claude/warp-boreshot`. Start at 11 if that branch lands | Same |
| 8.16 | "Voidcraft copies the demo's design" is now: the demo copies the real screens to the code level, the new features go on top, and the owner approves the result | Owner, Dec 26, 8:50 PM |
| 8.17 | Endeavour 1's usable power is **1,800 W**, not 4,096 W. See B12 | `EndeavourHull.java` line 222 |
| 10 and 10.4 | One PR. Live checks and the independent review at the end | Owner, Dec 26, 5:43 PM |
| 13.3 | The count of new Lumen tools is wrong. See B5 | PR notes and code |
| 13.6 | Add real sound design across every new presentation | Owner, Dec 26, 7:27 PM |

## B5. First job: get the branch green

Never run on this branch: a full `./gradlew build` to the end, `checkArchitectureBytecode`, `verifySelectedPins`, any live smoke, and `capitalScenarioTest` since the Amendment 1 fixes. Passing: `checkFormat` and `checkArchitectureSources`.

**The 10 failing tests:**

| Test | Cause | Fix |
|---|---|---|
| `CascadeEngagementTest`, `CascadeEngagementAuthorityTest`, `CascadeEngagementBudgetTest`, `CascadeEngagementDisclosureTest` | No handler for `voidcraft:sensor.mark_subsystem` | Register `ScienceMarkHandler` in the `CascadeCombat` harness. The first PR note says Phase 6's `FireControlModeHandler` needs the same. ADR-0183 on the Phase 6 branch says it does not. Run it and see |
| `TacticalConsolePresentationTest` (3 cases) | Expects `NOT_ENTITLED`. R1 now gives `NEEDS_SCAN` or `NO_DATA` | Update the tests to R1 |
| `ObfuscationInventoryTest` | Inventory is stale | `./gradlew writeObfuscationInventory`, then review the diff |
| `TacticalBandwidthBudgetTest` | A settled Tactical seat costs 10,237 B/s, over ADR-0003's ceiling | A design decision. Narrow what Tactical is sent, or amend ADR-0003 on purpose in Phase 2's ADR. Do not just raise the number |
| `LumenCatalogBoundsTest` | 74 tools use 32,448 characters. The bound is 32,000 | Shorten the `weapons_designate` description in `ConsoleTools.java`. Do not raise the cap |

The four Cascade tests are in `modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/cascade/`.

**ADR number clashes, not noted on the PR:**

- `0182` is reserved for Phase 2, but `fix/643-progressive-crushing` already has `0182-destructive-contact-ownership.md`.
- `0183` is used by the Phase 6 branch, but `0183-voidcraft-owns-its-ship-engine.md` is in PRs #1050, #1060 and #1061.
- `0184` (space scanning) looks free.
- Pick new free numbers for Phase 2's and Phase 6's ADRs. Code comments already name ADR-0182, for example in `TargetAimStrip.java` and `TacticalAimButtons.java`.

**Rough edges:**

- `verification/duel/capture.sh`: the camera ends up looking at grass. Fix the `DuelTour` framing before showing evidence to the owner.
- `scripts/render-component-class-textures.py` also rewrites some `beam_mount` and `phaser_array` files. Revert those with `git checkout`.
- Never `git add -A`. `.claude/worktrees/` must stay untracked.
- The duel harness installs `DuelTour.java` and a line in `VoidcraftClientBootstrap.java` for a run, then removes them.
- Phase 7's own tests have not run since its last commit moved the class tables into the model.
- Neither the Phase 6 nor the Phase 7 track has had an independent review.

## B6. Phases and their state

| Phase | What | State | Depends on |
|---|---|---|---|
| 0 | Measure the Cosco problem | **BUILT** | none |
| 1 | Replaced: ORBIT stands off the disclosed silhouette | **BUILT**, ADR-0095 Amendment 1 | 0 |
| 2 | `AimSpec`, Tactical sees everything, system targeting | **PARTLY** | 1 |
| 3 | Regional analysis, power networks, the map channel, SCAN page | **NOT STARTED** | 2 |
| 3b | Target sets, FOCUS and SPREAD, DISABLE and DESTROY | **NOT STARTED** | 3 |
| 4 | ENGAGE ALL aims at what ends the fight | **NOT STARTED** | 3 |
| 5 | Capital holograms | **NOT STARTED** | 3 |
| 6 | Fire-control array, structural scanner | **PARTLY**, own branch | 3 for the scanner's extras |
| 7 | Survey log | **PARTLY** (no console page) | none |
| 7b | Four survey instruments and the long-range array | **PARTLY** | 7 |
| 7c | Warp scanner, wakes, INTERCEPT, PLAN layer | **NOT STARTED** | 7b |
| 7d | Warp factors, SLIPSTREAM, shared bubble | **NOT STARTED** | 7c |
| 7e | Science's map | **NOT STARTED** | 7b, 7c and an approved design |
| 7f | Endeavours fitted | **NOT STARTED** | 7b, 7c and the power fix in B12 |

**The next step in order:** merge Phase 6, clear B5, write Phase 2's ADR, finish Phase 2 (guided rounds, docs), then Phase 3.

## B7. Phases 0 to 2: targeting

### Built

- **ORBIT fix.** Switch: `-Dvoidcraft.helm.silhouetteStandoff=off`. Files: `SilhouetteOutlines`, `HullOutline`, `SilhouetteStandoffSwitch`.
  - In process: off 0 blocks and 0 components, on 27 blocks and 1 component.
  - Live, 40 frames each, 12 of 12 checks both ways: off 2,746 volleys, 686 salvo presses, 5 HULL_BREACH alerts. On 2,881 volleys, 720 presses, 1 HULL_BREACH alert.
- **`AimSpec`** (sealed): `Centre`, `Area`, `Subsystem`, `SystemClass`, `ScienceMark`. Kinds 0 to 4. Strict `decode` and `fromLegacy`.
- **R1 and R2** in `FieldDisclosure.admits(grants)`.
- **Budgets:** `DEEP_CONTACT_BYTES` 1,600 to 1,968. PATROL refresh 8 s to 9 s.
- **`SeatAim`** lays each mount on the area face, the nearest entry of the chosen system, or the part's cell.
- **Wire:** `TargetSelectionPayload(long, AimSpec)`, `SubsystemMarkPayload`, `SENSOR_MARK_SUBSYSTEM`, `ScienceMarkHandler`. `ScienceProjectionCodec` is version 4 and refuses version 3.
- **`TargetSolutionService.toldParts`**: the seat's own analysis, in index order.
- **UI:** `TargetAimStrip` with keys CTR, WPN, SHD, ENG, PWR, SNS, MARK, six area keys, and PART back and next. Science has MARK FOR TACTICAL and CLEAR MARK. The lit key is the aim the server solved.
- **Lumen:** `weapons_designate` gained `aim`. New tool `sensors_mark`.
- A retired ship's marks are cleared.

### Left in Phase 2

1. The failing tests (B5).
2. **Guided rounds (3.5).** Carry the aim's target-local point on the round and steer to it through the target's believed pose. `ProjectileSystem.believedGuidancePoint` gives the centre today. `TargetRef` carries only a `ShipKey`, so thread the aim onto `LauncherSystem.requestLaunch`.
3. **Phase 2's ADR:** R1, R2, the budget change, codec version 4, the bandwidth decision.
4. **Docs:** `docs/tactical-console.md`, `docs/lumen.md`, `docs/dev-commands.md`, an `AGENTS.md` pointer.
5. The stale javadoc on `TargetSolutionServiceTest.aComponentSharingAMountsCellIsNamedByTheFieldThatCarriedIt`.
6. **`MOUNT` and `WEAKNESS` aims** from plan 3.1 are not separate kinds in the built `AimSpec`. Parts are reached by index. There is no WEAK PT key.
7. **`TargetSystem.POWER`** covers every `SubsystemClass.POWER` node, so today it can lay on conduit. The plan says never conduit. It needs `POWER_PLANT` and `POWER_STORAGE` from Phase 3.
8. **SCAN TARGET** (R3): one survey array to FOCUSED on Tactical's target, given back when the lock ends. No code.
9. **The targeting computer UI (3.6):**
   - Health band on each system key. A dim key says why: `NOT SCANNED`, `NONE FOUND IN SCANNED AREA`.
   - Lock-on sequence: `TARGETING SHIELD GENERATORS · 3 LOCATED · 1 BEARING`, then `LOCKED: SHIELD GENERATOR, PORT MIDSHIPS`, then `NEXT SHIELD GENERATOR`.
   - Status column: entries located, how many disabled, analysis age, and the shield face the next shot crosses with its charge.
   - `ENGINES OFFLINE` when a class is all disabled. `TARGET DISABLED` on `MISSION_KILLED`.
   - Click a region on the hologram. `[` and `]` step. Number keys 6 to 0 press the five system keys.
   - The laid point drawn on the hologram with a hit count. An aim tick on the viewscreen reticle (`HoloTargetReticle`).
   - Weapons page: each card says what it is laid on.
   - The same system keys on the command seat and the Halcyon. The canopy outlines the chosen system.
10. The automatic `AREA` aim for big hulls (3.3) belonged to the refuted idea. Do not build it without measuring.

## B8. Phases 3 to 5: big ships, target sets, automation

### Phase 3: regional analysis (4, 3.8.3, 3.8.4)

- **Regions:** six. Thirds of the length, each upper and lower. This is ADR-0155's `LIFE_SIGN_REGIONS` split.
- A big hull resolves one region at a time: the face the survey array sees most squarely. Small hulls keep the whole-hull analysis. Threshold: larger than three times the firing ship's own box on its longest side (3.3's tuned default).
- **`voidcraft:sensor.set_scan_focus`** (SENSORS, desired state) asks for a region.
- **Order:** weapons and launchers, shield emitters, generators and storage, propulsion, sensors, EWAR, point defense, life support, doors, conduit last. Ties go by component key.
- **New `SubsystemClass` values, appended:** `POWER_PLANT`, `POWER_STORAGE`. Conduit stays `POWER`. Classified through `SubsystemCatalog`.
- **`SubsystemSurveyIndex`** for each ship, kept from component commit events. At most 64 reads a sweep (`DEFAULT_SCAN_LIMIT`). Cosco: about 5,400 entries that are not conduit, and 35,795 conduit cells. 41,293 in all.
- **Cap:** 65,536 entries for each observer over all targets. The oldest target goes first, and it is logged.
- **Channel `voidcraft:subsystem_map`:** existence row `SUBSYSTEM_MAP` (DEEP, SENSORS and WEAPONS). Small changes at most 2 KiB, one a second. Big maps in 16 KiB chunks, one a tick for each player. Never in a tick that sent that observer a Science report.
- **Power networks:** entries under `POWER_TOPOLOGY`, read from the last published graph: an opaque network index, generators, storage, breakers and conduit. Pieces of a cut network keep its index.
- **Depth shown:** `BOW LOWER: 312 OF ~312 COMPONENTS RESOLVED · 2 MIN AGO`. Never a live count.
- **SCAN page** on Science: six regions shaded by age (fresh, ageing, stale, never), the FOCUS key, part rows with MARK FOR TACTICAL.
- **Then finish the structural scanner:** twice the entries, and ADR-0155's interior depths (6, 10 or 16 blocks) by the scanner's own class.
- **Inspector:** `/voidcraftdev inspect scan <ship> <contact>`.

### Phase 3b: target sets (3.8)

- **Command:** `voidcraft:targeting.set_target_set` (WEAPONS, desired state). It replaces the whole set. One bad entry refuses the whole set with `SUBSYSTEM_UNAVAILABLE`.
- **Limits:** 64 hand-picked entries plus 4 rules (classes, networks or areas) for each designation.
- "All" is a rule, read again on every press against the newest analysis.
- Finished means the latest scan of every region that held an entry reads it destroyed: `THRUSTERS: 41 DESTROYED · 12 ALIVE · 30 NOT RESCANNED SINCE FIRING`.
- **FOCUS** is the default: one entry until it reads destroyed, or ten volleys in a row cut nothing. **SPREAD** shares guns over every entry in view.
- A gun that bears on nothing in the set does not fire at that ship. It stays free for tracked ships.
- At most 8 candidate points a press, inside ADR-0093's 96 traces.
- **Network order:** generators, storage, then conduit nearest first.
- **Stop points:**

| Target | DISABLE | DESTROY |
|---|---|---|
| One part | Destroyed or below working health (`minimumHealthPermille`) | Its block is gone |
| A system | Every known one is out of action | Every known block is gone |
| A network | No working generator or storage | Every cell gone, conduit too |
| Whole ship | No working weapons, engines or power | The hull no longer exists |

- **DISABLE SHIP and DESTROY SHIP** are PURSUE & DESTROY orders. They go past `MISSION_KILLED` (R4). ENGAGE ALL and plain PURSUE still stop there. End states: `TARGET DISABLED`, `TARGET DESTROYED: HULL GONE`, `TARGET LOST` (after `PURSUIT_LOST_TICKS`). DESTROY SHIP asks for a second press.
- After the systems, DESTROY SHIP goes round the hull areas one region at a time.
- **Dev command:** `/voidcraftdev engage <ship> on disable-<id>|destroy-<id>`. **Inspector:** `inspect targetset <ship>`.
- **Look:** the shell dims. Each known part is a block at its own cell. Filter keys THRUSTERS, SHIELDS, POWER, WEAPONS, SENSORS, ALL. Destroyed parts are dark cinders. Parts not rescanned since firing flicker. Networks are colored lines with bright generator nodes. Click adds or removes, drag boxes, ALL, CLEAR.
- **Never** fire on allies, ships outside the match, or protected ships.

### Phase 4: ENGAGE ALL (5)

- Aim order: `SYSTEM(WEAPONS)` when the target is hostile or holds a guiding lock on her, `SYSTEM(PROPULSION)` when it runs, `SYSTEM(POWER)`, else `AREA`.
- It works from its own Tactical seat.
- Ten volleys that cut nothing move the aim to the next region on that face, and it says so.
- It turns to put an unscanned target in the survey array's cone, then goes back to its weapon aspect.
- PURSUE uses the pressing seat's own aim if it has one. Return fire stays simple.
- Circling stays (Q4 default). Phase 0 has numbers for both ways, in plan section 0.
- Console line: `ENGAGE ALL: engaging at 230 m · aim WEAPONS (port) · 2 done`.

### Hologram redesign (owner, December 27, 12:07 AM)

**NOT STARTED.** Don't begin until the owner approves the demo's look.

- The owner: "looks like the original Minecraft, but like it's better", then "fully redesign ... Voidcraft's holograms and make it completely better."
- Copy the approved demo ("Voidcraft bridge demo") and the look rules kept with its files.
- The shared look is one class, `HoloChrome`, mostly used through `ConsoleChrome` (`docs/holographic-consoles.md`), so change it there and every console follows: Helm, Tactical, Science, Engineering, Damage Control, the Captain's display, the viewscreen, hangar, turbolift, scenario picker. That "every console" is meant is Claude's reading of "Voidcraft's holograms".
- Ship holograms: `HologramRenderer`, `HologramLook`, `HologramShaders` and the `hologram_edge`, `hologram_hull`, `hologram_overlay` shaders. Keep Phase 5's frame time and memory targets.
- **One engine (owner, December 27, 1:23 AM).** Build on the Master Systems Display's: `ShipHologram`, `HologramRenderer`, `HologramLook`, `ShipSchematicView` (ADR-0084). The Captain's console, the seat (`SeatShipHologram`) and the transporter (`TransporterHologramView`) already use it. Tactical's own ship is a coarse sample of it (`OwnShipHull`); the Target page (`HoloTargetPage`) draws the contact's disclosed shell another way. Move those over.
- **Hard limits:** the Captain's console must look the same after as before, so hold it to captures. Each console keeps its own look and job. An enemy shows only what the server has disclosed (ADR-0134, ADR-0154), never her full blocks.
- Keep reduced motion, reduced flash and colour-safe cues.
- Redo the snapshot tests and captures that hold the old look.

### Phase 5: capital holograms (7)

- Tactical, Science and the Battlespace use the transporter's appearance shell for capital contacts, with five coarse materials: hull, armor, glass, light, engine (Q2 default yes).
- Same budget: 16 sections a tick, 8 hulls. Channel `voidcraft:hull_appearance`.
- Turns with the target at DEEP while the lock is `LOCKED`, only after issue #507's decoy orientation work (Q3).
- Zoom, orbit, and a double click on a region sets the `AREA` aim. LOD 0, 1 and 2.
- Targets: 2.0 ms p95 frame time in the focused view, a 96 MiB mesh cache. Measure them.
- Inside rooms are drawn only where ADR-0155 disclosed them.

## B9. The eight sensors

### Shared rules

Found through the sensor capability. NORMAL power band. Blind when damaged, unpowered, destroyed or too hot. Jamming, decoys and cloaks apply. Class health is 60, 100, 250, 600 and 1,500. Supercapital costs 4 times the power and twice the heat. Strategic costs 10 times the power and 3 times the heat.

### Class tables

| Sensor and block | Light | Standard | Capital | Supercapital | Strategic | Standard draw |
|---|---|---|---|---|---|---|
| Warp scanner `sensor/warp_scanner` | 5 km | 10 km | 15 km | 30 km | 60 km | 120 W |
| Close-up planet `sensor/planet_scanner` | 100 km | 200 km | 400 km | 800 km | 1,600 km | 80 W |
| Far planet `sensor/deep_planet_scanner` | 1,000 km | 3,000 km | own system | + 1 lane | + 2 lanes | 150 W |
| Solar system `sensor/stellar_scanner`, flare warning | 5 min | 10 min | 15 min | 30 min | 60 min | 100 W |
| Space sensor `sensor/space_sensor`, objects | 5 km | 10 km | 20 km | 50 km | 100 km | 80 W |
| Space sensor, anomalies | 500 m | 1 km | 2 km | 5 km | 10 km | |
| Long range `sensor/long_range_array` | 50 km | 200 km | 1,000 km | 3,000 km | 6,000 km | 200 W |

All six at standard draw 730 W.

**What each class adds:**

| Sensor | Light | Standard | Capital | Supercapital | Strategic |
|---|---|---|---|---|---|
| Warp scanner | "WARP FIELD CHARGING" | How full, and the spin-up | Coil class and count, and the lane | Wakes kept 15 min, "ARRIVED FROM" | Wakes kept 30 min, exact transit time |
| Close-up planet | Radiation belt, temperature | Every chart site, known hazards, its shadow | Suspected (`partial`) features resolved | Ships in orbit and their tracks, re-entry heating | Ships on the surface, only if Q9 becomes yes |
| Far planet | Near bodies of its own system | More of its own system | Its whole system | Systems one lane out | Two lanes out |
| Solar system | Star profile | Heat and dose along the route | Its whole system: security, faction, lanes | Systems one lane out, suspected lane hazards | Two lanes out |
| Space sensor | Kind, rough position | Exact position, size | Power or life signs on stations and derelicts | Anomaly kind and strength | Anomaly exact edge |
| Long range | Contacts at BASIC | The same | The same | Ship counts one lane out | Two lanes out |

`hidden` chart features are never shown by any class.

### State in code

**BUILT on the PR branch:** `SurveyInstrumentClasses` and `SurveyInstrumentTypes` (tables above, except the warp scanner), 25 blocks with assets (`scripts/render-sensor-blocks.py`), `SpaceSurveyLog`, `SpaceSurveyPass`, `SpaceSurveyService`, `FlareForecast`, `InstrumentReach`, `ChartLevel.RESOLVED`, `BlindSensorWorldView`, `CorridorBlindness`, `SensorsConfig`, `/voidcraftdev inspect survey <ship>`, Lumen `survey_log`, ADR-0184.

- Log caps: 512 rows a ship, 131,072 in all. The pass runs every 20 ticks, at most 64 ships and 64 nearest objects a ship.
- Saved in `<world>/voidcraft/navigation/space-survey.dat` (`VCSL`, schema 1).
- Built with the plan's defaults for Q5 (whole crew learns an anomaly) and Q14 (capital and up resolve `partial`).

**Not built, or a gap in what is built:**

- The warp scanner. No block, no type, no `WARP_FIELD` field, no warp-field emission term.
- Any console page or hologram for the survey log or the flare forecast. The plan wants a SURVEY tab with SET AS NAV TARGET.
- **R9:** ship counts one or two lanes out. `sensors.cross_system` is read and nothing uses it.
- **R10:** surveying the destination during warp.
- Ships in orbit for the supercapital close-up scanner.
- `BODY_ENVIRONMENT`, `STAR_PROFILE` and `ROUTE_EXPOSURE` are listed in the class table, and I found no other code that reads them.
- A light close-up planet scanner surveys bodies as a standard one does. `SurveyInstrumentTypes.reachOf` never checks `BODY_SURVEY`. The plan gives light only the belt and temperature.
- The plan lists vessels not bound to a ship as space sensor targets. ADR-0184 D2 says vessels are never read there.
- Lumen's `survey_log` shows something no console shows, which bends the Lumen rule. Adding the console page fixes it.

**Fight sensors, on the Phase 6 branch:**

| Sensor | Range | Arc | Best tier | Revisit | Draw | State |
|---|---|---|---|---|---|---|
| Fire-control array `sensor/fire_control_array` | 800 m | 20° | BETTER | 4 ticks | 90 W | **BUILT.** Position estimate narrowed to 250 permille |
| Structural scanner `sensor/structural_scanner` | 400 m | 30° | DEEP | 40 ticks | 400 W | **PARTLY.** Waits on Phase 3 |

- `voidcraft:sensor.set_fire_control_mode` (WEAPONS), handled by `FireControlModeHandler`. Tactical keys 52 PASSIVE, 53 ACTIVE, 54 FOCUSED. Lumen tool `fire_control_mode`. `/voidcraftdev inspect sensors <ship>`.
- The classic console and the command seat have no fire-control keys.
- No live client run has been made of either.

**Existing arrays, for comparison:** search 720, 1,200, 1,800, 3,600 and 7,200 m. Survey 1,920 (no deep scan), 3,200, 4,800, 9,600 and 19,200 m.

## B10. Warp scanner, factors and the chase

### Phase 7c: reading and intercepting (8.5, 8.12)

- **Knowledge field `WARP_FIELD`**, and a charging field as a loud new emission term.
- **Wake marker:** `WENT TO WARP · ALIGNED: BARNARD'S STAR · ETA ~1 MIN 40`.
- **INTERCEPT:** works out where, when, and whether you get there first: `YOU ARRIVE 35 S BEFORE HER`. GO THERE confirms the route and arms the drive. Engineering still confirms if crewed.
- PURSUE and ENGAGE ALL can follow through warp with the same keys from the Helm server seat.
- Never tell anyone the target's route or orders.
- **PLAN layer** on the star map for every officer: long-range contacts, wakes, scanned planets and systems, flare forecast, route exposure, survey log. Each says which sensor saw it and how old it is.
- Lumen: `sensors_long_range`, and `intercept` on the navigation tool.

### Phase 7d: warp factors (8.15.1)

| Factor | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 |
|---|---|---|---|---|---|---|---|---|---|
| Speed | 0.3x | 0.5x | 0.7x | 0.85x | 1.0x | 1.2x | 1.4x | 1.7x | 2.0x |

- Tops: light 3 (the owner's), standard 5, capital 7, supercapital 8, strategic 9 (Q16 defaults). Each top equals today's `WarpCoilRatings` speed: 0.7, 1.0, 1.4, 1.7 and 2.0. 1.0x is a light-year in 30 s.
- Sustain watts and coil heat scale with (factor speed ÷ class top speed) squared.
- Mixed coils: the top factor of the lowest working class (Q18).
- **`warp.set_factor`** under the Helm lease, before ENGAGE or in transit. Journaled.
- `docs/warp.md` has a stale table with three classes.

### Phase 7d: slipstream and the shared bubble (8.15.2 to 8.15.6)

- **Read:** capital warp scanner or better gives the lane and coil class. The wake lasts 15 or 30 minutes at supercapital and strategic.
- **Solve:** `HER WARP 5 · YOURS 7 · CATCH IN 18 S, 62% DOWN THE LANE`. Your factor must be higher, and the catch must come before arrival. Checked again every second. If they speed up to match you, the catch fails and you go on to their arrival point.
- **Slots:** BEHIND, ABOVE or BELOW, 400 m off the hull.
- **Join:** `beginFencedMove` into the target's subspace slot.
- **Inside:** flight, sensors and weapons on between ships in the bubble. Tractors and transporters off (Q17 default). Bubble edge 1,500 m. Past it you drop out at that lane point.
- **Endings:**
  - They arrive: everyone comes out together.
  - They abort: both drop out.
  - Their coils die: both drop out.
  - You abort: you drop out alone.
- Hazards belong to the bubble's owner.
- **Caps:** at most four ships in a shared bubble. The existing 32 players and 64 entities cover the whole bubble.
- **Warnings:** on the breach, the target's crew hear `WARP BUBBLE BREACHED · VESSEL IN SLIPSTREAM`. Only with a warp scanner do they see `VESSEL CLOSING IN SLIPSTREAM · CONTACT 14 S` first.
- **Recovery:** a shared bubble is recovered as one. No ship lost or doubled after a crash at any stage. Prove it with a fault matrix that kills the server at every stage of a chase.
- `warp.dat` gains a schema version. Old files read as the class's top factor and no shared bubble.
- **Inspector and dev commands:** `inspect warp` gains lines, `/voidcraftdev warp <ship> factor <n>`, `/voidcraftdev warp <ship> slipstream <target>`.
- **From tonight:** group break-in, wall rip, the invaded ship shaking, red alert lights, three cinematic viewpoints. Honor reduced motion and reduced flash.

**Group size is not settled.** The plan caps a bubble at four ships. The demo's Movie lets up to five break in, plus the target.

### Phase 7d: three drives (owner, December 26, 9:33 PM)

The owner's words: "I want Endeavor to have all, allow ships to have all three, make each one have a benefit. Maybe Transwarp is better at longer space travel, like I don't know, against galaxies", "make it really hard to get all", "Make sure it supports all five classes." Everything below is Claude's design and is not built.

- **`WarpDriveKind`:** `WARP`, `TRANSWARP`, `MIX`. Intact coils alone give `WARP`. Two new component families, `warp/transwarp_core` and `warp/mix_core`, unlock the others. Each is in all five `ComponentGrade` classes.
- **Top factor** of a cored drive: the lower of the coils' class and the best working core's class. A destroyed or unpowered core takes that drive away, not the others.
- **Starting numbers,** applied in `WarpDriveModel` so the star map's ETA and energy stay right:

| | WARP | TRANSWARP | MIX |
|---|---|---|---|
| Field charge time | x0.5 | x2 | x1 |
| Transit speed | x1 | x1 to 3 ly, x1.5 over 3 ly, x2 over 10 ly | x1 |
| Coil heat while charging | x1 | x0.5 | x1 |
| Sustain watts and coil heat in transit | x1 | x1 | x1.5 |
| Factor when solving a slipstream catch | +1, never past 9 | +0 | +0 |
| Wake life | x1 | x1 | x0.25 |
| Range at which a warp scanner reads it | x1 | x1 | x0.5 |
| Lane hazard strength | x1 | x1 | x0.5 |

- Transit speed is by lane length, so a RESUME after a drop-out keeps the original lane's speed. Otherwise a ship loses the perk by stopping.
- **Why Transwarp charges cooler:** at rated draw a coil gains 1,500 heat a tick and sheds 1,000, out of 1,000,000. It overheats after about 100 seconds of charging. Doubling the charge time on a long lane or a heavy hull passes that. At half heat it never does.
- **`warp.set_drive`** under the Helm lease, before ARM. Refused from ARM until the ship is out of warp. Journal the kind. An old `warp.dat` reads as `WARP`.
- Show the drive on the warp panel, star map ETA, Lumen (`inspect warp`) and in a capital warp scanner's reading.
- Emergency warp uses the chosen drive.
- **Endeavours:** add one Transwarp and one Riptide core each, through `EndeavourRefit`, in the class of that ship's coils: light, capital, standard, supercapital, strategic. Interior air cells must not change. Watch the 4,096-block and column limits.
- **Other ships with coils** keep plain Warp unless the owner says more. The sister ship gets all three.
- **Getting them in survival:** coils have no recipe today, and `docs/design/survival-progression-resources-and-worlds.md` is a plan, not code. Add to that plan: every Transwarp core needs Nyxium (Ring 3), every Riptide core needs Riftheart (Ring 4), plus that class's normal parts. No recipe work in this PR.
- **Second galaxy:** see the next part.
- **Tests first:** each drive in all five classes; losing a core mid-charge and mid-transit; a Warp ship catching an equal-class Transwarp ship; crash recovery with each kind; an old save.
- **Balance:** compare trip times on all five lanes for each drive, so none of the three is always best.

### The second galaxy (owner, December 26, 9:36 PM)

He was asked if a second galaxy should be added for Transwarp to reach and said "Yeah, add like a yeah." The rest is Claude's design. Do it last in Phase 7, after the three drives and Science's map, so it can't hold them up.

- **Chart:** the model already allows more than one `GALAXY` root (`Destination`, `DestinationTier`), but `charts.json` only has `voidcraft:milky_way`. Add `voidcraft:andromeda`, one region, two systems and three bodies, all uncharted. Every system and body id must also be in the celestial registry, or the chart is refused at load. Reuse the procedural planets.
- **Check first** that nothing assumes one galaxy: the star map, breadcrumb, `default_region`, survey range, `GalaxyBackdrop`, Lumen.
- **Lane:** Vael to Andromeda with a new lane field, `requires_drive: TRANSWARP`. The planner refuses it for any ship without a working Transwarp core and says why. Bump the chart schema only if an old reader would misread the field.
- **Length:** lane length comes from the system centres. Aim for 40 light-years of transit, not the real distance: 40 x 30 s / 2 = 600 s at standard, about 430 s at capital and 300 s at strategic.
- **Charge** would be (6 + 3 x 40) x 2 = 252 s before the mass factor. Tune it in play.
- **Slipstream and scanners** work on this lane like any other.
- **Coming home:** the same rule applies both ways. Test a ship whose core dies on the far side: a repaired or replaced core must get it back.
- **Tests first:** the chart loads with no refusals; Warp and Riptide are refused; Transwarp arrives; a server crash mid-lane recovers; old saves load.

### Boreshot, which the plan does not know about

On `claude/warp-boreshot`, ADR-0171 Amendments 7 to 10:

- **Inside:** a full-screen pass (`warp_sky`), light into the rooms (`warp_room`), driven by `WarpConductor`. Fixed to the ship by `BoreView`.
- **Outside:** a cage of 1,792 glass blocks, a square door, and the ship fired through it (`WarpOutsideConductor`, `WarpOnlookers`). `voidcraft:warp_event` is version 2. `voidcraft:warp_state` is version 3.
- **Who is aboard:** `WarpCrew` and `WarpAudience`. Whoever steps off stops seeing the warp at once.
- **Switches:** `-Dvoidcraft.warp.tunnel=off`, `-Dvoidcraft.warp.visuals=off`, `-Dvoidcraft.warp.sky=plain`.
- **Its own open question for the owner:** a charging ship's exact place is sent to everyone within 16 km, whatever their sensors hold. That affects how much a warp scanner is worth.
- Nobody has measured it on a graphics card.

Phase 7d changes the same files. Settle whether Boreshot lands first.

- **Helm warp chase on the demo** *(you, Dec 28, 2:19 PM: "a way to select ship at warp and enter, I wanna see gui effect animation and helm ui")*: accepted. Helm's CHASE tab (key 5 on the demo, `Chase.java`, `ChaseFx.java`): pick a ship charging or in warp on the Helm map, see her wake from the warp scanner, the catch math (HER WARP 5, YOURS 6, CATCH IN 2 MIN 8 S, 75% DOWN THE LANE, or YOU CAN'T CATCH HER: INTERCEPT), set your warp factor and drive (Warp, Transwarp, Riptide), press SLIPSTREAM, pick BEHIND, ABOVE or BELOW, then BREAK IN. The Helm screen plays the ride in her wake and the bubble breach (wall rip, her shaking, red alert), or SHE GOT AWAY. You stay in your own ship's view. The Movie stays as it is. Drive work and the real chase stay with the warp session; the demo tab is the Helm UI to copy.

- **Power split moves to Engineering** *(you, Dec 28, 4:04-4:05 PM: "put it in engineering ... make it an engineering style", then "no remove it from helm")*: accepted. The twelve pips for engines, shields and weapons (2 to 8 each, factor pips over four, BALANCE) leave Helm and live only in Engineering's SPLIT tab, in Engineering's own style: three conduits in the system colours with 8 tappable cells each, the watts each system gets, and those blocks glowing brighter or dimmer in the power hologram. Helm keeps its readings.
- **Pick one reactor, see only its power** *(you, Dec 28, 4:04 PM)*: accepted. In Engineering, nothing is picked by default and every network shows. Pick one reactor and only that reactor, the lines it carries and the blocks it powers light up, the rest dims (Tactical's block colours kept). Same for picking a network. SHOW ALL goes back. Demo rule for which blocks a reactor powers when several share a network: each reactor takes a share sized by its rating, nearest blocks along working wires first.

## B11. Phase 7e: Science's map (8.16)

- Levels and unlocks are in Part 1, section 8. The zoom ranges: Battlespace a few km, Local space to 100 km, Long range to 6,000 km.
- Locked: `FIT A SPACE SENSOR`. Next class shown greyed: `CAPITAL: POWER AND LIFE SIGNS ON DERELICTS`.
- Click to select, then: point a sensor, mark for Tactical, set as nav target, or INTERCEPT.
- Tactical sees the same map. Drawn on the client from what the seat was sent. 2.0 ms frame target.
- Waits for the owner's approved design.
- **Screen code the demo is copying:** `TacticalHoloScreen` (the default), `TacticalConsoleScreen` (classic), `ScienceConsoleScreen`, `ScienceTargetCard`, and `HoloChrome`, `HoloPen`, `HoloTargetPage`, `HoloWeaponsPage`, `HoloReticle` and the rest in `modules/voidcraft-adapter-fabric-client/src/main/java/dev/voidcraft/adapter/fabric/client/bridge`.
- **Demo extras to carry over if the owner approves the result:** the cut slider, the live camera, letters for power networks, boxes for zones, a whole-ship reticle. The demo shows eight systems round the table. The plan has five system keys.

## B12. Phase 7f: fitting the Endeavours (8.17)

| Ship | Sensor class | Plant, as the plan has it | Factors | Extra draw |
|---|---|---|---|---|
| Endeavour 1 | Standard | 4,096 W (**wrong, 1,800 W usable**) | 1 to 3 | about 730 W |
| Endeavour 2 | Capital | 16,384 W | 1 to 7 | about 730 W |
| Endeavour 3 | Standard | 4,096 W (**check it**) | 1 to 5 | about 730 W |
| Endeavour 4 | Supercapital | 65,536 W, about 59,000 coolable | 1 to 8 | about 2,920 W |
| Endeavour 5 | Strategic | 262,144 W, about 210,000 coolable | 1 to 9 | about 7,300 W |

**The power problem.** A standard reactor core can't shed heat at its declared 1,024 W (#241), so scenarios cap it at 450 W (`CORE_CAP_WATTS`). `EndeavourHull.java` line 222 says four cores give 1,800 W. The owner's ship power page, which ran the mod's own power code, measured about 1,632 W with everything on and 2,374 W for all guns. 730 W more does not fit. How to solve it is a design choice, so bring options to the owner. Each sensor can be switched off from Science in the plan.

- Six blocks on a 2,388-block hull. Stay under 4,096 blocks in 16 shipyard columns (ADR-0170 Amendment 1).
- Warp scanner and both planet scanners face the bow. The rest go anywhere on the conduit. Each is wired through a breaker.
- **The Endeavours' breaker does nothing today**, because conduit runs around it. Fixing it is in B12c. Don't copy that wiring for the new ones.
- `EndeavourHull` places standard blocks. Add each family to `EndeavourRefit`'s table. Update `ScenarioDefaultCastSnapshotTest` and the five fingerprints in the same commit as the new tests.
- Endeavour 1 keeps light coils (Q19 default).

**Owner's fix, December 26, 9:12 PM:** "add more power to the endeavor" and "Design it in a way where it doesn't give less space." At 9:14 PM: "Just build it."

Claude's design, read from the PR branch at `977dac4`, not built or tested:

- Swap the four `EndeavourHull.WARP_CORE` blocks (`(-1,2,-8)`, `(1,2,-8)`, `(0,2,-9)`, `(0,2,-7)`) for the capital reactor core, same cells. `EndeavourTwoHull` already does this cell for cell, and the owner's ship power page has it at up to 16,384 W.
- **The block swap alone is not enough.** `CastHull` returns `SandboxScenario.CORE_CAP_WATTS` (450 W a core) for `ENDEAVOUR`. That cap has to go or rise for capital cores. Check every scenario that spawns Endeavour 1 or 3.
- Endeavour 3 is a standard refit, so its refit table would turn the capital cores back to standard. Give the cores an exception there.
- Check the plain conduit carries the new load, and that breakers and wires don't overload.
- Prove it: interior air cells before and after are equal, and all six sensors plus all guns run with no shortfall, in the mod's own power code.
- This makes Endeavour 1 much stronger on power in fights. Re-run the Cosco duel numbers after it.

### New ship: an Endeavour sister

The owner's words, 9:12 PM: "make a new variant of the Endeavor, like her sister ship. Not exactly the same, but like bigger in some ways. I don't know, just different." At 9:14 PM, asked for more: "Nothing. Just build it. Add it to the plan now."

- The table in Part 1 section 11 is Claude's design. The owner has not turned any of it down or confirmed it.
- It is a new hull class beside `EndeavourHull`, not a sixth refit table. Reuse its bridge layout and station cells where they fit.
- Working name "Resolution". Check no ship or scenario already uses it (`CastHull` has a `RESOLUTE`, which is close).
- **Start from the finished design** in `/mnt/project-files/voidcraft/sister-ship/`: `resolution-blocks.csv` (every block), `resolution-design.json`, `ResolutionHull.java` (generator written against `977dac4`, not in the repo) and `Check.java` (its checks). A session in the cloud without that folder needs those files handed to it.
- Three blocks don't exist in the mod yet: `warp_scanner_capital`, `transwarp_core_capital`, `mix_core_capital`. Until they do, leave (0,9,24) empty and use plating at (12,2,-4) and (-12,2,-13). The cores draw 60 W each (Claude's pick).
- The breaker is in the lower engine room at (0,3,-12), normally closed. With it open and the lower plant dead she loses her lift engines, so warn the crew.
- Two plants, with the only link between them through a breaker. Test that opening it splits the ship into two working grids.
- Check the block and shipyard-column limits (ADR-0170 Amendment 1) before settling the size.
- Lift and dorsal engines must be centred on the real centre of mass. `EndeavourHull`'s comments explain what goes wrong when they are not.
- Add it to the ship spawner, the scenario catalog and the snapshot tests.

## B12a. Breaker textures: open and closed look the same

**NOT STARTED.** On the PR branch these two files are the same picture (both are git blob `4fe2905c`):

- `modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/block/power_breaker.png`
- `modules/voidcraft-client/src/main/resources/assets/voidcraft/textures/block/power_breaker_open.png`

The blockstate and the two block models already point at separate textures, so the fix is a different `power_breaker_open.png`. The open one should be told apart without relying on color alone (B15, accessibility).

Source: the owner said "All of it fixed" on a call, December 26, 9:09 PM, after hearing the breaker findings. That this covers the mod's textures is a reading of those words, not a direct ask.

## B12b. Batteries (owner, December 26, 9:29 PM)

Read from the PR branch at `977dac4`. Nothing here is built or tested. The owner asked for batteries that are "worth it"; the numbers and method are Claude's.

**Today:** `PowerBlockRatings.storageWattTicks` gives 16, 32, 1,024, 8,192 and 65,536 watt-ticks by class. `reactorCoreWatts` gives 384, 1,024, 4,096, 16,384 and 65,536 W. ADR-0016 D4: one tick of N watts moves N watt-ticks, storage charges from surplus up to its room, and never charges and discharges in one tick.

**Starting values:** capacity = 100 ticks of the same class's declared reactor output.

| Class | Today | New capacity | Most in per tick | Most out per tick |
|---|---|---|---|---|
| Light | 16 | 38,400 | 38 W | 384 W |
| Standard | 32 | 102,400 | 102 W | 1,024 W |
| Capital | 1,024 | 409,600 | 410 W | 4,096 W |
| Supercapital | 8,192 | 1,638,400 | 1,638 W | 16,384 W |
| Strategic | 65,536 | 6,553,600 | 6,554 W | 65,536 W |

- **The charge limit is not optional.** Today a battery takes all the surplus it has room for, in one tick. `OverloadMath` counts `consumption + storageCharge` as load. A big battery with no limit would pull everything spare, heat the reactors and pop breakers.
- **Reserve:** the last 20% serves only `CRITICAL` priority loads.
- **Life support lock** (owner, 9:33 PM: ships that are badly damaged, "if there's any batteries, it diverts everything to life support"). While on, stored energy serves only life support units, to the last watt-tick. Reactor output is shared as normal.
  - On when the ship is `MISSION_KILLED`, or no reactor on a network makes power, or its condition is `CRITICAL` and life support was served less than it asked for. Triggers are Claude's picks.
  - Off when generation alone has carried life support for `RECOVERY_TICKS`, or by order of the Captain or Engineering. An order to turn it off holds until the ship recovers.
  - Judged per network. A battery cut off from life support can't help, so let Auto close a tie to reach it, by its normal rules.
  - `PowerPriority.CRITICAL` holds "life-support and other loads", so pick life support by component, not by that band alone.
  - Check it still counts in fights: it must not make a beaten ship harder to finish.
  - Life at 24 W a standard unit (`AtmosphereTuning.lifeSupportWatts`): 102,400 / 20 / 24 = 213 seconds.
- **Integers:** capacities are summed with `Math.addExact` on `int` (`NetworkIndex`). About 327 strategic batteries on one network would overflow. Use `long` or cap it, and count the Aeternum's and Cosco's blocks first.
- **Saving:** stored energy is written only when it changes (ADR-0016). Slow charging changes it every tick, so check the write load.
- **Old worlds:** a saved battery keeps its old energy and has to load cleanly under the new size.
- **Check fights:** ships can now burst past their plant. Re-run the duel numbers and tune.
- Update `docs/component-classes.md`, the block tooltips, ADR-0016 (an amendment) and Lumen's power answers.

**Tests first:** a wrecked ship with one charged battery keeps life support fed and gives the guns nothing from it; a dead plant with the lock turned off holds the Endeavour's load for the planned time; charging never pops a breaker; the reserve feeds only life support; energy in equals energy out.

## B12c. The other power and ship fixes

- **Auto and draining batteries.** `EmergencyPowerController.supplyAtLeast` throws the plan away if any battery holds less than when the plan was made. With big batteries feeding life support that is always so, and Auto would never close the breaker. Fix: compare generation only, or allow for the drain, and test a tie closing while a battery drains. Found in the code (977dac4), not seen in the running game.
- **Auto and full batteries.** `EmergencyPowerController.evaluate`, recovery branch: with nothing starved for `RECOVERY_TICKS` (200), it asks if the ship is still fully served with the tie open. That check solves one tick and includes `stored`, so a full battery passes it. The tie opens, the battery empties, the section starves and Auto closes it again. Fix: judge the recovery on generation alone, with stored energy at zero. Test on the Aeternum with one grid's plant dead: the tie must stay closed. Found in the code and in the breakers page's simulation, not seen in the running game.
- **Bastion's 20 breakers** (`BastionPower`) **and the Endeavours' one breaker** (`EndeavourHull.BREAKER`): conduit runs around them. Cut the bypass. Add a test for every scenario ship: opening each breaker must change what is fed, or the ship lists it as a tie on purpose.
- **Breaker switch on Engineering:** use the same command and authority path Lumen uses (`PowerSwitchAuthority`). A hand-flipped breaker stays excluded from Auto, as today.
- **Thessaly and Concordance:** both hulls place emitters labelled dorsal, but nothing ends up covering the top. A built-in emitter's side comes from its position in the whole ship's box (`ShieldClassifier.classifyLocalPoint`), not its label.
  - Thessaly (`ThessalyHull.java`, about line 304): x 16 and -17 at `FLOORS[4]` (24) in a box 42 tall. Sideways is about 0.55 of the way out and up is about 0.2, so they count as Port and Starboard.
  - Concordance (`ConcordanceHull.java`, about line 362): five at `FLOORS[5]` (31) in a box 84 tall because of the mast. That is below the middle, so they count as Ventral.
  - The docs promise 2 dorsal on the Thessaly and five to a face on the Concordance, so this is a bug and not a planned weak spot.
  - Move them so up is the biggest share, then add a test for every ship that each emitter labelled for a side counts for that side.
  - This was worked out by hand from the code. Prove it with that test before moving anything.
- **Open breaker picture:** B12a. **Endeavour power:** B12.

## B13. Rule-change register

| # | Change | Phase | State |
|---|---|---|---|
| R1 | WEAPONS seats get every SENSORS field | 2 | **BUILT**, ADR not written |
| R2 | Tactical may name any part it was told | 2 | **BUILT**, ADR not written |
| R3 | Tactical gets SCAN TARGET and the fire-control mode | 2, 6 | **PARTLY**: mode built, SCAN TARGET not |
| R4 | DISABLE SHIP and DESTROY SHIP go past `MISSION_KILLED` | 3b | **NOT STARTED** |
| R5 | Big hulls analysed region by region | 3 | **NOT STARTED** |
| R6 | Space sensor finds hidden anomalies | 7b | **BUILT** |
| R7 | Planets and systems surveyed from afar | 7b | **BUILT** |
| R8 | Capital close-up scanner resolves `partial` | 7b | **BUILT** |
| R9 | Long-range scanner counts ships one or two lanes out | 7b | **NOT STARTED** |
| R10 | Survey the destination during warp | 7b | **NOT STARTED** |
| R11 | Warp factors 1 to 9 | 7d | **NOT STARTED** |
| R12 | Ships share a bubble | 7d | **NOT STARTED** |
| R13 | Flight, sensors and weapons on inside it | 7d | **NOT STARTED** |
| R14 | A joining ship meets the owner's remaining hazards | 7d | **NOT STARTED** |
| R15 | The journal recovers a shared bubble as one | 7d | **NOT STARTED** |
| R16 | Each new sensor class adds a capability | 7b | **BUILT** for five of six |

## B14. Every plan question

| # | Question, short | Answer | From |
|---|---|---|---|
| Q1 | Tactical aims at power, shields and engines itself | Yes | Owner |
| Q2 | Appearance shell for Tactical and Science | Yes | Default |
| Q3 | Hologram turns with the target | Yes, after #507 | Default |
| Q4 | Hold a bearing instead of circling | No | Default |
| Q5 | Who learns an anomaly | Whole crew aboard | Default, built |
| Q6 | Keep firing at a beaten ship | The gunner picks Disable or Destroy | Owner |
| Q7 | Tactical sees all deep facts | Yes | Owner |
| Q8 | Warp interdictor | Set aside for the chase | Owner's chase ask |
| Q9 | See ships on a planet's surface | No | Default |
| Q10 | Survey from afar | Yes | Owner |
| Q11 | Meet or fight inside warp | Yes | Owner |
| Q12 | What "one warp that levels up" means | Both the scanner and warp 1 to 9 | Owner |
| Q13 | Survey the destination during warp | Yes, charts only | Default |
| Q14 | Resolve `partial` features | Yes, capital and up | Default, built |
| Q15 | Count ships one or two lanes away | Yes, counts and size bands | Default |
| Q16 | Top factors | 3, 5, 7, 8, 9 | Light is the owner's, the rest default |
| Q17 | Fly and fight in a shared bubble | Yes | Default |
| Q18 | Mixed coils | Lowest working class | Default |
| Q19 | Refit Endeavour 1's coils | No | Default |

## B15. Work every phase shares

- **Saving:** temporary file, force, move, tolerate Windows' missing directory force. Schema versions. A newer file is left byte for byte. Aims and target sets are not saved.
- **Wire:** new fields appended and versioned. `SUBSYSTEM_MAP` and `WARP_FIELD` use 2 of the 7 free contact fields (128 cap).
- **Lumen:** at most 96 tools (`LumenReply.MAX_TOOLS`) and 32,000 characters. Prefer choices on tools that exist: `aim`, `target_set` and `stop` on `weapons_designate`, `scan_target` and `focus` on `sensors_set_mode`, `intercept`, `slipstream` and `factor` on the navigation and warp tools. The plan expected two new tools. The branches already add `sensors_mark`, `survey_log` and `fire_control_mode`, and `sensors_long_range` is still to come.
- **Operator switches:**

| Key | File | State |
|---|---|---|
| `sensors.cross_system`, `sensors.anomaly_detection`, `sensors.survey_from_afar` | `voidcraft-sensors.properties` | Built |
| `-Dvoidcraft.sensors.space=off` | JVM flag | Built |
| `targeting.destroy_ship` | `voidcraft-combat.properties` | Not started |
| `warp.factors`, `warp.chase` | `voidcraft-warp.properties` | Not started |
| `-Dvoidcraft.warp.chase=off` | JVM flag | Not started |

- **Matches:** warp is refused in a Fleet Battle, so no chase there. DISABLE and DESTROY work there. Damage claims still decide who can be shot.
- **Blocks:** 30 for the six space sensors (25 built), plus 10 for the two fight sensors (built).
- **Sounds:** cues for system lock, target disabled, slipstream join, bubble breached and factor change, plus tonight's beats. Each needs a sound event, a `sounds.json` entry, a subtitle and mono Ogg files (`docs/combat-audio.md`). Use `ShipPoints` for anything heard at a block on a ship.
- **Accessibility:** color-safe palette, text alternatives, reduced motion and reduced flash.
- **Obfuscation inventory:** update for every new mixin, record and screen.
- **Windows and Linux:** test the Windows exception path. Say which platform was really run.
- **Docs:** `docs/tactical-console.md`, `docs/command-experience.md`, `docs/lumen.md`, `docs/dev-commands.md`, `docs/warp.md`, `docs/navigation.md`, `docs/space-content.md`, `AGENTS.md`, `README.md`, `VISION.md`.

## B16. Performance limits and risks

- Every aim is worked out on the server from the seat's own knowledge. Clients send a region, an index or a class. No client gets another ship's true pose, part identity or blocks.
- Long-range query: once a second, bounded results, measured on the R710.
- The warp corridor stays blind to every sensor, except between ships in one bubble.
- Do not change damage budgets (ADR-0027), weapon damage or armor numbers. A Cosco capital armor cell takes about 14 beam turret hits or 48 light phaser hits.
- **Main risks:** Tactical making Science pointless (3.9's split answers it), the size of the Cosco's map, crash recovery of shared bubbles, the Lumen cap, and late design changes to the screens.
- **Not in scope:** NPC crews or enemy AI (#46, #47), a warp interdictor, sensors that see through cloaks, watching ships along a lane.

### Rules the plan is built inside

- Knowledge belongs to a seat. Fire control aims only from the pressing seat's own designation and knowledge (ADR-0039, ADR-0071).
- The disclosure matrix alone decides what a client is told (ADR-0031). A new fact gets a new row.
- A seat may name only a part it was told about. Every refusal is the one `SUBSYSTEM_UNAVAILABLE`.
- Freshness is the age of the scan. There is no live damage feed (ADR-0039 D6).
- Sensors are hardware in the `NORMAL` power band.
- Shells are exterior only. Inside layout comes only through ADR-0155.
- Automation presses ordinary station commands from server seats, and the crew outranks it (ADR-0087, ADR-0100, ADR-0106).
- ENGAGE ALL fires at every target in reach at once and circles (ADR-0106 D1, ADR-0093 D2).

## B17. Final checks before you call it done

1. Every item in the scoreboard is built, or named as not built and why.
2. Each rule change has an accepted ADR, and its switch works.
3. `./gradlew build`, `./gradlew capitalScenarioTest`, `scripts/dedicated-server-smoke.sh` and the space content smoke pass.
4. The independent review is done and its findings are fixed and run again.
5. Live checks: the Cosco duel, two Endeavours with two real clients for intercept and chase, the crash fault matrix, and captures of Tactical, Science and the map.
6. Photos and video for the owner, with the camera pointed at the ships.
7. The owner has seen the screens and heard the sounds.

## B18. Where each plan section went

| Plan section | In this file |
|---|---|
| 0, 1 (the Cosco problem) | Part 1 section 6, B4, B7 |
| 2 (rules kept) | B16 |
| 3.1 to 3.7 (aiming, Tactical UI) | Part 1 section 5, B7 |
| 3.8 (target sets, Disable, Destroy) | Part 1 section 5, B8 |
| 3.9 (Tactical and Science jobs) | Part 1 sections 5 and 8, B13 |
| 4 (scanning big ships) | Part 1 section 6, B8 |
| 5 (ENGAGE ALL) | Part 1 section 6, B8 |
| 6 (fight sensors) | Part 1 section 7, B9 |
| 7 (holograms) | Part 1 section 6, B8 |
| 8.1 to 8.14 (space sensors, planning) | Part 1 section 7, B9, B10 |
| 8.15 (warp factors, chase) | Part 1 section 9, B10 |
| 8.16 (Science's map) | Part 1 section 8, B11 |
| 8.17 (Endeavours) | Part 1 section 11, B12 |
| 9 (questions) | Part 1 section 15, B14 |
| 10 (phases, checks) | B3, B6, B17 |
| 11, 14, 15 (performance, risks, not in scope) | B16 |
| 12 (rule changes) | B13 |
| 13 (shared work) | B15 |

---

# PART 3: EVERY ASK, CHECKED OFF

Times are Central. Everything on this list came from you.

| When | What you asked for | Where it is | State |
|---|---|---|---|
| Dec 25, about 2:30 PM | Stop the guns hitting one side of the Cosco. Tap a system on a hologram | Sections 5, 6 | PARTLY |
| Dec 25, 4:17 PM | Shields keep their charge with power out | Section 15 | Stays as it is |
| Dec 25, 11:04 PM | Stay inside the game's own rules | Section 13 | Rule |
| Dec 25, 11:05 PM | More sensors, holograms and scanning on big ships, scanning in space | Sections 6, 7 | PARTLY |
| Dec 25, 11:31 PM | Tactical targets like Star Trek | Section 5 | PARTLY |
| Dec 25, 11:35 PM | Pick systems or blocks, only those light up, pick a power network, mark a ship for destruction, see how deep a scan went | Sections 5, 6 | NOT STARTED |
| Dec 25, 11:38 PM | Planet, solar, warp field, galaxy and far ship scanning. Deep scans in all five sizes. Tactical planning | Sections 7, 8, B10 | PARTLY |
| Dec 25, 11:38 PM | Long-range sensors that reach into warp | Section 7, warp scanner | NOT STARTED |
| Dec 25, 11:39 PM | A general space sensor, and scanning a planet from another solar system | Section 7 | PARTLY |
| Dec 25, 11:40 PM | One separate sensor for each job, in every size | Section 7 | PARTLY |
| Dec 25, 11:41 PM | "I want tactical all" | Section 5 | BUILT |
| Dec 25, 11:42 PM | Science still has a job | Section 8 | PARTLY |
| Dec 25, 11:42 PM | Disable or destroy, for each target you pick | Section 5 | NOT STARTED |
| Dec 25, 11:43 PM | A demo to design with, that Voidcraft copies | Section 10 | Being made |
| Dec 25, 11:44 PM | Science's zooming map that levels up with sensors | Section 8 | DEMO ONLY |
| Dec 25, 11:44 PM | Endeavours get all the new sensors | Section 11 | NOT STARTED |
| Dec 25, 11:45 PM | Slipstream into their bubble. Warp 1 to 9 by size | Section 9 | DEMO ONLY |
| Dec 25, 11:46 PM | Strict TDD | Section 13 | Rule |
| Dec 25, 11:46 PM | You stay inside your ship for the chase | Section 9 | Rule |
| Dec 26, 12:53 AM | Polish the plan, then build it all without waiting for you | Section 13 | Newer: wait for your word |
| Dec 26, 5:43 PM | One big PR, no stopping, review and Minecraft testing at the end, make it cool | Section 13 | Rule |
| Dec 26, 5:56 PM | No warning without a warp scanner. "Leave it" | Section 7 | Rule |
| Dec 26, 5:59 PM | Everyone sees it from inside their own ship. Cinematic | Section 9 | NOT STARTED in the game |
| Dec 26, 7:13 PM | Many ships in one stream. Pick the ships in the movie | Sections 9, 10 | DEMO ONLY |
| Dec 26, 7:22 PM | Each ship has its own bubble | Section 9 | DEMO ONLY |
| Dec 26, 7:24 PM | Show every warp type, with invasions and every angle | Section 10 | Done in the demo |
| Dec 26, 7:26 PM | Group break-in, wall rip, shaking, red lights | Section 9 | NOT STARTED in the game |
| Dec 26, 7:27 PM | Sound design in the real game | Section 12 | NOT STARTED |
| Dec 26, 7:28 PM | No new agent until the plan is hammered out | Section 13 | Rule, in force |
| Dec 26, 7:31 PM | Sound on the rest of the demo | Section 12 | Done in the demo |
| Dec 26, 7:36 PM | Push everything and write down what's wrong | B5 | Done |
| Dec 26, 7:43 PM | Whole-ship Disable hits reactors first | Section 5 | NOT STARTED in the game |
| Dec 26, 7:44 PM | Redo Tactical the Voidcraft way, but better | Section 10 | Newer ask replaced it |
| Dec 26, 7:56 PM | Endeavours looked see-through in the movie | Section 10 | Fixed for all 15 ships |
| Dec 26, 8:07 PM | Redo the sounds. Leave the movie as is | Section 12 | Done in the demo |
| Dec 26, 8:14 PM | Ships break into your moving tunnel | Section 9 | Done in the demo |
| Dec 26, 8:22 PM | A different animation for Warp, Transwarp and Riptide | Section 9 | Done in the demo |
| Dec 26, 8:50 PM | Tactical and Science exactly like Minecraft, to the code level, then add the new stuff | Section 10 | Exact copies done, then replaced by the ask below |
| Dec 27, 12:06 AM | Merge the exact screens with the older demo's best parts, better holograms, all new targeting visible | Section 10 | Done in the demo, 1:04 AM. He has not said if he likes it. Look rules: hologram-look-rules.md |
| Dec 27, 12:06 AM | Buttons at the top of the demo for each piece, and an old view | Section 10 | Done in the demo, 1:04 AM. He has not said if he likes it. Look rules: hologram-look-rules.md |
| Dec 27, 12:07 AM | Fully redesign Voidcraft's holograms | Section 10, B8 | Done in the demo, 1:04 AM. He has not said if he likes it. Look rules: hologram-look-rules.md |
| Dec 27, 12:10 AM | More intuitive, cooler, slick AAA game style animations | Section 10, B8 | Done in the demo, 1:04 AM. He has not said if he likes it. Look rules: hologram-look-rules.md |
| Dec 27, 12:30 AM | No bubbles in Riptide, something different | Section 9 | Done in the demo |
| Dec 27, 12:41 AM | A full screen button for the Movie | Section 10 | Done in the demo |
| Dec 27, 1:16 AM | Better block finding for systems, and the Captain's console block holograms in Tactical | Section 10, B8 | Done in the demo, 1:41 AM. You have not said if you like it. Science glare fix is next |
| Dec 27, 1:16 AM | One hologram system for the whole game | Section 10, B8 | You said yes at 1:23 AM. NOT STARTED in the game |
| Dec 27, 1:19 AM | The Captain's console look never changes. Each console stays special for its job | Section 10, B8 | A rule for every hologram change |
| Dec 27, 1:42 AM | Copy the old target animation into the new Tactical for every pick. Better loading in and selecting. Power networks can be picked, and get scanned for | Section 10, B8 | On the demo since 1:55 AM, not tried on a real phone. NOT STARTED in the game |
| Dec 27, 2:04 AM | Take Warp chase off the demo, and put flying it yourself in the Movie | Section 10 | Done in the demo |
| Dec 27, 2:31 AM | The new Tactical fight was slower than the old one | Section 10 | Fixed in the demo, not tried on a real phone. Demo fight speeds are made up, so the game uses its real numbers |
| Dec 27, 11:42 AM | Make the start prompt into an MD file, so Codex or Claude can do it. Don't send it until you say | Section 3 | Done, not sent: `Voidcraft build start prompt.md` |
| Dec 26, 8:51 PM | Write down the plan, with all the sensors | This file | Done |
| Dec 26, 8:53 PM | The Tactical list, and what is running | Sections 3, 5 | Done |
| Dec 26, 8:54 PM | What Spread does, and what breakers are | Section 5, and the Voidcraft breakers page | Done |
| Dec 26, 8:55 PM | This master plan as an MD file | This file | Done |
| Dec 26, 9:09 PM | Bigger ships and "why does this help" missions on the breakers page | Section 3 | Done |
| Dec 26, 9:09 PM | "All of it fixed", about the breaker findings | Sections 3 and 14, B12a | Page line fixed. Breaker picture NOT STARTED |
| Dec 26, 9:12 PM | More power for the Endeavour, without less space | Sections 11 and 14, B12 | NOT STARTED |
| Dec 26, 9:12 PM | A new sister ship to the Endeavour, bigger in some ways | Sections 11 and 14, B12 | NOT STARTED. Claude's design is in, from "Just build it" at 9:14 PM |
| Dec 26, 9:18 PM | A whole design page for the sister ship | Sections 3 and 11 | Done: https://claude.ai/artifact/1oVXRrwGu5HrcDqY7tkwd6 |
| Dec 26, 9:19 PM | All ships, a ship picker, and Auto and manual breakers on the breakers page | Section 3 | Done |
| Dec 26, 9:29 PM | Make batteries worth it | Section 14, B12b | NOT STARTED |
| Dec 26, 9:29 PM | "Add all fixes to the master plan" | Section 14, B12c | NOT STARTED |
| Dec 26, 9:33 PM | Ships can have all three warps, each with a perk, hard to get, in all five sizes. Every Endeavour has all three | Sections 9 and 11, B10 | NOT STARTED |
| Dec 26, 9:33 PM | A badly damaged ship sends all its battery power to life support | Section 14, B12b | NOT STARTED |
| Dec 26, 9:36 PM | A second galaxy for Transwarp to reach | Section 9, B10 | NOT STARTED |
| Dec 28, overnight | Everything built on the demo that night (Engineering, Damage Control, Defense, Main Viewer, Hangar, Computer, Automation, deep views, ORDERS, tablet, guide, wiki, Ship Lab, livery, shipyard, Replays, wrist, console state, holograms, body language, fleet and wars) | B20 | Accepted. DEMO ONLY, NOT STARTED in the game |
| Dec 28, 12:22-12:39 PM | WHAT'S NEW jumps to the piece with a spotlight (demo only) | B21 | Accepted |
| Dec 28, 12:22-12:39 PM | Phone friendly bridge, STATIONS key and grid, bigger touch targets | B21 | Accepted |
| Dec 28, 12:22-12:39 PM | Tablet: no clock, cell or battery bar; a ship status strip instead | B21 | Accepted |
| Dec 28, 12:22-12:39 PM | Drag to turn and pinch to zoom on every hologram | B21 | Accepted |
| Dec 28, 12:22-12:39 PM | Wrist hologram in the world, white Jarvis style, others can see it | B21 | Accepted |
| Dec 28, 12:22-12:39 PM | No first-person hands at consoles | B21 | Accepted |
| Dec 28, 12:22-12:39 PM | Same block colours as Tactical on every station | B21 | Accepted |

> **Name change (you, Dec 27, 9:03 PM):** the third warp type, once called "the Mix", is now **Riptide**.

## B19. Station rules added Dec 28 (owner, 1:56 to 2:32 AM CT)
- **Captain's console is not touched at all.** **Defense console** (owner, Dec 28, 2:56 AM, replaces the earlier removal): the game's Defense console with hull polarization, cloak and camouflage, rebuilt in the new AAA style on the station rules. Point defense guns stay in Tactical.
- **One shared map for every station** (not the Captain's console): all stations read one shared sensor picture fed by all the ship's sensors, so every station sees the same ships. Same drag, zoom and click; each station adds only its own buttons, overlays and animations.
- **Tractor:** tap a ship for an action card (Fly there, Get in position, Line up to dock, Hold, Pull, Push, Tow, Dock). The card starts closed; 1 or X closes it. Every station works like Tactical: the map shows all ships, one click opens that ship's deep view, a second click does the station's job (Tractor opens this card). Get in position lines her up down the beam so Hold works right after.
- **Helm:** chase camera behind your ship (key V) with speed, heading, height and a small map.
- **Own view per station:** each player keeps their own view and pick on each station (owner, Dec 28, 2:41-2:42 AM): picks are not shared between stations, someone else taking over a station gets their own view, and going back to a station gives you your old view exactly as you left it.
- **Orders between stations:** a station can send a task to another manned station, which can accept it.
- **One-man ships only:** a station switcher bar with keybinds for every console, placed top, bottom, left or right as the player chooses. Crewed ships keep one station per player.
- **Build order for Codex (Pro):** plan first with a shader file plan, wait for the owner's go, build one screen, let him test it in Minecraft, continue only when he says it matches the demo. At the end, open Minecraft in a demo world with every new console on real game data.
- **These station rules hold on Tactical and every redone screen** (owner, Dec 28, 2:35 AM): every station follows Tactical's flow (map of all ships, one click opens that ship's deep view, a second click does the station's own job, such as Tractor's card), each player keeps their own view and pick on each station (owner, Dec 28, 2:41-2:42 AM): picks are not shared between stations, someone else taking over a station gets their own view, and going back to a station gives you your old view exactly as you left it, and orders go between stations, on Tactical, Science, Helm, Tractor, Transporter, Engineering, Damage Control and Comms. Not the Captain's console.

- **New-player guide (owner, Dec 28, 3:14 AM, on a call):** "create a guide for the first people for like the first time they're logging on game. Do like a slash command for now dev to have open a guide teaching them what each thing do, an interactive guide ... what each thing does for like um the consoles, what to do in this situation, or what all the buttons do, all of that." Build an interactive in-game guide for first-time players, opened for now by a dev slash command (e.g. `/voidcraftdev guide`; later it can open on first login). It walks through each console and what every button and key does, step by step, highlighting the real UI as it goes, plus "what to do in this situation" lessons (under attack, shields down, power out, need to warp, docking or tractoring, boarding). Same AAA holo look as the consoles. Not the Captain's console UI itself, which stays unchanged, though the guide may explain it. Make it a real game-style tutorial like big studios do: it puts the player on the real console, highlights one control, says what to press and waits until they do it, then throws a small situation at them (shields drop, power out) and walks them through it, learning by doing. Offer three depths (owner, 3:15 AM: "do a short, medium, and deep ... lighter, medium, and deep"): Light (the basics to fly and fight in a few minutes), Medium (every console's main jobs), Deep (every button, key and system, plus all the situation drills). Player picks the depth and can go deeper later.
- **Voidcraft wiki, on the website and in the mod (owner, Dec 28, 3:16 AM, on a call):** "if players want to learn like the in depth what this do does and how this works ... I want a wiki on the website repo. And in the mod. A button to open just a wiki. If you can search any Voidcraft block, how it connects. I want all of that." Build one wiki with two front ends: (1) a web version for his EXISTING website (owner, 3:17 AM: "I don't mean build a new website ... just put it on the artifact as a template ... Wiki in game, and then we just make it in the website UI. I already have a website, so don't make a new website. Just put it in the one artifact for all the consoles"; so do NOT create a website: the Voidcraft bridge demo artifact gets a Wiki screen, with a block inventory and block wiki, as the template; the mod copies it in game, and he later moves it into his own site's UI), and (2) an in-game wiki screen in the mod, opened by its own button and key, in the AAA holo look. It must let a player search any Voidcraft block and see what it does, how it works, what it connects to (power, data, conduits, networks), what it needs and what uses it, plus every console and system in depth. Generate the block pages from the mod's own registries and data where possible so they stay in step with the code. The new-player guide links into it for "learn more". **Wiki movies (owner, 3:18 AM, on a call):** "for the real one, you record the movies. Tell codex ... It records the movies. You just put a template one ... movies that we need for like ships explaining and the wiki, include them in the wiki mod. And compress them somehow so it doesn't get huge ... real Minecraft movies from the jar codex ... creates." So the demo artifact only has made-up 3D stand-in films as a template; in the real build, Codex records real in-game Minecraft clips from the built mod jar (scripted dev scenarios with a fixed camera, e.g. via `/voidcraftdev scenario ...`) for every wiki block page, console page and ship explainer, matching the template's shots. Ship them inside the mod for the in-game wiki, compressed small (short loops, low resolution, a modern codec or animated texture atlas, total size budget stated in the PR), with a still image fallback. **Wiki ship lab (owner, 3:20-3:21 AM, on a call):** inside the wiki, one side shows a big 3D hologram of a ship you can inspect (how much power, what powers what, readout under it); the other side lets you pick a real in-game ship (including the advanced-power-network ship whose name starts with A, look it up in the game data) or edit one in a simulated ship editor that runs Voidcraft's real power rules, so players can add blocks, wire power and watch what happens. Full-screen option. Guided missions on the side teach topics (e.g. complex power networks) step by step on bigger ships. Owner: "I want the whole thing simulated in your artifact so I can get a feel ... so we can just basically copy it from the artifact." Build it on the demo artifact first, AAA, then Codex copies it into the game. **Ship Lab as its own app, plus save and build (owner, 3:23-3:24 AM, on a call):** one Ship Lab, built once: its own app on the tablet for people who just want to build, and the wiki uses the same Ship Lab API for lessons (nothing built twice). Players can save projects: individual ship edits and plans, and simulations (what was set up, what it was doing, the results). A finished ship exports as a buildable schematic, like Litematica: place a ghost hologram of it in the world, see the block list it takes to build (what you have vs what you need), (auto-construct in place was later dropped, see the shipyard correction below). Built into the mod. Owner: "a whole ecosystem where you edit it, you can place it out ... help with the server stuff." Server rules (survival: only place blocks you own) apply. **Correction and shipyards (owner, 3:25 AM, on a call):** schematics stay, but only as a hologram you place in the world to see the ship; you cannot auto-build it in place. Building happens at a SHIPYARD, per the existing GitHub epic #812 "Shipyards: order a ship, watch it being built, collect it from a shared hangar" (children SY1-SY12: #814 facility, #816 order terminal, #819 queue, #822 hangar bays, #825 fabricate, #828 departure, #829 visible fabrication with hologram outline, robotic arms, gantries, welding and sound, #831 viewing gallery, #833 rail transport, #834 blueprint orders with material checklist, #971 sizes, #972 capture a player ship as a .vcship blueprint), safe zone epic #813, schematic format #136, design doc docs/design/survival-shipyards-fabrication-and-hangars.md. Owner: "take the blocks and the schematic to the machinery and it auto builds your ... ship, and then it comes out on the conveyor belt ... you see through holograms it building ... I'm thinking like a big warehouse, the ships come out." So the Ship Lab exports a schematic; the player brings it and the materials to a protected shipyard; machinery builds it with a hologram outline showing progress; it rolls out to the hangar. Build the whole shipyard scene AAA on the demo artifact, following those issues. **Voidcraft tablet (owner, 3:22-3:28 AM, on a call):** one key opens a full-screen tablet with a hologram boot-up into a futuristic home screen; background uses the player's accent colour, blue by default; apps come up on it: the Wiki app (lessons, block search and the Ship Lab all inside), the Ship Lab app, saved projects, the guide. Boot animation: "make it not annoying ... but still noticeable, and have an option in settings to skip, and if they click, skip it" (keep it short, click skips, settings toggle skips it always). Simulate the whole tablet on the demo artifact. **Tablet first-boot setup = the new-player guide (owner, 3:32 AM, on a call):** the first time the tablet boots it runs a setup that goes through everything: every console, ships, how to use the tablet, and keybind setup; a Skip for players who have done it before; the same three depths (Light, Medium, Deep) chosen at the start. Build it on the demo, AAA. **Consoles react to hits (Claude's idea, accepted by owner Dec 28 3:34 AM: "Add it to master plan, add it to artifact ... Good idea"):** the server already knows where a hit lands (side and block); send that hit to every console screen on the bridge. The screen reacts on that side, scaled by damage and beam strength (owner: "maybe it's just a fizzle or like a crackle, maybe like it's a full crack down the side and the screen goes dark a little bit"): a graze is a fizzle of static; a solid hit a crackle, flash and small shake; a big hit draws a crack across the holo glass, a side of the screen flickers or goes dark for a moment, then recovers. Respect reduced motion and flash settings. **Claude's ideas, accepted by the owner (3:30 AM: "all your new ideas. I love them ... accepted ... build your ideas into the artifact now"):** a Ship Lab stress test button that throws a fight at your design and shows what breaks first; a cost readout so you see the blocks and materials before you start; sharing designs with friends on the server; one Ship Lab and ship API shared by the tablet app and the wiki; the simulation runs on the ship's blocks as plain data with Voidcraft's real power and damage maths, light enough for a weak PC (no second Minecraft); shipyard auto-build only inside its protected area with real blocks, so nobody griefs.

- **Sensor replays (owner idea, ACCEPTED Dec 28 3:37 AM: "add it to the artifact, add it to the master plan, add it as accepted"):** like Fortnite replays. The tablet saves a short replay of what your ship's sensors and scanners saw, only inside your render distance. It unlocks 7 minutes after the fight ("Do an odd number like seven"), so you can study a fight but never use it as live spying. Build it on the demo (a Replays app on the tablet) and in the game.

- **Wrist display (Claude's idea, ACCEPTED Dec 28 3:38 AM: "Add it to the plan of approved ideas. Add it to the master plan. I want to see it in the build list"):** off the consoles (corridors, mining), hold a key and a small hologram pops up on your arm: your ship's hull, shields, power and orders waiting for you, with an alert if the ship is hit. **Updated by owner Dec 28 3:57 AM:** press the wrist key and raise your wrist, and a full hologram appears in front of you (not just a small one on the arm); you can click on it to see ship status and do the actions the ship allows from the wrist ("you actually see a hologram in front of yourself, and you can click on it ... do some stuff that we allow you to do"). Pairing: walk up to the Captain's chair or any console, hold the wrist key, confirm "Link to this ship?"; the ship owner sets who may link. It is a radio link to the ship's comms array, not sensors: in range it shows live data; too far away (another planet), comms knocked out or enemy jamming shows "no signal" with the last reading and how old it is. Build it on the demo and in the game. **Look replaced Dec 28, 12:22-12:39 PM CT (owner, on his phone):** not a flat panel in front of you; a white Jarvis-style hologram projected up from the wrist into the world, seen by other players (B21).

- **Engineering see-through power view (Claude's idea, owner Dec 28 3:40 AM: "add it to engineering. Add an engineering [see-through] view. We can see around the ship"):** in the Engineering console (not on every console), the hull turns into a hologram, not glass (owner, 3:41 AM: "Not glass. I would say hologram"), and you can look around it, with glowing lines showing power running from each reactor to the guns, shields and engines; a thin or flickering line means that system is starving. Build it on the demo and in the game.

- **Pop-out holograms (owner idea mixed with Claude's, ACCEPTED Dec 28 3:45 AM: "Add both to the master plan, and I want to see it in the [artifact]"):** on any console, click something (say a ship) and choose "Put in hologram": a 3D hologram pops out of the console into the room, above your own screen, so you can walk round it ("on the console, you can click on, let's say, a ship and say put in hologram ... in like your view ... on top of the screen"). Second way: throw it onto a holo table in the middle of the bridge so the whole crew sees it. Not a flat viewscreen. Build both on the demo and in the game.

- **Bridge body language (Claude's idea, ACCEPTED Dec 28 3:48 AM: "add it to the artifact, add it to the master plan"):** using a player animation library like many Fabric mods use, on the normal Minecraft skin: your character leans in and taps the panel as you click, a big hit throws the crew sideways and they grab the console, and the whole crew braces when warp is hit. Others see it from outside; in first person you see your own hands on the panel plus a camera jolt on a hit. Build it on the demo and in the game. **Changed Dec 28, 12:22-12:39 PM CT (owner, on his phone):** no first-person hands while seated at a console (B21); what others see stays.

- **Consoles that feel the power (Claude's idea, ACCEPTED Dec 28 3:50 AM: "add it to the master plan, add it to Codex plan, add it to the artifact"):** sit down and the station boots with its own animation; on low power it boots slow and dim; if Engineering cuts its power, the screen flickers out, even mid-fight. Driven by the real power network. Build it on the demo and in the game. (Simple Voice Chat crew channels: owner said "Don't add that", not in the plan.)

- **One console-state system (merge, owner Dec 28 3:51 AM: "So I'm merging them" / "Yes, add it ... triple A style for everything. Double check everything"):** consoles-react-to-hits and consoles-that-feel-the-power are ONE system: every console screen reads the ship's real state all the time. Low power: boots slow, dim, sluggish. A hit: fizzle, crackle or crack on the side it came from. A damaged console stays broken and flickery until Damage Control fixes it. Power cut by Engineering: flickers out. One shared state driver, not separate effects.

- **Ship name and livery (Claude's idea, ACCEPTED Dec 28 3:53 AM: "That's a perfect idea" / "Add it to the master plan, codex plan, and I want to see [it on the] artifact"):** paint your ship: colours, stripes and decals, plus a name and registry number painted onto the real hull blocks. The name shows everywhere: console title bars, the boot screen, the hologram, and the enemy's Tactical target card when they scan you. Where: naming and painting is the last step at the shipyard order terminal before the build starts (owner: "maybe like the first ship building"); redo it any time in the Ship Lab on the tablet. Build it on the demo (shipyard terminal + Ship Lab) and in the game.

- **Launch day cinematic (Claude's idea, ACCEPTED Dec 28 3:55 AM: "Yes, add that to the master plan. Add that to the artifact. Add that to the codex prompt"):** when your new ship rolls out of the shipyard, a short skippable cinematic plays: the hangar doors open, the camera sweeps along the hull past your painted name, then drops you onto the bridge. Build it on the demo (end of the shipyard movie) and in the game.
- **Mobile and PC friendly (owner, Dec 28 3:54 AM):** the demo artifact works on both phone and PC: PC-first layout kept, every screen usable by touch on a phone.

- **Fleet link and wars (Claude's idea built up by the owner, ACCEPTED Dec 28 3:59 AM: "they coordinate so they can go to warp together, trans warp, riptide warp, and they can also attack ships together if they all agree to attack one target ... form on one target, attack multiple targets, go to wars. I want you to plan out wars. I want the simulation to simulate wars. I want movies of wars. I want tactical controls. I want a simulation of all of this where I can try out all in the morning and feel like I'm actually in the game ... With the simulation I can control."):**
  - Fleet link: two or more player ships link as a squadron (each captain agrees). Sensors merge, so a contact one ship sees shows on every linked Tactical. Helm gets formation slots. One fleet commander can send fleet orders that land on every ship's ORDERS key.
  - Fleet travel: the linked fleet jumps together through Warp, Transwarp or Riptide (each ship needs that drive). The drive effects and group jump code belong to the separate warp session; this plan covers the fleet link, consent and the jump order.
  - Fleet fire: ships that agree can focus fire on one target, or split onto several targets, from Tactical fleet controls (assign targets per ship, focus/spread, see who is firing on what).
  - Wars: fleets against fleets. Plan the rules for declaring and ending a war, sides, objectives and who can join.
  - Helm fleet battle map (owner, 4:00 AM: "I can see like the ships where each ship is by me ... a long range sense of where the fight's gonna be, where we picked our target. I can see how we're gonna go on warp if we're gonna warp in. How we're gonna do it together. I can see tactical going in. I can see what I plan is for tactical."): Helm shows where every fleet ship is around you, a long-range view of where the fight will be and the picked target, the planned group warp-in path and arrival spots, and Tactical's attack plan (who hits what) drawn on the same map.
  - Tactical fleet view (owner, 4:00 AM: "through tactical, I see my enemy ships. I see ships on my side. I see ships around me. I see battle zone. I see all of that."): Tactical shows enemy ships, friendly fleet ships, every other ship nearby and the battle zone, all on one map with clear sides.
  - Demo: a controllable war simulation in the Simulator, where the player commands a fleet with Tactical fleet controls against an enemy fleet; plus AAA war movies. "Feel like I'm actually in the game."

## B20. Built on the demo on Dec 28, accepted for the game

All of these were built on the "Voidcraft bridge" demo overnight on Dec 28 (demo version `1798463017-7c90`, in `voidcraft-pro-handoff.zip`) from the asks in B19 and the owner's notes on the demo. They are all **accepted**: **DEMO ONLY** now, **NOT STARTED** in the game. The exact details, keys and demo Java files for each are in the Pro prompt's section 11, "Built on the demo on Dec 28". Warp, Transwarp and Riptide drive work stays with the warp session. Future plans and Unconfirmed ideas below stay as they are.

- **Engineering power networks:** every network listed with its colour and letter, what it makes, uses and feeds; NEXT NETWORK lights the picked one in the hologram. Engineering opens on its reactor view.
- **Power gates:** the breaker blocks shown as gates on each network and rings in the hologram; tap to open or shut, the lines redraw at once.
- **Engineering power hologram** (key P): the see-through power view, Engineering only.
- **Engineering's view of other ships:** her reactors, heat, power and networks as far as your scans traced them, her weak spots, and **HIT HER NETWORK** (an order to Tactical).
- **Damage Control, rebuilt** (REPAIR, GOALS, DRONES): 3D damage map with drones flying from the real bays, the game's six repair tiers, FIX picker with FOCUS and SPREAD, goal keys, and a GET US TO WARP checklist that only reads the existing warp rules.
- **Defense console** (HULL FIELD, STEALTH, INHIBITORS).
- **Main Viewer** (VIEWS, CAMERAS, RULES).
- **Hangar Control** (BAYS, SHUTTLE, RULES).
- **Computer** (STATUS, ASK, ALERTS, CONSOLES, LOG), on Lumen's existing tools.
- **Automation** (SYSTEMS, RULES, EDITOR, LOG), your own ship only.
- **Deep-view readouts on every station:** one click on a ship opens that station's own deep view with a readout made for its job (Tactical, Science, Helm, Engineering, Tractor, Transporter, Comms, Damage Control, Defense, Main Viewer, Hangar Control, Computer, Automation).
- **ORDERS key with an animated menu** (key O), with **HIT HER NETWORK** and fleet orders landing there.
- **Own view per player, per station** and the **one-person station bar**.
- **The tablet** (key J), with settings and keybinds, and the **first-boot setup guide** (Light, Medium, Deep or Skip; also `/voidcraftdev guide`).
- **Wiki** (HOME, BLOCKS, CONSOLES, SYSTEMS, LEARN, SHIP LAB). The demo's films are stand-ins; Codex records the real clips.
- **Ship Lab** (SHIP, EDIT, TEST, COST, PAINT, SAVED, SHARE, PLACE). No building in place.
- **Ship name and livery.**
- **Shipyard** (ORDER, BUILD BAY, HANGAR, MOVIE) and its movie, ending in the **launch day cinematic**.
- **Replays** (a tablet app, unlocks 7 minutes after the fight).
- **Wrist display** (key Z). Its look changed on Dec 28 afternoon (B21).
- **One console-state system.**
- **PUT IN HOLOGRAM** (key Y) and the **holo table** (key Q).
- **Bridge body language.** No first-person hands at consoles (B21).
- **Fleet link and wars:** Tactical's FLEET tab, Helm's FLEET tab and the war simulation (a dev and test scenario in the game). Group jumps use the warp session's drives.
- **Phone and PC friendly.**
- **WHAT'S NEW:** demo only. It is a guide to the demo and is never built in the game.

## B21. Phone asks, Dec 28 afternoon (owner, 12:22 to 12:39 PM CT, on his phone)

All **accepted**. Build them on the demo, then in the game.

- **WHAT'S NEW jumps to the piece (demo only):** tapping a row opens the right console, tab and panel, and rings the exact control with a labelled holo spotlight. WHAT'S NEW stays demo only.
- **Phone friendly:** the whole bridge works well on phones. On narrow screens the station tabs become one STATIONS key showing the current station's full name; it opens a big grid of full-name keys. Bigger touch targets (Helm power pips, ORDERS menu rows). Floating keys never cover text. In the game, the station bar must also suit small screens and touch.
- **Tablet status strip:** no phone-style clock, cell signal or battery bar on the tablet. When the player is on a ship, a small ship status strip shows instead: ship name, hull, shields, power and alert state.
- **Touch on every hologram:** every 3D hologram and ship view turns with a one-finger drag and zooms with a two-finger pinch on touch, never scrolling the page instead. In the game: mouse drag and scroll.
- **Wrist hologram in the world:** the wrist display is not a flat screen. Pressing the wrist key raises the arm and projects a white Jarvis-style hologram up from the wrist into the world: a glowing base, light rising into a floating 3D wireframe of your ship with status rings and labels. Fully clickable, turned by drag. Other players can see it in the world. Pairing, the radio link and NO SIGNAL rules stay. This replaces the earlier "full hologram in front of you" wording (B19).
- **No hands at consoles:** while seated at a console you never see your own first-person hands. The body language others see can stay.
- **Same block colours everywhere:** every station's ship view and map use the same per-block system colours as Tactical's hologram. Each station's own overlays (power networks, damage, picks) sit on top.

## Future plans (owner wants them, NOT to build now)
- **Ship black boxes (Claude's idea, owner Dec 28 3:33 AM: "Put it in the future plans, but not implement now"):** every ship records its last few minutes; a destroyed ship's wreck drops a black box anyone can pick up, plug into the tablet and replay the fight as a hologram (every shot, every system going down). Crews learn what killed them; on PvP servers a captured black box shows the enemy's tactics.
- **Docking view (Claude's idea, owner Dec 28 3:35 AM: "Add it to future plans, but not right now"):** when lining up to dock or tractor, the screen switches to a guide: a glowing target ring on the other ship, lines showing how far off you are, a distance counter ticking down; lined up, the ring turns green with a satisfying clunk.
- **Hail screen (Claude's idea, owner Dec 28 3:37 AM: "We already have that as an issue, but add it to future plan"):** when you hail another ship, their captain's Minecraft skin pops up big on your viewscreen. Owner says a GitHub issue already covers this (not found by a quick search; use that issue when it is built).
- **Red alert (Claude's idea, owner Dec 28 3:39 AM: "We already have issues for that. We already know. Add it to future work"):** the captain calls red alert and the whole bridge and ship react. Owner says GitHub issues already cover this; use those when it is built.
- **Station mastery (Claude's idea, owner Dec 28 3:46 AM: "Add it to a future plan"):** the more you play a station, the more you rank up on it; ranks unlock cosmetics such as hologram themes and console skins, plus a badge others see when you sit down.
- **Boarding alarm (Claude's idea, owner Dec 28 3:52 AM: "Add it to a future thing"):** when an enemy beams or docks onto your ship, the deck they land on flashes red on every console, and you can follow their dots through the ship as they move.
- **Ship's computer voice:** owner Dec 28 3:55 AM: "I said it's already built." The game already has it; no new work.
- Saucer separation (owner, Dec 28 4:08 AM: "I don't think we can pull that off right now. Save that for future plans."): on a big ship the captain can split her in two mid-fight; the front half flies off with the bridge crew and the back half stays and fights, run from Engineering. Future only, do not build now.
- Emergency escape pods (owner, Dec 28 4:09 AM: "Add to future plans."): when the hull is about to go, crew run to pods, launch, and drift with a beacon until a friendly ship tractors them in. Future only, do not build now.
- **Tractor charge-up (owner, Dec 29 3:06 PM CT: "Ass to game just dont add yet add to artifact to add to game"). PLANNED, NOT BUILT.** Today the game has no charge: an engage locks on the same tick (or the next, if the server's 8 line checks a tick are used up) when the target is in the 45° cone and in range, then the force ramps in over 20 ticks (TractorSystem.resolveEngage, TractorSpringMath.latchRamp). The plan adds a charge before the beam fires. My default numbers, the owner can change them:
  - **Charge time by grade:** light 2 s (40 ticks), standard 3 s (60), capital 4 s (80), supercapital 5 s (100), strategic 6 s (120).
  - **When a lock needs the full charge, and when it doesn't (owner, Dec 29 3:27 PM CT: liked that the emitters came back up with no boot-up after the snap, asked how that works in the rules).** My default rules, the owner can change them:
    - **Cold start, full charge:** an emitter that hasn't held a link in the last 5 s, or is aiming at a different target, charges for its full grade time.
    - **Warm re-latch, no charge:** when an emitter's own link ends, it stays WARM for 5 s (100 ticks). Engaging the same target again inside that window latches with no charge, then the usual 1 s force ramp. The beam's field is still shaped on that hull.
    - **Quick charge, 1 s (20 ticks):** a cold emitter joining on a target the ship already holds, or on a target that broke free from any of this ship's emitters in the last 5 s.
    - **What ends WARM early:** a different target, the emitter tripping on heat or being knocked offline or destroyed, or the link ending as POWER_LOST (no warm window after a power failure).
    - **Costs and limits, so it stays fair:** staying WARM draws a quarter of the emitter's watts (standard 60 W) and stops it cooling (heat holds level instead of -3 a tick). Heat carries over into the new link, so a hot emitter that keeps re-latching trips sooner. Strain starts again from 0. One warm re-latch per emitter per 10 s; inside that, it's a quick charge.
    - **Auto re-latch (owner, Dec 29 3:35 PM CT: asked whether re-attach should be automatic). Today the game has none:** a break ends the link and nothing engages again until the crew orders it. My default plan, the owner can change it:
      - **Toggle:** an AUTO RE-LATCH switch per emitter on the Tractor console, on by default for HOLD, PULL, TOW and DOCK, off for PUSH (a push is meant to let go).
      - **When it fires:** the emitter's own link ends as OVERSTRAINED, OUT_OF_ARC, OUT_OF_RANGE, LINE_OCCLUDED or ATTACHMENT_LOST, the emitter is WARM, and the same target is back inside the 45° cone and range within the 5 s window. It re-engages that target in the mode it had, with no charge.
      - **Auto assist:** when it fires, one idle emitter on the same ship that has the target in its cone and range joins on the 1 s quick charge. The console shows which emitter came in.
      - **When it never fires:** the crew released it, POWER_LOST, EMITTER_OVERHEATED, the emitter is offline or destroyed, the target is shielded or protected, the target is gone, or the toggle is off.
      - **Limit, so it can't hold forever:** one auto re-latch per emitter per 10 s. If the same link strains out again inside that time, auto re-latch stays off for that target until the crew engages by hand, and the console says "Can't hold her". Heat carries over, so repeated grabs still trip the emitter.
      - **What players see and hear:** "AUTO RE-LATCH" on the charge bar and the Tractor console, the warm lens firing with a shock ring, and the quick-charge whine for the assisting emitter.
    - **What players see and hear:** a WARM emitter keeps its armour open and its lens glowing low with the rings turning slowly, and the Tractor console shows "WARM: instant re-latch" with the seconds left. A warm re-latch fires with the shock ring but no charge whine.
  - **Power:** the emitter draws its full watts while charging (standard 240 W). Today's power rule still holds: under 25% served for 20 ticks refuses the engage as POWER_LOST.
  - **Cone and range:** the target must stay inside the 45° engage cone and the emitter's range for the whole charge. Leaving cancels it (OUT_OF_ARC or OUT_OF_RANGE) and the charge is lost. The release key cancels it too.
  - **Heat:** charging heats like half force (+5 a tick against the usual -3 cooling). A tripped emitter can't charge.
  - **After the charge:** the beam fires and latches as today, and the 1 s force ramp runs unchanged. Nothing else in the tractor rules changes.
  - **What players see:** the emitter's armour opens in petals, energy streams in off the hull into the lens, three rings spin up in front of it, everything pulls in for a split second, then it fires with a shock ring and a kick. The Tractor console shows CHARGING with a bar and the seconds left. New client state: CHARGING with its progress, sent like the beam state so everyone nearby sees it.
  - **What players hear:** `combat.tractor_charge` (subtitle "Tractor emitter charges"): a rising whine, clunks as the armour opens, crackles, and a pulse that speeds up, then the fire. Heard to 48 m, louder on the ship's own bridge.
  - Shown in the Tow line film on the "Weapons and tractor beams: the new look" page (https://claude.ai/artifact/QaGrXKBw6XU7Ae4SUBwQXC), marked there as planned for the game.
- **Tractor beam game logic, proposed design (owner, Dec 30 1:02 AM on a call: "a new proposed game code", wants an agent to start tonight).** Full state machine in voidcraft/"Voidcraft tractor beam logic - proposed Dec 30.md": OFFLINE, COLD, BOOTING, READY, CHARGING, LATCHING, HOLDING, WARM, CLOSING, TRIPPED, NO POWER; transitions, grade timings, quick start, warm and auto re-latch, auto assist, power and heat per state, console, network, changes from today's code, tests. It replaces the charge-up item above where they differ. Six decisions marked for the owner to confirm. Dec 30 1:31 AM (call): added every state in plain words, auto engage (Manual, Auto group, Auto catch), tractor groups for 1 to 10+ emitters (lead, standbys, sync latch, load share, heat rotation, no cascades, 6 links per target), and the in-game tractor cinematic. Master prompt for Claude Code: voidcraft/"Voidcraft tractor master prompt - Dec 30.md" with voidcraft-tractor-handoff.zip (both pages' source, Blender models and scripts, TRACTOR_LOGIC.md, this plan). Not sent to any agent; the owner starts it.

## Unconfirmed ideas (do NOT build until the owner says yes)
- **UNCONFIRMED, owner not sure yet (Dec 28, 3:07 AM): skill in Damage Control repairs.** Raised on a call while he weighed skill vs easy play for a big multiplayer survival server (loot, mining, planets, PvP). He said to put it on the list marked unconfirmed, "don't know if I want to do it or not". The ideas: goal buttons stay the easy, slow way (drones spread out and waste time), and a skilled player beats them by picking exact parts and splitting drones by hand; a ship has few drones and too few parts, so the skill is deciding what to fix first under fire; drones need parts that players mined, tying repair into loot and the economy; the enemy can see and shoot drones, so you steer them through the safe side of the ship or wait for a gap in their fire; a rushed fix only patches a part and it breaks again on the next hit, while a proper fix takes longer.

## Warp update, Dec 28, 2:15 PM (owner)

**Status now:** the warp session on the owner's PC built Warp, Transwarp and Riptide looks in the real game, each with its own in and out animation and custom shaders. PR #1066 (Warp and fixes) and PR #1067 (Transwarp and Riptide), neither merged. 9 of 10 reported bugs fixed; the random dark screen is not proven fixed (logging added). Warp factors, drive cores, perks, warp scanner, intercept, the slipstream chase and the second galaxy are still NOT STARTED in the game.

**New asks, sent to the warp session (owner's words, Dec 28, 2:15 PM: "Have it do rest new warp blocks all classes for trans warp and riptide add to all endever and new endever ship ... create new scenario like scenario riptide then chase maybe then number of ships and it opens a nice gui to pick what ships ... add ui in helm for chasing into warp"):**
1. Transwarp and Riptide drive core blocks in all five classes (light, standard, capital, supercapital, strategic), per section 9 and B10.
2. Fit both cores to every Endeavour (1 to 5) in the class of its coils, with no lost room, and to the new Endeavour-class ship (the sister ship Resolution, voidcraft/sister-ship) once built. The warp session builds the new ship too.
3. Everything else in section 9 and B10: warp factors 1 to 9, drive perks and downsides, warp scanner, intercept, slipstream chase, then the second galaxy last.
4. A new dev scenario for the chase: for example `/voidcraftdev scenario chase riptide <number of ships>`, which opens a good-looking in-game picker GUI to choose which ships take part.
5. A Helm screen for chasing a ship into warp (pick her, see the catch math, SLIPSTREAM, break in).

---

## Dec 28, 11:23-11:25 PM CT (owner, on a call): Codex Pro build flow

- **Assessment first**, before the plan: compare the bridge demo with the real game and list what the demo is missing, what the game has that the demo doesn't, and what the demo makes up that isn't in the game, each with a short plan. It goes at the top of the plan for the owner to approve.
- **Then the plan**, and wait for his go.
- **Then all the game logic** (sensors and everything else this run owns), with in-game tests, no new screens yet.
- **Then the Tactical screen**, wired to that logic, so he can test every part of the plan from Tactical. Then wait for his OK.
- **Then every other screen.** Full wording: Pro prompt section 0d. Checklist: `Voidcraft Codex Pro - what it builds.md`.
