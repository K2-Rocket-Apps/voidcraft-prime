# Ship operations for Phase 3

Each row describes the required behavior of the own engine. This is a design checklist. Passing the inventory
test proves coverage of the interface, while separate contract and gameplay tests verify the behavior.

**Real** means the caller gets the stated result, including an empty result when no object can exist.
**Refuses** means the engine reports that the operation is unavailable before any mutation.
**Not built** means the caller stays off and an accidental call must throw.

The signatures use erased parameter types. Update the table with the interfaces. Run
`./gradlew :test --tests "*ShipPortPlanTest"` to check for missing, obsolete and duplicate entries.

## Server and identity

| Method | Answer | What the caller needs |
|---|---|---|
| `ShipEngine.tickOpened(MinecraftServer)` | Real | Join the previous solve and publish its writes before readers run. |
| `ShipEngine.tickReady(MinecraftServer)` | Real | Update support and send a bundle even on skipped simulation ticks. |
| `ShipEngine.tickWorlds(MinecraftServer)` | Real | Tick loaded ship levels once per game tick. |
| `ShipEngine.tickSealed(MinecraftServer, boolean)` | Real | Freeze the next inputs and retain queued impulses on a skipped tick. |
| `ShipEngine.registerAttachments()` | Real | Ship packages own their storage and need no chunk attachments. |
| `ShipEngine.attachTo(MinecraftServer, boolean, boolean)` | Real | Open a world-scoped binding after the server has locked the save. |
| `ShipEngine.watchAssemblies(AssemblyWatch)` | Refuses | The manual assembler becomes available in Phase 4. |
| `ShipEngine.loadDistances()` | Real | Read the own engine's load and unload distances for the boot check. |
| `ShipEngine.blockMassTable(String)` | Real | Use the named material table version for the ship weight report. |
| `ShipWorld.keepLoaded(ShipKey, Box)` | Real | Lease the loaded ship level for the requested box without host chunk tickets. |
| `ShipWorld.crewSupport()` | Real | Use the world's support book when the simulation owns movement. |
| `CrewHold.shipHolding(ServerPlayer)` | Real | Identify the ship that holds the player. |
| `CrewHold.feetAboard(ServerPlayer)` | Real | Return the supported point in the local frame. |
| `CrewHold.lastReason(ServerPlayer)` | Real | Explain the most recent support decision. |
| `CrewHold.putAboard(ServerPlayer, ShipKey, ModelPoint)` | Real | Bind a placed player to the deck at the supplied point. |
| `CrewHold.holds(ServerPlayer)` | Real | Tell life support whether the player is settled. |
| `ShipWorld.entityEffects()` | Real | Apply decompression impulses to players in reach. |
| `ShipWorld.collisionWitnessSteps()` | Not built | Legacy crash detection stays off on this engine. |
| `ShipWorld.collisionGeometry()` | Not built | The solver supplies the contact patches directly. |
| `ShipWorld.collisionMaterials()` | Real | Resolve crush materials in the version used by this region. |
| `ShipWorld.collisionRangeBodies()` | Real | Expose the real bodies to the crash range. |
| `ShipWorld.construction()` | Real | Give the shipyard access to construction and recovery. |
| `ShipWorld.plates()` | Real | Provide scenario and developer plate operations. |
| `ShipWorld.inShipyard(ServerLevel, BlockPos)` | Real | Identify blocks stored in the level of a ship. |
| `ShipPlates.spawn(DimensionKey, ShipPlatePlan)` | Real | Assemble the planned plate in the specified dimension. |
| `ShipPlates.name(long, String)` | Real | Set the label on the ship identified by its permanent number. |
| `ShipPlates.shipsNamedWithPrefix(String)` | Real | Return matching permanent numbers for scenario cleanup. |
| `ShipPlates.turn(long, double)` | Real | Rotate the plate before building the template. |
| `ShipPlates.delete(long)` | Real | Remove the plate and its saved package. |
| `ShipPlates.shipCount()` | Real | Count the ships known to this server. |
| `ShipPlates.claimOf(long)` | Real | Return empty because ships have private levels. |
| `ShipPlates.claimInUse(int, int)` | Real | Return false because no host chunk is claimed. |
| `ShipPlates.shipIntersecting(DimensionKey, int, int, int, int, int, int)` | Real | Check ship bounds against the requested volume. |
| `ShipPlates.isShipyardChunk(DimensionKey, int, int)` | Real | Return false because ships reserve no region of the host world. |
| `DistantShips.dormantHulls()` | Real | Read dormant hull identities and poses for distant observers. |
| `ProjectedShips.runProjectedStateMutation(Runnable)` | Real | Suppress player edit notifications only for the duration of the projection. |
| `ShipMoves.watchDeparture(ShipKey)` | Refuses | Warp departures start in Phase 6. |
| `ShipMoves.fencedForMove(ShipKey)` | Real | No move can hold a fence before transfers are supported. |
| `ShipMoves.savedEngineIdOf(ShipKey)` | Real | Read the permanent number from the saved header. |
| `ShipMoves.engineIds()` | Real | List permanent numbers including unloaded ships. |
| `ShipMoves.retireDeleted(long)` | Real | Remove the explicitly deleted ship's file and record the deletion. |
| `ShipMoves.transfers()` | Refuses | Phase 6 owns cross-dimension transfers. |
| `ShipMoves.savedTransfers()` | Refuses | Phase 6 owns recovery of ships in transit. |
| `ShipMoves.savedBindingOf(ShipKey)` | Real | Read the permanent number and ship key from the package header. |
| `ShipMoves.persistIdentities()` | Real | Persist the binding before any recoverable change. |
| `ShipMoves.beginWarpMove(ShipHandle, Motion)` | Refuses | Warp starts in Phase 6. |
| `ShipMoves.settleWarpMove(ShipHandle, DimensionKey)` | Refuses | No warp can be settled before Phase 6. |
| `ShipMoves.beginDeveloperRelocation(ShipHandle, Motion)` | Refuses | The relocation command becomes available in Phase 4. |
| `ShipMoves.settleDeveloperRelocation(ShipHandle, DimensionKey, boolean)` | Refuses | The relocation fence belongs to Phase 4. |
| `ShipMoves.placeForFixture(ShipHandle, Motion)` | Real | Place a real ship and set its velocity for the crash rig. |
| `ShipMoves.heldStill(ShipKey)` | Real | Report the union of the ship's outstanding holds. |
| `ShipMoves.holdStill(ShipKey, HoldOwner, boolean)` | Real | Acquire or release only the named owner's hold. |
| `ShipMoves.holdForCrew(ShipKey, boolean)` | Refuses | Planet crossings start in Phase 6. |
| `ShipUpkeep.beginTick(long)` | Real | Advance the server tick seen by callers. |
| `ShipUpkeep.reconcileLifecycle()` | Real | Publish only ships whose lifecycles have been reconciled. |
| `ShipUpkeep.watchCollisions(Set)` | Not built | The legacy detector is absent from the own tick path. |
| `ShipUpkeep.setIndexPublicationGate(Predicate)` | Real | Wait for part discovery before publishing a ship. |
| `ShipUpkeep.setTransferIndexPublicationGate(Predicate)` | Real | Honor the discovery gate on arrivals. |
| `ShipUpkeep.onBlockReplacement(BiConsumer)` | Real | Forward a changed cell from the one block listener. |
| `ShipDiagnostics.physicsResidencyReport()` | Real | Explain that this engine keeps no host chunks. |
| `ShipDiagnostics.lastFlightProbe(ShipHandle)` | Real | Include the current solver step for sleeping ships. |
| `CrewedShips.shipCarrying(ServerPlayer)` | Real | Read the player's current support record. |
| `CrewedShips.shipMountedBy(ServerPlayer)` | Real | Identify the ship holding the seat. |
| `CrewedShips.touchesShip(ServerPlayer, double)` | Real | Check nearby hulls before life support rewinds a floating player. |
| `CrewedShips.insidePendingShip(ServerPlayer)` | Real | Protect the player while the ship they occupy loads. |
| `CrewCarry.forgetCarrier(Entity)` | Real | Clear the remembered support when a player leaves. |
| `CrewCarry.setPlayerInteractionPoses(BiFunction)` | Not built | The separate crew gravity hook does not run on this engine. |
| `EngineShipIds.engineIdFor(ShipKey)` | Real | Resolve a key to a permanent world number. |
| `EngineShipIds.handleForEngineId(long)` | Real | Resolve a permanent number to the current live incarnation. |
| `EngineShipIds.shipKeyForEngine(long)` | Real | Resolve the key even while its hull is unloaded. |
| `EngineShipIds.knownEngineIds()` | Real | Include dormant ships and exclude retired numbers. |
| `EngineShipIds.nameOf(ShipKey)` | Real | Read the saved label for the ship key. |
| `ShipApi.directory()` | Real | Return the directory for this server. |
| `ShipApi.state()` | Real | Use the published pose and velocity snapshot. |
| `ShipApi.blocks()` | Real | Read and edit cells in the ship level. |
| `ShipApi.physics()` | Real | Exchange actuator frames and step results. |
| `ShipApi.lifecycle()` | Real | Deliver lifecycle changes on the server thread. |
| `ShipApi.locator()` | Real | Resolve positions and ship bounds. |
| `ShipApi.proximity()` | Real | Answer proximity queries against the current index. |
| `ShipApi.tick()` | Real | Expose the tick that owns this snapshot. |

