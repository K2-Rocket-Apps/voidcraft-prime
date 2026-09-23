# ADR-0052: The conformal tactical overlay, and what each `IFF_RELATION` bucket means

- **Status:** **Proposed**. It adds no wire field, no precision, no packet and no command. The
  conformal overlay is a client-only presentation of the existing per-observer Science report. The one
  contract it fixes is the meaning of the four buckets of the existing `IFF_RELATION` field. Proved by
  `IffRelationTest`, the `dev.voidcraft.client.hud` tests, `TacticalOverlayPanelTest` and
  `ContactPlotPipelineTest` on every `./gradlew build`.
- **Decision date:** 2026-09-22
- **Owner:** [Issue #216](https://github.com/CrazyMan28/voidcraft-prime/issues/216), part of #214
- **Prerequisites:** [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0031](0031-per-observer-sensor-knowledge-and-disclosure.md),
  [ADR-0040](0040-target-locks-guidance-quality-ewar-and-bounded-spoofing.md),
  [ADR-0041](0041-decoys-in-the-contact-stream-and-per-observer-jamming.md),
  [ADR-0045](0045-bridge-readout-channel-and-role-scoped-console-disclosure.md)

## Context

Issue #216 draws each contact the seat holds at its believed position in a view: a bracket coloured
hostile, friendly or neutral when the relation is disclosed, and UNKNOWN when it is not.

`KnowledgeField.IFF_RELATION` has been in `DisclosureMatrix` since #34. It is a coarse field of
`DisclosureMatrix.COARSE_BUCKETS` (four) buckets at `BETTER` and `DEEP`. Nothing ever said which
bucket is which side. The tactical plot (#164) therefore drew a disclosed relation as a bare
`IFF 3/4`, and the issue asks for colours.

No server path produces the field today: `TruthReduction` reduces it from a ship's declared scalars,
and no truth contributor declares one. (Issue #224 later added the producer, following this ADR's bucket
order: [ADR-0053](0053-iff-relation-from-observed-conduct-and-fire-control-lead.md).)

## Decision D1: name the four buckets in `voidcraft-model`

`dev.voidcraft.model.sensor.IffRelation` is `HOSTILE`, `SUSPECT`, `NEUTRAL`, `FRIENDLY`, in bucket
order 0 to 3:

- **The order.** Most to least threatening, so "a lower bucket" never reads as "friendlier".
- **Why these four.** They are the standard identities a crew needs at a glance, and they fill the
  existing scale exactly.
- **Unknown is not a value.** An undisclosed relation is absent from the projection, `IffRelation.of`
  returns empty for it, and every display draws UNKNOWN. A bucket on any other scale is read as unknown
  too, never guessed onto the four.
- **Where it lives.** `voidcraft-model` is the one module the server's reduction and every client
  share, so a future producer and every display read the same mapping.

**Why it is hard to reverse.** Once a producer ships, bucket indices are on the wire and in saved
knowledge. Reordering them later would silently recolour every contact.

**Why no new field.** ADR-0003's budget is unchanged: the field, its precision and its bucket count
are exactly what #34 approved. This decision gives the existing values a name.

**Producing the field is out of scope.** It means deciding what a ship's believed allegiance is and
disclosing it, which is sensor work Issue #216 excludes. Until a producer lands, every contact is
UNKNOWN on every surface, which is the honest reading of what the seat is told.

## Decision D2: `ConsoleState.NEUTRAL`

A neutral contact gets its own console state and colour. `NORMAL` is drawn in the `FRIENDLY` colour,
so reusing it would make a neutral read as a friend. Like the other non-severity states, it has a
colour-safe variant and a text cue (`o`). The overlay also prints the relation as a word on every tag,
so no relation is told by colour alone.

## Decision D3: the overlay is one engine-agnostic decision and one renderer

The decision is `TacticalOverlay.compute(ViewPose, OverlayContacts, AccessibilityConfig, roundSpeed,
tick, OverlayFrame)`:

- **Engine-free.** It lives in `voidcraft-client` and names no engine type.
- **Inputs.** It reads the Science report, decoded once per report by `OverlayContacts.of`, and a view.
- **Output.** It writes pooled marks and allocates nothing.
- **The renderer.** `TacticalOverlayPanel` in `voidcraft-adapter-fabric-client` draws them.
- **Other surfaces.** The seated Tactical view builds its view from the game camera. The viewscreen, the
  glass and the gunner sight (#214's siblings) build theirs through `ViewPose.onShip` from
  `VsClientShipTransforms.renderShipToWorld`.

`docs/tactical-overlay.md` records what each mark means about knowledge.

## Consequences

- **The plot.** The tactical plot still shows `IFF n/4`. Bringing it in line with the overlay is a
  small follow-up, and harmless until a producer exists.
- **A future producer** must disclose relations with `IffRelation.bucket()`, and `IffRelationTest`
  pins the order.
