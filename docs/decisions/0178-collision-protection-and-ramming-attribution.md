# ADR-0178 — Collision protection and ramming attribution

Status: accepted for Issue #670 (C3). Builds on ADR-0067 D6 (unclaimed ships), ADR-0123 D4 (match sides),
ADR-0160 (survival ownership), ADR-0169 (contact episodes) and ADR-0177 (contact damage ingress).

## Context

Before this record, every contact damage request was refused: `DamageClaimRegistry.evaluateContact` answered
`COLLISION_POLICY_UNCONFIGURED` for every ship. Weapon claims say which *actor* may hit a ship. A collision has no
actor; it has another body and a motion. A claim's entitlement list cannot answer "may this ram hurt her?".

## Decision

1. **Responsibility is measured, never nominated.** `ContactSource` carries a `Responsibility` from the damaged
   ship's point of view: `TARGET`, `OTHER`, `BOTH`, `NEITHER` or `UNKNOWN`. `ContactResponsibility` derives it
   from the witness alone: each body's own pre-contact point velocity along the contact normal (B to A), clamped at
   zero. A body whose share of the closing speed is at least 25% drove the contact. Terrain contacts are always
   `TARGET`. A decoded or unmeasured contact is `UNKNOWN`, which counts as "she did not drive it" (fail closed).
2. **The policy** (`DamageProtectionPolicies.contact`), in order:
   1. no other body, or the ship herself: refused, `COLLISION_SOURCE_INVALID`;
   2. terrain: allowed;
   3. a match ship: the other must be a match ship (`NOT_IN_MATCH`), ramming must be on
      (`COLLISION_RAMMING_OFF`, `-Dvoidcraft.match.ramming=off`; on by default), and the other must be of the
      other side (`FRIENDLY_FIRE`);
   4. a ship outside the match struck by a match ship: refused, `NOT_IN_MATCH`;
   5. she drove the contact (`TARGET` or `BOTH`): allowed. A ram always crushes the rammer;
   6. both ships have the same survival owner: allowed;
   7. she is protected (a file or scoped claim names her, she has an owner, or unclaimed ships are protected) and
      she did not drive it: refused, `COLLISION_NOT_RESPONSIBLE`;
   8. otherwise allowed.
3. **A protected hull is rigid.** `ShipCrashDriver` asks the same policy (`Damage.protectedFrom`) before it splits
   an episode's work. A refused hull presents an unyielding front, so the responsible hull takes the whole split.
   If both are refused nothing is crushed and the episode finishes. Admission and commit still ask the policy
   again, so a claim change between split and commit refuses the slice.
4. Owners are read through `DamageProtectionRuntime.useOwners`, installed from the survival ownership book.
5. **A towed ship answers for her tug.** `TractorSystem.tugsOf` names the ships holding her by an unbroken tractor
   link (`DamageProtectionRuntime.useTugs`). A tug that is the other ship of the contact, or that has her own owner,
   is ignored: she cannot be blamed on herself. With any other tug she did not drive the contact whatever her own
   velocity: struck terrain refuses her damage when she is protected, and in a match her side is decided by the
   tug's. Before step 2 of the list above.

## Consequences

- A grief ram on a protected ship damages only the rammer.
- Head-ons between protected strangers damage both, because both drove the contact.
- Towing a protected stranger into a cliff or another hull does not crush her. The other hull is crushed only
  when she herself drove the contact.
- An invalid claims file still refuses every contact (`CLAIMS_FILE_INVALID`).

## Verification

`CollisionProtectionPolicyTest` (the matrix), `ContactResponsibilityTest`, `DamageProtectionRuntimeTest`, and
`ShipCrashDriverIntegrationTest.aProtectedHullStruckByARammerStandsRigidAndTheRammerTakesTheWork`.
