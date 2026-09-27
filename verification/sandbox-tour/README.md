# Sandbox tour — every Endeavour console, opened and pressed in a real client

Evidence for [ADR-0060 D9](../../docs/decisions/0060-shield-balance-impact-localization-and-combat-presentation.md)
(`/voidcraftdev scenario sandbox`).

```
JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 verification/sandbox-tour/capture.sh [output-dir]
```

It copies `SandboxTour.java.txt` into the client source tree and runs a development client (under
`xvfb-run` when there is no display). The client creates a superflat world, types
`/voidcraftdev scenario sandbox` and photographs the Endeavour from outside. It then walks aboard,
right-clicks each console with `MultiPlayerGameMode.useItemOn` and presses console keys with
`handleInventoryButtonClick`, the same two calls a mouse click makes. The screenshots go to the
output directory (default `build/reports/sandbox-tour/`), and the source tree is put back as it was.

## What the frames prove

- Every console opens as its real screen on her bridge (Helm, Tactical, Science, Engineering,
  Captain, Damage Control), and the second Engineering console by the warp core.
- The keys pressed act on this ship through the station pipeline:
  - Helm Forward moves her; the log records the metres, and how far she drifts in the three
    seconds after All Stop.
  - Helm Yaw → turns her to starboard. The log records the signed turn, negative to starboard, and
    `/voidcraftdev inspect flight` twice while the key is held.
  - Tactical's Designate and Fire engage the drone, and its Shields button turns the field green
    and back to blue.
  - Science's Active mode changes the array's mode.
  - Engineering's Target key moves the cores' target.
  - The Captain's display answers its mode keys: Power, Weapons and Sensors, then back to the
    Overview.
- The main viewscreen shows the nose hull camera's picture.

## What it does not prove

- It judges nothing by itself; a person reads the frames, and the log lines `SANDBOXTOUR` writes.
- It does not board through the airlock. It teleports aboard, because a tour needs a fixed path.
  `SandboxScenarioIntegrationTest` covers the airlock keeper.
