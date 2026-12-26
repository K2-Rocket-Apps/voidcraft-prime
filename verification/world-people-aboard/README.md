# People and things aboard ships, and on Luna and Mars

`scripts/people-aboard-smoke.py` is the live check for ADR-0079 Amendment 6, ADR-0107 D4, ADR-0170 A8 and ADR-0176 D6.
It copies a harness into the source tree for one run, takes it out again, and prints PASS or FAIL for each check. A run
counts only when it exits 0. Run nothing else under Gradle in the same checkout meanwhile.

The game is started with `-Dfabric.debug.disableModShuffle=true`. A development game otherwise shuffles its mods, and
whether Fabric's end of tick or Valkyrien Skies' comes first decides where the server has a held player. The order used
is the one players get.

The hulls are built 150 km from Sol, in the Cradle's sheltered zone (ADR-0180 Amendment 1). At the origin of
`voidcraft:space` the heat breaks a bare hull's gravity generator within seconds. A run whose cases could not be played
fails; `scripts/test_people_aboard_smoke.py` checks that on every build.

```bash
python3 scripts/people-aboard-smoke.py server                 # about 5 minutes
python3 scripts/people-aboard-smoke.py server --cases 9       # one case
python3 scripts/people-aboard-smoke.py client                 # one real client under Xvfb
python3 scripts/people-aboard-smoke.py client --largest-ship  # and one held player's step timed aboard the USS Cosco
```

## Server: `PeopleAboardWitness.java.txt`

A dedicated server. Its players are real `ServerPlayer`s on in-memory connections. They join through the player list,
answer keep-alives and teleports, and send the packets a client sends, from where a client three ticks behind thinks
the ship is.

| Case | What it does |
|---|---|
| 14 | Times a 10-block fall of an item, an arrow, TNT, a boat, a minecart, a snowball, an experience orb and a falling block in the Overworld, on Luna and on Mars. |
| 10 | Uses a bed on Luna, on Mars, in space and in the Overworld, and reads what the player is told. |
| water | Stands two survival players in a shaft of water for 420 ticks, one in a suit and one without. Then takes the field emitters out of a Strake, shoots a hole in her, puts water into it and gives her the emitters back; when a breach field has closed the hole, puts water beside it. |
| 19 | Turns a ship and has one player build into another and into a cow, and beside them. Again at 100 m/s, twenty times. |
| 17 | Puts one crash pulse through the crew effects hook with a cow aboard and a cow outside. |
| 12 | Sprints for 10 s at 0 and at 100 m/s, held by a field and not. |
| 15 | At 100 m/s: drops an item, shoots an arrow, dies. Six times: logs out, has the ship flown 5 km away and rolled, logs in. Then logs out and in while she flies on at 3, 30 and 100 m/s, with a client that needs three seconds to load her and answers every move meanwhile. |
| lift | Puts a held player down in a berry bush five blocks away, waits, then has them take one step in it. |
| world | Logs out aboard, has `/voidcraftdev ship overworld` take the ship away, logs in, and looks again after five seconds. |
| 9 | Crosses down to the Overworld and back up to space, with a snow layer laid on the deck at every stage. |

## Client: `CrewObstacleTour.java.txt`

