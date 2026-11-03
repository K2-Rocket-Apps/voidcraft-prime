package dev.voidcraft.bootstrap.defense;

import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.hullfield.ExteriorShellService;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDistributionLookup;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.sensor.ShieldSnapshotSource;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import java.util.OptionalDouble;

/**
 * Builds ADR-0148's hull field system from the systems it reads, so the server ({@code VoidcraftBootstrap}) and the
 * in-process scenario harness wire it the same way.
 */
public final class HullFieldWiring {

    private HullFieldWiring() {
    }

    /**
     * The hull field system over the live systems.
     *
     * @param directory the ship directory
     * @param blocks the block port
     * @param registry the component registry
     * @param shells the exterior scans
     * @param allocation the power allocator
     * @param distribution the Helm's power distribution
     * @param shields the shield banks
     * @param shieldPower the shield power system
     * @param propulsion the propulsion system, for committed thrust
     * @param atmosphere the compartment topology, for durable breaches
     * @return the system, not yet registered as a listener anywhere
     */
    public static HullFieldSystem compose(
            ShipDirectory directory,
            ShipBlockPort blocks,
            ComponentRegistry registry,
            ExteriorShellService shells,
            PowerAllocationSystem allocation,
            PowerDistributionLookup distribution,
            ShieldSystem shields,
            ShieldPowerSystem shieldPower,
            PropulsionSystem propulsion,
            CompartmentTopologySystem atmosphere) {
        ShieldSnapshotSource snapshots = ShieldSnapshotSource.of(shields);
        return new HullFieldSystem(new HullFieldSystem.Ports(directory, blocks, registry, shells,
                new HullFieldSystem.PowerPort() {
                    @Override
                    public void reserve(ShipHandle ship, ComponentKey component, int watts) {
                        allocation.reserveTransient(ship, component, watts);
                    }

                    @Override
                    public OptionalDouble served(ShipKey ship, ComponentKey component) {
                        return allocation.last(ship)
                                .map(view -> view.attached().get(component))
                                .map(share -> OptionalDouble.of(share.served()))
                                .orElse(OptionalDouble.empty());
                    }
                },
                ship -> distribution.distributionOf(ship).factor(PowerFamily.SHIELDS),
                new HullFieldSystem.ShieldPort() {
                    @Override
                    public boolean raised(ShipKey ship) {
                        return snapshots.snapshotOf(ship)
                                .map(bank -> bank.regionList().stream()
                                        .anyMatch(region -> region.enabled() && !region.collapsed()))
                                .orElse(false);
                    }

                    @Override
                    public void lower(ShipHandle ship) {
                        shieldPower.setEnabled(ShieldCommandOrigin.SERVER, ship, false);
                    }

                    @Override
                    public void raise(ShipHandle ship) {
                        shieldPower.setEnabled(ShieldCommandOrigin.SERVER, ship, true);
                    }
                },
                ship -> propulsion.solutionOf(ship)
                        .map(solution -> solution.allocation().commands().stream()
                                .mapToDouble(command -> command.forceNewtons().length()).sum())
                        .orElse(0.0),
                atmosphere::breachCells));
    }
}
