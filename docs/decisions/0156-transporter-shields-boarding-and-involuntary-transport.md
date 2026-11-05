# ADR-0156: Shield transport windows, inhibitors, scramblers, boarding and involuntary transport

- **Status:** **Accepted**, 2026-11-05 (the owner approved the plan in the session that built this record; D-07, D-11,
  D-12, D-13, D-14, D-15, D-18, D-22 and D-24 take their recommended defaults). Every number is PROPOSED and tuned in
  playtest, except the involuntary warning floor of 48 ticks, which is fixed. Amends ADR-0123's match rules for boarding.
- **Plan:** sections 11 and 12. Phase T0 ([#570](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/570)); implemented in T4, T11 and
  T12 (#574, #581, #582).
  Placeholder: ADR-T5.

## Decision

1. **Path rule.** A beam's segment (source slot to destination slot, world space at the evaluation tick) is checked
   with `ShieldBoundary.externalCrossing` for the source exit, the destination entry and every intervening ship found
   by `ShipSegmentSweep` over `ShipLocatorPort.shipsIntersecting`. A crossed region blocks when enabled, not collapsed
   and charged, unless it is in a window opened for this operation. P7 recomputes it with the commit tick's frames.
2. **Transport windows.** `voidcraft:shield.open_transport_window(region, ≤ 200 ticks, operation)` in the SHIELDS
   domain: Tactical, or the Conn on a single-seat ship; the Captain only by claiming Tactical; the Transporter role
   sends a request that Tactical approves. A per-ship toggle auto-approves same-affiliation windows (default ON
   in the sandbox and OFF in matches, the plan's D-07 recommendation; the plan's walkthrough phrase "outside
   matches" is superseded). A new method, `ShieldPowerSystem.setRegionEnabled`, stands one region down for
   real (weapons pass through it). The window's close raises the region through the same check the shield-enable
   handler makes (`ShieldRaiseGate.deferRaise`, today applied only in `ShieldEnabledHandler.apply`), so a raise during
   stealth is deferred exactly as Tactical's would be. A window is open only
   for its own operation; a hostile transport through it is blocked.
3. **Inhibitors** cover compartments (their own plus 0/1/2 adjacent by grade), modes `OFF`/`HOSTILE_ONLY`/`LOCKDOWN`;
   the same predicate decides marker colour and the P7 check. **Scramblers** (off-hand) multiply a hostile lock on the
   holder by 0.4 and cap it below stable.
4. **Boarding** is allowed only when the rules allow it for the pair of sides (`OFF`/`OPPOSING_SIDES`/`ON`; Fleet
   Battle `OFF` until playtested, sandbox `ON`, otherwise `OPPOSING_SIDES`; reactor rooms are `no_transport`), every
   crossed region is down, the destination is a disclosed marker evaluated GREEN (or AMBER with the operator's
   acknowledgement), no inhibitor covers it and the source is not inhibited. Boarding grants a position only: never console
   access (`NOT_CREW`), block rights (`MatchBlockGuard`) or ownership (issue #398).
5. **Involuntary transport** is a separate kind with its own command, disabled by default and forced off in the Fleet
   Battle alpha and in the casual and sandbox defaults. It needs a Captain authorization within 60 s, an L4 lock, the
   crossed regions down at both the target and the destination, no inhibitor, a scrambler not at full effect, a
   buffer, and a target within 50% of the core's range. The target is warned (HUD, sound, visible shimmer, crew alert) and the commit comes 64 ticks later by
   default; the code refuses any configuration below 48 ticks. Destinations: a brig receiver; an exterior slot only
   if the target is suited; vacuum only with `involuntary_vacuum` on. Each attempt grants the target 60 s of immunity; a
   brig receiver holds its prisoner for 60 s.
   The transporter applies no damage.
6. **Damage during a charge** does not abort (no escape button); a death does. **Lock thresholds:** stable at 0.75 or
   more, unstable 0.60–0.75 (emergency recall only), refused below 0.60. **Own cloak:** no transport out of it in v1.
7. **Conn and transporters.** The single-seat Conn role is granted the `TRANSPORTER` domain by this decision, as
   ADR-0147 and ADR-0148 granted AUTOMATION and DEFENSE.
