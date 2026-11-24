# Repair drones, Stage 4: server domain (#780, #781)

This directory records the server-domain evidence at the Stage 4 handoff. The subsequent installed bays, production entities and crew controls are demonstrated in the [Minecraft recordings](../repair-drone-live/README.md).
Minecraft was not started.

## What is covered and where

| Spec | Test |
|---|---|
| §6/§11 tables, ids, policies, behaviour ranges | `voidcraft-model` `DroneTablesTest` |
| Damage → task → auto launch → real `RepairSystem` commit → locker count → redock → recharge | `DroneRepairLifecycleTest` |
| One drone per task, cheapest qualified grade, capital-only capital armour, backlog rule, SAFE/NORMAL/EMERGENCY, tier mask, manual orders, per-tick nav budget with Bastion's 6 drones | `DroneSchedulerTest` |
| Recharge from ship power, flight drain, reserve refusal, low-battery recall, adrift, servicing cost/time/power, critical damage, destruction docked/in flight, fabrication + cancel, cargo resupply bounds and same-ship only, blast damage | `DroneFleetLifeTest` |
| Fleet Battle same-tick lockdown, refunds, refusals, release | `DroneFleetBattleLockTest`, root `MatchDroneLockIntegrationTest` (production MatchRuntime) |
| Access/inventory chain contracts | `DroneRepairPortsContractTest` |
| Navigator: gaps, budgets, server budget, cache invalidation, unknown airspace | `DroneNavigatorTest` |
| Save/load never duplicates | `DronePersistenceTest`, `DroneFleetCodecTest` (golden bytes), `DroneFleetPersisterTest` |
| Station commands | `DroneCommandHandlerTest` |
| Cargo containers | root `FabricShipCargoTest` |

## Commands

```
./gradlew :voidcraft-model:test --tests '*Drone*'
./gradlew :voidcraft-domain:test --tests '*dev.voidcraft.domain.drone*' --tests '*DroneCommandHandler*'
./gradlew :voidcraft-persistence:test --tests '*DroneFleet*'
./gradlew :test --tests '*MatchDroneLock*' --tests '*FabricShipCargo*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew test
```
