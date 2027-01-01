# ADR-0195. Personal shield contacts and paid recovery

Proposed for #1080, with qualification tracked by #1081. Extends ADR-0149 and ADR-0027.

A projector is one stack with its own milli-EU cell, field reservoir, heat and absolute overworld
game-time deadlines. An equipped session is a server lease on the actual stack. Removing it drops
the lease. A fresh activation spends 5 EU. At 20 Hz the cell spends 50 milli-EU per active tick
and transfers up to 250 milli-EU to the shield after 60 quiet ticks. Only whole EU are offered to
integer damage plans. A collapse locks recovery for 120 ticks. Cooling follows the rifle's one
heat per tick and 100/40 hysteresis. Two heat per absorbed EU makes sustained bursts costly.

An incoming ray samples the near ellipsoid root independently of the personnel box. Both contacts
compete with the same world and hull cutoff. An inside origin contributes no field contact.
A field share uses the existing personnel ledger, carries the device identity and surface point
and is applied through the same port as the body at commit. No barrier entity, extra health,
new weapon damage table, or transporter policy. Physical vanilla damage uses the existing
0.6 HP/EU conversion before armour. Internal, environmental and Voidcraft damage bypass that bridge.

The client sends only an action. The server validates the hands, session and deadlines. Only
tracking viewers entitled to see the holder receive visual cues. The HUD belongs to the wearer.
The model and shell share the held-weapon and ship plasma passes. No new ship-engine imports.
Lumen has no console action here. Equipment use requires the individual player's hands.

Release requires dedicated evidence, conservation and rollback tests, observer and lifecycle
abuse checks, scale measurements, independent review and the normal merge gates.

## Transaction and exposure rules

A synchronous segment offers energy in increasing entry order. A rejected contact leaves
the full offer available to the next one. Hull plans carry the device identifier, position
and sampled capacity. The server checks that balance again at commit and reserves each
field debit before issuing the hull mutation. Rollback restores the stack in reverse order.
Only a successful commit opens a wearer lock and publishes the impact. Any other pending
plan with an outdated capacity has to sample again.

Radial contacts use the wearer position for hull and shell membership. The shield entry
and the body keep their own physical distances. The damage ingress and cause determine
whether a separate crew sweep already owns those contacts. Presentation metadata cannot
select this path. Vanilla exposure is measured after permission and difficulty checks
and before armour. A terrain warhead with a native budget uses the fraction of maximum
vanilla blast exposure for that radius to compute EU at the wearer. Exposed players
share a single budget with ship requests. Native harm uses the existing personnel
damage types, permission checks and armour. Flak airbursts group an exposed field
with its wearer before dividing the shell. Crew aboard a hull are left to its plan.
A ray carries its physical entry separately from the inset mutation anchor. A vanilla-only blast uses
the personnel HP conversion. An arrow carries partial absorption in its saved state and
subtracts it from vanilla's final damage to avoid rounding twice. A critical arrow
rolls its bonus at the first encountered field and carries the same roll through
to Minecraft's body hit. A pistol may fire from the off hand only when paired
with a projector in the main hand. Both server and client select this same stack.

## Qualification limits

The two-client range and the scale fixtures run outside the shipped mod. Validate mixed
terrain and ship blast ownership, Nullstar occlusion, match rules, transport, reconnect,
moving decks and thermal persistence separately before accepting this decision.
