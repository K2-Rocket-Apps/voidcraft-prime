# USS Aeternum (NCC-2601)

A Strategic-class dreadnought with an arrowhead central hull, two swept wings and separated
engineering plants. The final blueprint is required to contain 150,000–200,000 blocks.
The generator reserves ten deck elevations, twelve dual-reactor plants, four independent
electrical buses, three command bridges, four computer cores, six transporters and two
shuttle hangars. Actual generated counts and connectivity are asserted by tests, not inferred
from this description.

## Electrical operation

- Normal commissioning opens physical cross-ties and checks the published production topology
  for four generated networks.
- OFF disables the supervisory controller. MANUAL reserves switching for the crew.
- AUTO searches surviving physical cross-ties using a counterfactual production allocation.
- COMBAT also increases the priority of eligible tactical loads.
- Manual switching excludes that breaker from the automatic candidate list.
- Automatic switching is bounded, validated against the current published topology and performed
  through the actual breaker state. After stable recovery the controller may reopen ties it closed
  if a production allocation predicts that the loads remain served.
- Engineering displays mode, controller phase and emergency operating counts.

## Verification

From a checkout, using the repository's pinned Java 17 and Gradle wrapper:

```bash
./gradlew build --no-daemon --console=plain
python3 scripts/five-class-dedicated-smoke.py --prepare --ships aeternum
xvfb-run -a python3 scripts/large-hull-visibility-smoke.py --prepare --ships aeternum
python3 scripts/five-class-dedicated-smoke.py --prepare \
  --ships aeternum concordance tempest cosco --out build/reports/aeternum-comparison
```

The test suite includes assembled hull inventory and block count, physical open-tie connectivity,
estimated lift using the block mass table, emergency breaker recovery and manual override tests,
and a production allocation sweep over all 12 individual and 66 paired reactor plant casualties.
The casualty sweep disables reactor components; it is not an in-world explosion or hull-severing
test. The dedicated-server smoke records build time and idle server tick time, not combat
performance or client frame rate. The client witness compares server and client block digests,
active shipyard columns and counts, and captures seven exterior views from actual framebuffers.

## Remaining acceptance evidence

Do not consider the hull release-ready until the actual assembled block count, production pressure
zones, fully powered spawn, catastrophic structural-loss tests, hangar and drone operation,
flight/warp/landing, and live client captures and performance comparison are confirmed.
No live performance result or screenshot is claimed by this document.
