# Ship package conversion inventory

A package has one identity in `ShipHeader`. Use the header binding when installing records. Each row below
names a part under `voidcraft/` and the code to inspect when converting its previous file. Existing saves
must remain readable by their own engine. The original bytes include the old binding, so copying each
complete file into its part would duplicate the ship key.

`ShipStoreCoverageTest` compares the package names against `VoidcraftBootstrap.PER_SHIP_STORES` and four
additional stores. The table maps the conversion work. It does not certify that each adapter is wired in.

| Part | Current record or codec | What to preserve in a package |
|---|---|---|
| `components` | `ComponentCodec`, `WeaponExtensionCodec` | Component key and revision, local placement, forward direction and extension payload. Express the change stamp in ship ticks. Keep weapon cooldown as ticks left. |
| `shields` | `ShieldCodec` | Emitter keys, energy and heat, trip and recovery ticks left, and modulation phase. |
| `power` | `PowerGraphCodec` | Node keys, ship cells and graph edges. Offset the cells on conversion. |
| `power-alloc` | `PowerAllocationCodec` | Stored energy and priorities by component key. |
| `reactor` | `ReactorCodec` | Restart ticks left, heat, cooling, breaker stress and unprotected durations. |
| `damage` | `DamageCodec` | Queue and attempt order, internal cells and remaining wait until eligibility. Preserve attacker and other ship references separately from the ship receiving damage. |
| `atmosphere` | `AtmosphereCodec` | Breach cells, gas anchor cells, volumes and gas quantities. |
| `hazards` | `HazardCodec` | Local cells, cause and age of the change on the ship clock. |
| `combat-status` | `CombatStatusCodec` | Time in the current status, time of the last hit, source identity, original equipment cells and peak block count. A crash cannot redefine an intact ship. |
| `emergency-cables` | `EmergencyCableCodec` | Local cell and remaining lifetime. |
| `repair-tasks` | `RepairTaskCodec` | Task id, block or component target, revision, local cell, recipe and required duration. |
| `crew` | `CrewCodec`, `CrewShipSnapshot`, `CrewActor`, `CrewTask` | The record writer includes nested bindings. Translate enlistment, creation and opening stamps, roster clock and retry deadlines together. |
| `environment` | `EnvironmentStateCodec`, `FileEnvironmentStore` | Thermal state and crew dose. Resume sampling at the restored clock. |
| `ownership` | `OwnershipCodec`, `OwnershipBook` | Take the permanent number and binding from the header. Preserve roles, policy, revisions and transfer. Invitation expiry uses epoch milliseconds, so preserve its real-time expiry separately from simulated cooldowns. |
| `hull-fields` | `HullFieldFileCodec` | Phase and recovery ticks left, local field cells, charges, integrity and next field id. |
| `automation` | `AutomationFileCodec` | Rule set and version with the owner supplied on install. |
| `drone-fleets` | `DroneFleetCodec` | Bay dock and mouth cells, order progress, drone identity and battery, cargo and action sequence. Offset only ship-local positions. |

## Restart checks

- Read the same package on a server at tick 5 and another at tick 6,300,000. A paused timer saved with
  40 ticks left must still have 40 ticks left in both. A historical stamp can precede tick zero on the
  receiving server, so keep its age or the original ship clock.
- Change the numeric IDs of blocks on the receiving side and check state names and properties. Change one
  lamp and compare section hashes for the blocks, appearances and block entities independently.
- Offset all local addresses and then invert that offset. Compare the recovered bytes and verify each
  external world, cell and vector remained unchanged.
- Check the entire registered part set in a single capture. Keep the on-disk package dirty until the file
  and its directory have passed the durability checks. A newer capture remains dirty when an older one
  completes.