## Gameplay and construction

| Method | Answer | What the caller needs |
|---|---|---|
| `ShipDirectory.resolve(ShipKey)` | Real | Reject a stale or unavailable ship incarnation. |
| `ShipDirectory.stateOf(ShipKey)` | Real | Include a ship that is known but still loading. |
| `ShipDirectory.activeShips()` | Real | Use the shared sorted snapshot for this tick. |
| `ShipBlockPort.extentOf(ShipHandle)` | Real | Compute the occupied local bounds. |
| `ShipBlockPort.occupiedBlockCountOf(ShipHandle)` | Real | Read the number of occupied cells. |
| `ShipBlockPort.holdResident(ShipHandle, BlockRegion)` | Real | Check that the requested region is loaded with its ship. |
| `ShipBlockPort.prepareConstruction(ShipHandle, long)` | Real | Reserve capacity for the build before any writes. |
| `ShipBlockPort.maxSampleRegionCells()` | Real | Bound the work of a rectangular read. |
| `ShipBlockPort.sample(ShipHandle, BlockCell)` | Real | Read a single cell in model coordinates. |
| `ShipBlockPort.collisionShape(ShipHandle, BlockCell)` | Real | Resolve the actual block collision boxes. |
| `ShipBlockPort.sampleRegion(ShipHandle, BlockRegion)` | Real | Read a bounded rectangle of cells. |
| `ShipBlockPort.commit(BlockMutationPlan)` | Real | Apply the plan and notify structure listeners. |
| `ShipBlockPort.commitWithoutStructureNotification(BlockMutationPlan)` | Real | Apply the same validation for writes whose caller handles the notification. |
| `ShipBlockPort.supportsSectionReads()` | Real | Advertise the section reader used for large hulls. |
| `ShipBlockPort.readSection(ShipHandle, int, int, int)` | Real | Return the requested section in ship coordinates. |
| `ShipBlockPort.addStructureListener(ShipStructureListener)` | Real | Subscribe to committed structure changes. |
| `ShipPhysicsPort.publish(ActuatorFrame)` | Real | Queue validated actuator inputs for the next solve. |
| `ShipPhysicsPort.drainResults(ShipHandle, PhysicsResultConsumer)` | Real | Deliver each unread step result once to its ship. |
| `ShipStatePort.frameOf(ShipHandle)` | Real | Read the last published transform. |
| `ShipStatePort.kinematicsOf(ShipHandle)` | Real | Read linear and angular motion for the same frame. |
| `ShipLocatorPort.activeShips()` | Real | Share the tick's active list with the directory. |
| `ShipLocatorPort.shipManagingChunkAt(DimensionKey, WorldPoint)` | Real | No ship manages a host chunk. |
| `ShipLocatorPort.shipOwningPlacedBlock(PlacedBlock)` | Real | Resolve a placement through its level and coordinates. |
| `ShipLocatorPort.shipsIntersecting(WorldAabb)` | Real | Query the published index for overlapping bounds. |
| `ShipLocatorPort.maxIntersectionEdgeMetres()` | Real | Bound the size of index queries. |
| `ShipProximityPort.evaluate(ProximityQuery)` | Real | Check the requested margins against the relevant hulls. |
| `ShipLifecyclePort.addLifecycleListener(ShipLifecycleListener)` | Real | Register for ship activation and retirement. |
| `ShipConstructionPort.inspectSite(DimensionKey, BlockRegion)` | Real | Test the construction volume before placing blocks. |
| `ShipConstructionPort.assemble(DimensionKey, BlockCell, String)` | Real | Build and label the template's starter plate. |
| `ShipConstructionPort.shipOf(AssembledPlate)` | Real | Resolve an assembled plate after lifecycle reconciliation. |
| `ShipConstructionPort.shipsLabelled(String)` | Real | Find labelled ships for shipyard recovery. |
| `ShipConstructionPort.crewAboard(ShipKey)` | Real | Prevent deleting an occupied hull. |
| `ShipConstructionPort.delete(ShipKey)` | Real | Delete the selected construction hull when safe. |
| `ShipLoad.advance()` | Real | Check the resident lease and reject use after close. |
| `ShipLoad.progressed()` | Real | A resident level needs no strips loaded. |
| `ShipLoad.chunks()` | Real | Report zero newly forced host chunks. |
| `ShipLoad.close()` | Real | End the lease safely even after a partial build. |

