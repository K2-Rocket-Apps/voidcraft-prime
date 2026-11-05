# ADR-0155: Personnel sensing: life signs, interior disclosure and pattern locks

- **Status:** **Accepted**, 2026-11-05 (the owner approved the plan in the session that built this record; D-08 and
  D-10 take their recommended defaults). Every threshold and time below is PROPOSED and tuned in playtest.
  Adds contributors under ADR-0031 D3 (a field with no contributor discloses nothing) and amends ADR-0148 D9's single
  purpose of `ShipOccupancy`.
- **Plan:** section 10. Phase T0 ([#570](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/570)); implemented in T10
  (#580). Placeholder: ADR-T4.

## Context

`KnowledgeField.CREW_COUNT` and `INTERNAL_LAYOUT` exist (DEEP, SENSORS role) but have no contributor, so they disclose
nothing (`PhysicalTruthAssembler`). `ShipOccupancy` already knows which ship and compartment each player is in, but
ADR-0148 D9 scopes it to stealth visibility.

## Decision

1. **Truth source.** `ShipOccupancy` may also serve personnel sensing, through a domain port `OccupancyPort` (domain
   may depend only on model; the occupancy class lives in application).
2. **Four levels.** L1 `LIFE_SIGNS_PRESENT` (existence, BETTER); L2 `CREW_COUNT` (exact, DEEP) plus
   `LIFE_SIGN_REGIONS` (banded, by thirds of the hull's length and upper/lower half, DEEP); L3 `PERSONNEL_TRACKS`
   (DEEP plus a transporter scan lock held 3 s, within range, only in disclosed compartments; positions quantized to a
   2-block grid, at most 2 Hz, with measurement age); L4 a `TransportLock` on one person (an L3 track held 2 s, no
   scrambler at full effect, no inhibitor). New fields are appended to `KnowledgeField` and `DisclosureMatrix`.
3. **Interior disclosure.** A contact's compartment is disclosed to a side when that side has a recon beacon in it or
   had crew stand in it this incarnation; when it is exposed to space and in line of sight; or when a DEEP scan with a
   transporter lock held 10 s reaches it within 6/10/16 blocks (by core grade) of the observed hull face, minus
   polarized sections. Disclosure sends the compartment id, label class, a 2-block floor grid and server-chosen slots,
   never its blocks.
4. **Loss.** Raised crossed regions drop tracks to L2; MODERATE jamming or worse removes L3 and L4; inhibitors (T11)
   and polarized sections remove L3 there; a cloaked ship is not a contact. A lost track freezes and greys out.
5. **Identity.** Names only for one's own side or allies and for paired communicators of one's own side; hostile
   individuals are "LIFE SIGN n".

## Verification

`PersonnelSensingDisclosureTest` checks every packet a hostile observer receives for undisclosed positions and names.