One real client with its own world. A player her gravity holds walks with the forward key into a stone boulder, the
wall of another ship and a boat, on a deck turned 30 degrees and rolled 10. Every tick a separate box test (JOML's)
asks whether they are inside it. Then they walk and jump on iron, soul sand, honey, slime and through cobwebs. Last she
is rolled 75 and 180 degrees, and they take one point of damage, take another in the middle of a jump, and stand on
magma: each must hurt, and none may move them along her deck.

The cost is the time of the client's whole step for one held player, replayed 4,000 times from one place.

## Results, server (2026-12-23, Linux, dedicated server)

After: `server` gives 52 passed, 0 failed, with develop's environment engine merged in. The "before" runs are from
2026-12-22.

| Case | Before | After |
|---|---|---|
| 14 | An item falls 10 blocks in 24 ticks on Earth, on Luna and on Mars; every kind the same as on Earth | 24, 67 and 41 ticks; every kind slower on Luna and Mars |
| 10 | Luna and Mars: nothing said | "You can't sleep on this world" |
| 19 | Built into the player, their head and the cow | Refused; beside them still allowed; the same at 100 m/s |
| 17 | The cow aboard: no effect, full health | Knocked down, 7.5 of 10 health; the cow outside: nothing |
| 12 | Exhaustion of 10 s of sprint: 5.60 at rest, 195.83 held and 295.68 not held at 100 m/s | 5.57 in all four |
| 15 | After a second at 100 m/s the item is 95 blocks away and the dead player's 97; logged in 4,836 blocks from their place | 3.3 and 0.7 blocks; 0.00 blocks at worst in six |
| 9 | Snow at `PREPARING`: quarantined, server stopped | Completes both ways; her blocks do not change from `FENCED` to `DESTINATION_READY`, and do again after |

Run again on 2026-12-26 (a1c873f88, with develop merged once more and the logins under way added): 51 passed, 4 failed.
All four were faults of the check, and are corrected since:

- `loose-sprint-costs-the-same`: 51.46 at rest and 296.91 at 100 m/s. The runner without a field was the one who had
  just logged out held, so the server kept them at that place until their client answered, which this one never does.
  Somebody else runs now.
- `who-logs-in-while-she-flies-at-3`, `-30` and `-100`: 0.00 blocks from their place at worst, but "not held for 40
  ticks". Those were the 40 ticks in which their client is not listening yet and cannot be told. The check now asks
  whether the server keeps them, and counts from the moment their client listens.

Run once more the same day (db348044b), behind the ship engine's interfaces, with the water and weather fixes merged and
the `water` case added: 60 passed, 0 failed.

| Case | Result |
|---|---|
| water, a suit | Full health after 420 ticks under water, 2,599 of 3,000 ticks of air left; without a suit 8 of 20 health and no breath |
| water, a flooded hole | One cell shot away and full of water; a breach field closed it 20 ticks after her three emitters came back, and stayed with water beside it |
| 12 | 5.57 held and not held, at rest and at 100 m/s |
| 15 | Logins at 3, 30 and 100 m/s: 0.00 blocks from their place at worst in 5 s, kept in every tick |

A separate rig, which is not kept here, played `lift`, `15` and `world` with this harness's own code on 2026-12-26 in three
boots; the script itself has not been run since the two cases came in.

| Case | Before | After |
|---|---|---|
| lift | 19.3 of 20 health in the bush (5eece96d8, where only Voidcraft's own pass knew of lifts) | 20.0; 19.3 after the step |
| world | Logged in at her place in the Overworld, in `voidcraft:space` | 0.00 blocks from where they logged out, also after five seconds |

It also stopped the server with two players aboard at 30 m/s and started it again. Who came back while she was still in
space stood 0.00 blocks from their place. Who came back after a pilot had taken her down to the Overworld woke where
they were saved and was put aboard within the second. But she fell on without them: 383 blocks after seven seconds. They
are kept aboard since; `PlanetRuntimeStopTest` covers that, and no server has played it yet.

Two causes were found only by these runs. Snow laid before the fence moved her centre of mass, and the crossing was
quarantined for that. Held crew were placed before Valkyrien Skies moved its ships, so the server had them 5.00 blocks
behind her at 100 m/s.

## Results, client (2026-12-23, Linux, Xvfb, software rendering)

After: `client` gives 10 passed, 0 failed. Before: 2 passed, 8 failed.

Run again on 2026-12-26 (a1c873f88): the same 10 passed. The two after them could not be played: `hurt` and `cost`, "her
gravity did not take the player". The check rolls her 75 degrees and then used `/tp` with a cell of her deck, which puts
an upright player's feet there and their eye beside the deck, out of the field's reach. It names the point for the eye
now.

Run three times more the same day, behind the ship engine's interfaces. The second run played `hurt` alone and wrote
down every change of the player's motion; the third is after the correction. Blocks from their place at worst:

| Check | db348044b | 048366e6b, `hurt` alone | f28cf9122 |
|---|---|---|---|
| One point of damage at roll 75 | 0.17 | 0.16 and 0.17 | 0.00 |
| The same in the middle of a jump, along her deck | not played | not played | 0.01 |
| Three seconds on magma at roll 75 | **0.51, over the limit of 0.5** | **0.51 and 0.52** | 0.00 |
| A blow and magma at roll 45 | not played | 0.00 and 0.01 | not played |
| All of them at roll 180 | 0.00 | 0.00 | 0.00 |

The first run gave 13 passed, 1 failed, and the last 16 passed, 0 failed. Two faults were behind the 0.51, both in the
server's copy of the player and both only on a ship that leans far: vanilla dropped small motion along the world's axes,
which kept 0.02 blocks a tick along the deck alive for good, and gave the copy a jump up the world's axis (ADR-0079
Amendment 6, "The server's copy"). The check of the jump does not ask whether they were still in the air when the blow came.

A separate rig, which is not kept here, played the same in a real client:

- 2026-12-23 (b49e4a84c): one point of damage at rolls of 45, 60, 75 and 180 degrees and a pitch of 60. Held for 60 of
  60 ticks each time, 0.04 blocks from their place at most. Magma, a berry bush, fire and a wither rose hurt them level,
  at 30 degrees and upside down.
- 2026-12-26 (a1c873f88): 14 logins aboard while she flies at 0 to 100 m/s, some of them turned, upside down or
  spinning. Held in every look for nine seconds, and at their place in the last look every time.

| Check | Before | After |
|---|---|---|
| Walks at a boulder for 45 ticks | Inside it for 19, stopped by nothing | Inside it for 0, stopped for 21 |
| Walks at another ship's wall | Inside it for 8 | Inside it for 0, stopped for 16 |
| Walks at a boat | Stopped by nothing; inside it for 3 in one run of three | Inside it for 0, stopped once; then the boat is pushed along |
| Walks on iron, soul sand, honey, through a cobweb | 0.216 blocks a tick on all of them | 0.216, 0.125, 0.125, 0.025 |
| Jumps on iron and on honey | 1.25 blocks from both | 1.25 and 0.38 |
| Falls 2.9 blocks onto slime and onto iron | 0.00 blocks up again from both | 2.10 and 0.00 |

### What one held player costs the client

The time of the whole step in microseconds, 4,000 times from one place, one run each on a shared four-core machine. No
other game ran beside it; a light build may have. A client tick is 50,000 microseconds, and a client does this for its
own player only.

| Where | Before | After |
|---|---|---|
| The harness's small deck | p50 2.4, p99 11.8 | p50 9.9, p99 27.1 |
| The bridge of the USS Cosco, the largest ship | not measured | p50 41.8, p99 75.0 |

The "before" run aboard the Cosco built no ship: wild animals had wandered into every place the sandbox tried, so it
refused to start, and the run ended by its time limit. That can happen to any `--largest-ship` run; start it again.

A `/tp` onto a deck is undone now and then: a ship motion packet the client sent before it arrives after it, Valkyrien
Skies puts the server's copy of the player back where the packet says, and the field takes them there. The harness logs
that and asks again. It was so before these changes and is not fixed here.
