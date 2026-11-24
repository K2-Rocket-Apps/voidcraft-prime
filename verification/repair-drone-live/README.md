# Repair drones in Minecraft

These recordings use a Minecraft 1.20.1 Fabric client connected to a dedicated server with Valkyrien Skies and GeckoLib. The first fleet capture shows STRAYDOG. The subsequent repair recordings use a fresh commission of the Standard class on Endeavour.

| Recording | What to look for |
|---|---|
| [Installed bay and controls](minecraft-endeavour-installed-bay-and-controls.mp4) | The exterior and occupied cradle, the fleet report, manual dispatch and the server's response when the operator tries to launch with no open work |
| [Continuous exterior flight](minecraft-endeavour-auto-repair.mp4) | The Standard emerges from the hatch at right, crosses the ship to the dorsal block at left, then returns and docks. The camera stays fixed through the 57 seconds at 30 fps. |
| [Dorsal repair close-up](minecraft-endeavour-dorsal-contact.mp4) | An 11-second fixed crop from a repeat of the same operation, showing approach, surface alignment and departure at normal speed |
| [Endeavour 3 after the torpedo strike, with game audio](minecraft-endeavour3-torpedo-aftermath-audio.mp4) | A close exterior view of the damaged aft hull with the observer’s live 48 kHz stereo game mix. The camera joined after the impact. |
| [Early fleet recording](minecraft-endeavour-drone-and-fleet.mp4) | First in-game view of STRAYDOG and the live fleet screen |

The exterior run used an authorized developer blast against the dorsal plating. Damage Control opened a real hull work order. The server reported scanning, repair, verification, retraction, docking and charging. Hull plating in the physical barrel decreased from 95 to 94, the damaged cell contained a block again and the work board returned to zero open orders. An earlier run consumed one plate from the initial 96. Both use the production damage and repair systems. The initial Endeavour recordings have no audio track.

[First repair server observations](endeavour-auto-repair.log) · [Filmed repair server observations](endeavour-filmed-repair.log) · [Crew console witness](console.md) · [Blockbench fit and animation recordings](../repair-drone-fit/README.md)

## Crew commands and additional hulls

On the commissioned Standard, the crew switched to manual dispatch and selected a hull work order. The server accepted the assignment, reached post-commit verification and redocked with auto dispatch still off. The pre-fix server required a second click while cargo moved into the locker. The scheduler regression now covers acceptance on the first click when the carrier has the necessary supplies. The Captain's console recorded the emergency recall acknowledgement.

[Work order and physical stores](crew/work-order.mp4) · [Manual assignment](crew/manual-repair.mp4) · [Captain's MSD and recall](crew/captain-msd.mp4) · [Server and client receipts](crew/manual-console.log)

| Preset | Real damage and recovery | Physical supply before → after |
|---|---|---|
| Endeavour 2 | The commissioned Capital worked on a dorsal hull order and returned to its bay. [Flight](minecraft-endeavour2-capital-sortie.mp4) · [Server measurements](endeavour2-preset-cycle.json) | 432 → 431 |
| Endeavour 3 | The commissioned Standard restored the dorsal impact cell and redocked with zero open orders. [Server measurements](endeavour3-preset-cycle.json) | 236 → 235 |

The observer used the same position and view for the daylight and midnight cradle captures. The installed room is lit in both conditions. [Daylight](crew/straydog-daylight.png) · [Midnight](crew/straydog-darkness.png)
