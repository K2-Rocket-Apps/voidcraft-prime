# Issue #135 network bandwidth — the companion note `README.md` points to

Measured by `CascadeNetworkBudgetTest`
(`modules/voidcraft-bootstrap/src/test/java/dev/voidcraft/bootstrap/cascade/CascadeNetworkBudgetTest.java`),
the same 452-tick scripted cascade and the same shipped packet codecs Issue #110's own measurement
used. Raw output: [`evidence/network-measurements.txt`](evidence/network-measurements.txt).

## Per-observer bandwidth with all six stations crewed

Issue #110's own table did not include a `tactical`, `science`, or `captain` seat, because those
three roles were not crewed in the cascade scenario at the time — its own README named that gap
explicitly ("those three roles are not currently crewed in the cascade scenario"). This closes it:
`CascadeClients` now seats a Tactical, a Science, and a Captain officer alongside the pre-existing
Helm, Engineering, Damage Control, and its relief, so the same run now crews all six bridge roles at
once. Tactical's seat reads a real shield bank (the port emitter `installMounts()` already mounts,
so `TacticalStationProjection` was never an omitted placeholder for that seat); Science's and Damage
Control's real detail — a sensor array and a standing repair work order — were added to the fixture
for this measurement specifically, so their rows below are a seat receiving live detail rather than
an entitled-but-empty list.

`allSixBridgeRolesCrewedStayUnderTheTickCeiling` prints one `issue-135 network client=...` line per
seat and asserts every seat's peak-tick bytes stays under ADR-0003's ceiling; the byte and readout
counts below are read directly off that line, `bridgeBytes`/`decompressionBytes`/`peakTickBytes`
matching the pre-existing `issue-31 network client=...` line's own totals for the same seat:

| Client | bridge bytes | readouts | decompression bytes | peak tick bytes (all channels) |
|---|---:|---:|---:|---:|
| helm | 1,488 | 4 | 0 | 372 |
| engineering | 4,150 | 6 | 0 | 719 |
| damage-control | 2,742 | 6 | 19,348 | 616 |
| relief | 2,742 | 6 | 19,348 | 616 |
| tactical | 3,384 | 8 | 0 | 471 |
| science | 1,272 | 4 | 0 | 318 |
| captain | 1,232 | 4 | 0 | 308 |
| observer | 0 | 0 | 0 | 48 |

**Every seat's peak-tick bytes stays under ADR-0003's 16 KiB (16,384-byte) hard per-observer tick
ceiling, by a wide margin.** The busiest seat measured, Engineering at 719 bytes, is 4.4% of that
ceiling; the new Tactical/Science/Captain seats sit at 2.9%, 1.9%, and 1.9% respectively. This is
asserted, not merely reported: `allSixBridgeRolesCrewedStayUnderTheTickCeiling` fails if any seat's
`peakTickBytes()` reaches the ceiling.

**Mean and p95, derived from figures the existing test already prints.**
`bytesPerClientAreBoundedAndScopedToEntitlement` (unchanged by this work, and itself extended to
every new seat automatically because it loops over every connected client) already computes a
per-tick byte percentile for every seat — `perTickP50Bytes`/`perTickP95Bytes`/`perTickP99Bytes` in
`evidence/network-measurements.txt`'s `issue-31 network client=...` lines — but it reports those in
bytes-per-tick, not the bytes-per-second ADR-0003 D6's budgets are stated in. Rather than invent a
new conversion, this uses the one this repository already states for exactly this purpose — ADR-0003
D4, on the allocation-rate budget: "the rate must equal the per-tick figure times 20" (Minecraft's
fixed 20 ticks per second). "Mean" below is the printed `totalBytes ÷ ticks × 20`; "p95" is the
printed `perTickP95Bytes × 20`; both then converted from bytes/s to KiB/s:

| Client | mean (KiB/s) | p95 (KiB/s) |
|---|---:|---:|
| helm | 0.066 | 0.000 |
| engineering | 0.181 | 12.598 |
| damage-control | 0.957 | 2.598 |
| relief | 0.957 | 2.598 |
| tactical | 0.148 | 0.000 |
| science | 0.057 | 0.000 |
| captain | 0.055 | 0.000 |
| observer | 0.002 | 0.000 |

**Everything measured stays under ADR-0003's budgets.** Against the L-Capital tier's 24 KiB/s mean
and 64 KiB/s p95: the busiest mean, Damage Control/relief's 0.957 KiB/s, is under 4% of the mean
budget, and the busiest derived p95, Engineering's 12.598 KiB/s, is under 20% of the p95 budget.
Every other seat's p95 is 0.000 KiB/s outright — the interval gate and the display-precision
comparison this coordinator applies mean most seats' readouts changed on too few ticks in this run
for a P95 sample to land on a non-zero tick at all. Nothing here is close to any of ADR-0003 D6's
three numeric budgets this measurement can check.

**What this measurement does not check.** ADR-0003 D6 also names a 1,024 interest-set maximum
(L-Capital) — how many other ships or entities one observer tracks — which is a different quantity
from this channel's own byte count and is not something this harness's eight clients, each entitled
to exactly the one ship they are seated on, exercises either way. And, carrying forward the same
qualification Issue #31 and Issue #110 both already state: these are Voidcraft's own payload bytes,
excluding the roughly 26-byte vanilla custom-payload frame `voidcraft:bridge_readout` adds per
delivery and any Valkyrien Skies transform traffic; no `ref-server` is registered, so this is a
contract-level bandwidth reading rather than a budget verdict against reference hardware.
