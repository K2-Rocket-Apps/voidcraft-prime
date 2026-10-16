# ADR-0127: Canonical Valkyrien Skies active-chunk serialization

- Status: Proposed; implementation and pinned-runtime qualification in Issue #494, pending merge.
- Date: 2026-10-15.
- Owning issue: [#494](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/494).
- Implementing PR: [#498](https://github.com/K2-Rocket-Apps/voidcraft-prime/pull/498), targeting `develop`.
- Amends ADR-0001/ADR-0002 only for the adapter-scoped mapper hook below.

## Context and root cause

The Strake's client held all 10,782 blocks but only 40 of the server's 42 active chunk columns.
Two solid columns were excluded from VS's render list. The old tour left and returned to reload
the ship, masking the defect. Manual remeshing could not add columns absent from that list.

The pinned core serializes `ShipActiveChunksSet.chunkClaimSet`, a Fastutil hash set, as an array
in its iteration order. `Es` initializes its delta sender with the server's serialized tree.
A create packet reconstructs that set on the client; `Er` initializes its delta receiver by
serializing the reconstructed set again. Different hash-table capacities give different orders
for equal membership. The following positional JSON patches consequently edit different columns.

A qualification fixture uses the actual pinned create mapper, initial/delta mappers and `Fs`/`Fr`
wire codec: the assembly plate's 12 columns grow to the measured Strake footprint's 42. It loses
exactly the photographed columns, `(-1791871,768127)` and `(-1791873,768127)`, yielding 40.
Both frequent and batched updates must preserve exact membership, not merely its count.

## Decision

1. Serialize the existing active-set schema as `{chunkClaimSet:[...]}`, sorting the packed longs.
   Use the public VS interface and VS's existing coordinate packing, preserving schema and meaning.
   The existing deserializer remains in use. No blocks, physics, authority or interest rules change.
2. Register the serializer during the pinned `VSJacksonUtil.configureMapper(ObjectMapper)` method,
   before any mapper caches a ship serializer or creates a delta baseline. A required common mixin
   runs on both logical sides; the client and server must have this mod version. A required injection
   fails startup when a dependency change invalidates the hook.
3. Permit that single implementation-class target only in `voidcraft-adapter-vs`. No implementation
   object is fetched or exposed. Gameplay still reaches VS only through the Ship API. Adapter tests
   additionally qualify the pinned set and four exact delta-codec classes; sibling implementation
   packages remain prohibited. Test helpers use reflection only to accommodate mismatched generic
   signatures in the pinned obfuscated jar, not to discover arbitrary engine internals.
4. Copy into an owned primitive long array during serialization. Work is O(active columns log active
   columns), in the existing serialization pass; no hull scan, new tick loop, new packet or timer.
   The fixture and live runs record the actual columns and machine. This is a correctness change;
   no performance improvement is claimed.

## Strake combat correction

The tube at `(0,4,47)` was buried behind the nose conduit and plating. Primary Launch bypassed the
bank's own-hull interlock, so the old test passed while Tactical TORPEDOES and ENGAGE ALL refused it.
Place it beside the beam at `(1,4,52)`, with a conduit at `(1,4,51)`. Route the beam, then refresh
the blueprint router's powered set so it includes that branch before routing the remaining loads.
Keep the magazine fit, component grade, safety check and resource rules. Validate the complete
muzzle ray and launch through the real crew salvo command.

Endeavour's beam, tube and shields are also STANDARD; only its additive phasers and tractor are
LIGHT. A larger block count alone is not a stronger frontal weapon or shield. Controlled combat
must compare equal charge and crew policy and report the actual outcome.

## Qualification and limits

`VsActiveChunksSerializationTest` characterizes the unpatched loss and proves identical create
baselines, exact membership under six update schedules, late join, a replacement receiver after
unload, repeated updates and removal. The real-client witness shows fresh Strake, Tempest and Cosco
without leaving, reconnecting or remeshing, with Endeavour as a control. Their block-coordinate/state
hashes and active sets match the server. Disabling only this hook reproduces the original two missing
solid columns. Two headless dedicated-server boots qualify common-side class loading and shutdown.
See `verification/issue-494-large-hulls/` for the final execution record and photos.

Existing worlds require no migration. Existing blocks and saved ship identities are unchanged.
The tube correction belongs to newly built Strake blueprints; a persistent older hull keeps its
player-owned blocks. Rebuild that developer spawn, or move its tube/feed to the documented cells.
Mixed patched/unpatched peers have different baseline order and are not qualified. Pin upgrades
must requalify the actual protocol and this narrow hook, rather than treating these obfuscated
codec names as supported APIs.