## Client

| Method | Answer | What the caller needs |
|---|---|---|
| `ClientShipEngine.renderShipToWorld(Level, long)` | Real | Read the interpolated rendering transform. |
| `ClientShipEngine.tickShipToWorld(Level, long)` | Real | Use the tick transform for interaction. |
| `ClientShipEngine.worldVelocityAt(Level, long, double, double, double)` | Real | Include rotation about the ship's centre of mass. |
| `ClientShipEngine.blockExtent(Level, long)` | Real | Read the replicated hull bounds. |
| `ClientShipEngine.isLoaded(Level, long)` | Real | Check whether the local hull is available. |
| `ClientShipEngine.storageLevel(ClientLevel, long)` | Real | Resolve the client ship level associated with the host. |
| `ClientShipEngine.shipOwningPlacedBlock(Level, BlockPos)` | Real | Find the hull that owns a placed block. |
| `ClientShipEngine.shipCarrying(Entity)` | Real | Resolve support to a permanent ship number. |
| `ClientShipEngine.carryingMotion(Entity)` | Real | Supply the carried position and velocity. |
| `ClientShipEngine.touching(Level, AABB)` | Real | Find contact with the queried box and the ship's velocity. |
| `ClientShipEngine.visitDrawnShips(Level, DrawnShipVisitor)` | Real | Visit visible hull bounds and shapes in render space. |
| `ClientShipEngine.hideShips(LongPredicate, BooleanSupplier)` | Real | Install the predicate that decides visibility. |
| `ClientShipEngine.refreshHiddenShips()` | Real | Recompute hiding after a visibility change. |
| `ClientShipEngine.hides(long)` | Real | Check the permanent number against the active mask. |
| `ClientShipEngine.hidesBlock(Level, BlockPos)` | Real | Hide a block with the rest of its hull. |
| `ClientShipEngine.hidesEntity(Entity)` | Real | Apply the same visibility rule to carried entities. |
| `ClientShipEngine.hidesPoint(Level, double, double, double)` | Real | Check whether a world position lies inside a hidden hull. |
| `ClientShipEngine.hidingDiagnostics()` | Real | Report the currently applied visibility state. |
| `ClientShipEngine.releaseFromTeleportedShip(Entity)` | Real | Return empty because no Phase 3 hull teleports. |
| `ClientShipEngine.describeShips(Minecraft)` | Real | List the replicated client hulls for inspection. |
| `ClientShipEngine.shipAt(Level, double, double, double)` | Real | Locate a hull containing the world point. |
| `ClientShipEngine.installDrawnFar(LongPredicate)` | Real | Use the far pass to avoid drawing the same ship twice. |
| `ClientShipEngine.nearHullLoaded(Level, long)` | Real | Check availability before switching renderers. |
| `ClientShipEngine.nearHullCoverage(Level, long)` | Real | Measure how many occupied columns are ready. |
| `ClientShipEngine.nearbyHulls(Level, Vec3, double)` | Real | Give space motes the hulls in reach. |
| `ClientShipEngine.rememberWarpPlace(Level, long)` | Real | Retain the exact transform before departure. |
| `ClientShipEngine.forgetWarpPlace()` | Real | Discard the cached departure for this level. |
| `ClientShipEngine.startWarp(Level, long, WarpRenderMotion)` | Real | Accept a valid render motion only when the hull can display it. |
| `ClientShipEngine.warpClock(LongSupplier)` | Real | Use a single frame clock for all ships. |
| `ClientShipEngine.restShipToWorld(Level, long)` | Real | Return the render pose without departure interpolation. |
| `ClientShipEngine.shipsNear(Level, double, double, double, double)` | Real | Select ships whose bounds lie within the given distance. |
| `ClientShipEngine.activeColumns(Level, long)` | Real | List occupied chunk columns for the near renderer. |
| `ClientShipEngine.warpMoving(long)` | Real | Check for an active near-hull render motion. |
| `ClientShipEngine.tidyWarpMotions(Level)` | Real | Release finished or unloaded render motions. |
| `ClientShipEngine.clearWarpMotions(Level)` | Real | Restore render providers while retaining the departure for late sightings. |
| `ClientShipEngine.warpToWorld(Vector3dc, Vector3dc, Quaterniondc, Vector3dc, double[], Matrix4d)` | Real | Apply the shared render transform to far hulls. |
