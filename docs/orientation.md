# Turning a placed block: the orientation dialog

Every Voidcraft block whose facing decides something — which way a beam or spinal mount fires, where
a launcher's rounds leave, where a thruster's, main engine's or lift engine's exhaust goes (and so
which way it pushes), where a sensor array or hull camera looks, which side a point-defense mount
covers, which way a console, viewport or viewscreen faces — can be turned after it is placed.

**Sneak and right-click the placed block with an empty hand.** The dialog shows:

- the block itself, turning slowly, with an orange arrow out along the way it acts;
- one line saying what that means: `Fires toward Bow (forward)`, `Exhaust toward Stern (aft): it
  pushes the ship toward Bow (forward)`, `Looks toward Port (left)`;
- one button per side the block may face (six for mounts, nozzles and arrays; four for consoles,
  cameras and screens). The side it faces now is greyed out.

Aboard a ship the sides are the **ship's own**: bow is `+Z`, the way Helm Forward pushes; port is `+X`,
the helmsman's left (ADR-0062); dorsal is up. On the ground they are compass points. Every
directional block's item tooltip says how to open the dialog.

A press is decided by the server: it re-reads the block the dialog opened on, refuses a side the
block does not allow, and refuses a player who may not build there or is more than eight metres
(vanilla's container distance) from where the block is **now** — aboard a flying ship, the block's
current world position through her live frame, so the dialog stays open however far she travels
while you stand beside it. It then sets the block state exactly as placing the block that way would have, and
discovery re-authors the component's axis (ADR-0046) — so a turned mount fires the new way on its
next shot, and a turned nozzle pushes the new way on the next solve. Nothing else about the
component changes: its health, charge and power are its own.

Placing still picks a facing as it always did (a mount faces the way you look, a nozzle's exhaust
back at you); the dialog is how to fix it without breaking the block.

Before placing a directional Voidcraft block, right-click the surface with its item. The same dialog
opens before anything is placed, shows the actual block in a 3D preview, and offers only the facings
that block supports. The server re-checks the held item, build permission, reach, target and selected
side, then performs vanilla placement and commits the selected facing. If the item or target changes
while the dialog is open, no block is placed.
