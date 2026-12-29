# AX-07 client presentation

This is a held display prop. A development client enables the renderer automatically. To enable it in a
packaged client, set the JVM option `-Dvoidcraft.ax07=true`. This is a local developer toggle,
not a server privilege or an entitlement check. No new item, packet or combat action is registered.

In a creative test world with command permission, give yourself the tagged prop and select it in the main hand.

```mcfunction
/give @s minecraft:stick{VoidcraftAnnihilator:1,display:{Name:'{"text":"Annihilator","italic":false}'}} 1
```

Set the number to 1 for Penetrator, 2 for Scatter, 3 for Heavy Beam or 4 for Super Torpedo.
The inventory icon stays a stick. The two-handed pose takes over the main-hand and support-hand draws when
standing, crouching or walking. The vanilla renderer remains in control for unsupported third-person poses.

- `/ax07 next` cycles the local presentation through the four configurations.
- `/ax07 preview` plays a charge, recoil or launch, and cooldown before the model resets to idle.
- Use F5 for the rear and front third-person cameras. Re-equipping restores the tagged mode.
- Other opted-in observers see the mode in the stack tag. Preview commands animate only the local client.
  No server message is sent to replicate these previews. Attacks and use retain ordinary stick behavior.

## Architecture

The client uses the same VMSH reader, linearly filtered atlas, pose solver and hand mixins as the handheld
phasers. The AX-07 branch uses the rifle grip and foregrip without reading phaser settings, energy or shots.
The rig and all 31 two-level mesh files are loaded as a unit during model preparation. Each draw samples
the parent-relative translations, quaternion rotations and uniform scales of the selected clip. Hidden
inserts are skipped. A single atlas is bound for the whole assembly. The solid range uses the supplied
world light and the luminous range uses full block and sky light modulated by the animation envelope.
The effect does not place world lights or require a bloom shader. First person uses the detailed geometry.
Third person uses the reduced geometry. Source resources live in
`modules/voidcraft-client/src/main/resources/assets/voidcraft/models/mesh/ax07` and
`textures/phaser/annihilator.png` under the same namespace.

## Repeat the checks

Run from the repository root with JDK 17 and a working OpenGL desktop. The development game assets must
be cached for offline builds. Wait for Gradle to finish before launching the tour.

```powershell
.\gradlew.bat --offline --max-workers=4 -I verification/ax07/launch.gradle axClasspath
.\gradlew.bat --offline --max-workers=4 checkFormat checkArchitectureSources :test --tests "*AnnihilatorRigTest" --tests "*PhaserMeshTest" --tests "*PhaserHoldTest"
python verification/ax07/capture.py
```

The script places an extra entrypoint in a temporary copy of the compiled client under `build/ax07-*`.
It opens a fresh creative superflat world, equips the marker, changes cameras and plays the previews.
Review `client/screenshots` in the printed directory and check the adjacent `client.log`. The harness
is excluded from the shipped mod. Do not run another build during capture.
