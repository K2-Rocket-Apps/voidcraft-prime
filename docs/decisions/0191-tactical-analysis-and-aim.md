# ADR-0191 Tactical analysis and aim

Accepted for the bridge build on PR #1064. Amends ADR-0003 D5, ADR-0031 and ADR-0039 D7.

## Disclosure

A WEAPONS seat may read the fields a Science observer earns on the same contact at the same
scan depth. This grant goes one way. It gives no Science command authority, no better scan
and no access to another observer's tokens. Named mounts, cells, health bands and weakness
picks come from the observer's own ordered discovery. A missing or revoked index yields
SUBSYSTEM_UNAVAILABLE. A Science mark has to resolve in the receiving seat's analysis too.
An ordinary power order selects generation and storage. A wire is distribution.

## Compatibility

ScienceProjectionCodec v4 transmits the aim kind and argument and rejects v3. Keep the five
TargetSystem ordinals stable. Append generation and storage to SubsystemClass. A save is
different from a live packet. Crew v4 reads the older optional index from v1 through v3 and
rejects restoration of orders that depend on an expired contact.

## Budgets

Allow 1,968 bytes per deep contact and a nine second patrol refresh window. The settled
patrol Tactical mean is 12 KiB/s. Capital stays at 24 KiB/s. Keep the independent patrol
armament rate below 4,096 B/s. Keep the original p95 budgets and a strict 16 KiB per tick.
A Science report and a seat readout take separate ticks. A report too large for a raw frame
uses a bounded zlib frame with a leading 0xff and an expanded limit of 128 KiB. Reject
truncation, trailing data and oversize frames before applying any fields. Raw v4 stays unchanged.

TacticalBandwidthBudgetTest round-trips the saturated patrol and capital examples. Repeated
maximal values compress well. Their measured sizes are fixture results, not general bounds
on entropy or p95 observations. Capture sustained engagement separately.

## Fire control

ADR-0192 assigns fire-control arrays to Tactical. A temporary survey request must terminate
on loss of its seat, target or hardware and must respect a later order by Science. A guided
round carries its solved local point through the launch. Only a believed track can move that
point. No client target coordinates or hidden live transforms may improve a shot.

## Tactical bank impacts

Bank totals remain independent of the four single-shot answers. For a bank shot that
struck a contact known to the firing seat, keep its latest confirmed hull or shield hit.
A later single-shot result takes precedence. Never create a contact from the struck ship.
A late projectile may update the strike only while its original salvo is still retained.

The normal fire-result frame stays at v2. An optional v3 frame carries one additional
40-byte result after the single-shot rows, before the salvo flag. Its sequence belongs
to the firing command and may differ from the latest bank order. Omit it if there is no
salvo or the unused rows cannot accommodate it within the existing packet limit.

## Partial DEEP shield readings

An exact Tactical analysis of a bank with one to five raised regions retains each
reported region ordinal and the mask of those raised regions in the existing exact
scalar. The charge is still in permille. No extra rows are sent. A full bank stays in
ordinal order and a legacy partial reading cannot be assigned to a face. No contact
with zero radiating faces gains a charge or frequency. Science keeps its existing
numbers. A recipient must check the whole mask before treating an absent face as down.

## Observer-facing shield sector

A direct DEEP Tactical observation with a shield charge can carry one six-way
SHIELD_ASPECT bucket. The server casts from the observing ship toward the fitted
shield centre in target-local coordinates. No pose or observer position travels
with it. A missing partition, an observer inside the bounds or a spoof omits it.
Crew and alliance sharing discard this row. The desk uses a fresh tracked reading
only when it can resolve the bank. A shot can hit a different sector, so a
confirmed impact takes precedence for firing progress. This adds no channel or
change to update cadence.

## Focus during survey changes

An extended Tactical part list and the seat's solution can arrive in either
order. Losing a component can shift a reactor into another slot even while the
crew keeps the same order. A slot is meaningful only within its own survey.

Base reports keep the v4 encoding. When a DEEP Tactical salvo resolves an
additional row (16–143), the v5 report uses one byte for that index and two
for the existing per-observer map version (1–1023). This replaces the four
index bytes. The map version identifies the disclosed arrangement, independent
of the component's private identity and revision. No coordinates are added.
The client requires a matching token, version, index and class before pointing
at a row. It follows the disclosed cell across renumbering. A missing or
stale row has no focus mark. Older clients that only support v4 cannot decode
a v5 Tactical report. Update server and client together.

## Polarization in Tactical

A direct DEEP Tactical scan of a visible emitter bank can read whether
polarization is switched on. This says nothing about charge, individual
emitters or whether a given shot will be absorbed. No bank, a hidden ship,
a spoof or an expired reading gives no switch state. The ledger strips it
on sharing. Only SHIELD_ASPECT and HULL_POLARIZATION use contact value
tag 4. Each has a fixed scale in the disclosure matrix, so an unsigned
byte carries its index. Existing fields keep their encoding. Each new row
uses three bytes including its field and tag. A saturated patrol report
uses 10,255 B/s at rest, or 12,255 B/s with the map and reserve.
