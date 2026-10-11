package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.content.MachineryConditionProperty;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.component.MachineryAvailability;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.ewar.EwarEmitterRuntime;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.presentation.MachineryProjectionBudget;
import dev.voidcraft.model.presentation.MachineryCondition;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;

/** P10 bounded latest-record reconciliation. No delayed snapshot can overwrite a newer generation. */
public final class MachineryStateProjection {

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final IncrementalComponentDiscovery discovery;
    private final dev.voidcraft.domain.power.PowerAllocationSystem allocation;
    private final SensorArrayRuntime sensors;
    private final EwarEmitterRuntime ewar;
    private final MachineryProjectionBudget budget = new MachineryProjectionBudget();
    private final Map<ShipKey, Optional<ComponentKey>> cursors = new LinkedHashMap<>();
    private Set<ShipKey> admitted = Set.of();

    public MachineryStateProjection(
            MinecraftServer server, VsShipAdapter ships, SensorArrayRuntime sensors, EwarEmitterRuntime ewar,
            IncrementalComponentDiscovery discovery, dev.voidcraft.domain.power.PowerAllocationSystem allocation) {
        this.server = server;
        this.ships = ships;
        this.sensors = sensors;
        this.ewar = ewar;
        this.discovery = discovery;
        this.allocation = allocation;
    }

    /** At most four ships, each with at most 32 immutable registry records, per server tick. */
    public void beginTick(Collection<ShipHandle> active) {
        admitted = Set.copyOf(budget.select(active.stream().map(ShipHandle::ship)
                .sorted(java.util.Comparator.comparingLong(ShipKey::value)).toList()));
    }

    public void forget(ShipKey ship) {
        cursors.remove(ship);
    }

    /** Unloaded and replaced cells advance the cursor, so neither can starve other machinery. */
    public void project(
            ShipHandle ship, ComponentRegistry registry, PowerPublishedView published,
            PowerAllocationView allocated, ReactorThermalView thermal, ShieldBankSnapshot shields) {
        if (!admitted.contains(ship.ship())) {
            return;
        }
        var frame = ships.state().frameOf(ship).value().orElse(null);
        if (frame == null) {
            return;
        }
        ServerLevel level = null;
        for (ServerLevel candidate : server.getAllLevels()) {
            var id = candidate.dimension().location();
            if (id.getNamespace().equals(frame.dimension().namespace())
                    && id.getPath().equals(frame.dimension().path())) {
                level = candidate;
                break;
            }
        }
        if (level == null) {
            return;
        }
        var page = registry.snapshotRecordsAfter(ship.ship(),
                cursors.getOrDefault(ship.ship(), Optional.empty()), MachineryProjectionBudget.PER_SHIP);
        cursors.put(ship.ship(), page.exhausted() ? Optional.empty() : page.lastExamined());
        for (var record : page.matches()) {
            if (!registry.get(record.key(), ship.ship()).value()
                    .filter(current -> current.revision().equals(record.revision())).isPresent()) {
                continue;
            }
            var cell = record.placement().cell();
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                continue;
            }
            var current = level.getBlockState(pos);
            if (!current.hasProperty(MachineryConditionProperty.CONDITION)) {
                continue;
            }
            var sample = ships.blocks().sample(ship, cell).value().orElse(null);
            if (sample == null || !discovery.matchesBacking(record, sample)) {
                continue;
            }
            var condition = MachineryAvailability.condition(record, registry, published, allocated, thermal, shields,
                    allocation.idleAvailable(record, published, allocated));
            if (condition == MachineryCondition.ACTIVE
                    && !MachineryAvailability.runtimeAvailable(record, sensors, ewar)) {
                condition = MachineryCondition.OFFLINE;
            }
            var value = MachineryConditionProperty.Value.of(condition);
            if (current.getValue(MachineryConditionProperty.CONDITION) != value) {
                ServerLevel target = level;
                VsShipAdapter.runProjectedStateMutation(() -> target.setBlock(pos,
                        current.setValue(MachineryConditionProperty.CONDITION, value), Block.UPDATE_CLIENTS));
            }
        }
    }
}
