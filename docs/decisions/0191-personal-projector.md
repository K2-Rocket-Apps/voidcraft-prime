# ADR-0191. Personal shield contacts and paid recovery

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
