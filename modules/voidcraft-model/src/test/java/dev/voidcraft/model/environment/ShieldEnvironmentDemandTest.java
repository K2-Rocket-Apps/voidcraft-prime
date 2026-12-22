package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldEnvironmentDemandTest {

    private static final EnvironmentTuning TUNING = EnvironmentTuning.defaults();
    private static final ComponentKey EMITTER = new ComponentKey(7);

    @Test
    @DisplayName("a raised face bills its emitter, and a starved share blocks less")
    void raisedFaceAndStarvedShare() {
        ShieldEnvironmentDemand.Demand demand = ShieldEnvironmentDemand.of(bank(), 1.0, TUNING);
        assertEquals(1, demand.raisedFaces());
        assertEquals(List.of(EMITTER), demand.emitters());
        assertEquals(2, demand.watts());

        EnvironmentProtection full = ShieldEnvironmentDemand.achieved(
                demand, Map.of(EMITTER, share(6, 6)), TUNING);
        assertEquals(TUNING.shieldThermalPermille() / 6, full.thermalBlockPermille());
        assertEquals(TUNING.shieldRadiationPermille() / 6, full.radiationBlockPermille());

        EnvironmentProtection starved = ShieldEnvironmentDemand.achieved(
                demand, Map.of(EMITTER, share(6, 0, PowerShedReason.PRIORITY)), TUNING);
        assertEquals(0, starved.thermalBlockPermille());
        assertEquals(EnvironmentProtection.NONE, ShieldEnvironmentDemand.achieved(demand, Map.of(), TUNING));
    }

    @Test
    @DisplayName("a bank with no emitter and a ship with no flux cost nothing")
    void noEmitterAndNoFlux() {
        ShieldEnvironmentDemand.Demand bare = ShieldEnvironmentDemand.of(
                ShieldBankSnapshot.charged(new ShipKey(3), 100.0), 1.0, TUNING);
        assertEquals(0, bare.raisedFaces());
        assertEquals(0, bare.watts());
        ShieldEnvironmentDemand.Demand dark = ShieldEnvironmentDemand.of(bank(), 0.0, TUNING);
        assertEquals(1, dark.raisedFaces());
        assertEquals(0, dark.watts());
    }

    @Test
    @DisplayName("a raised shield still protects under faint flux, billed at least one watt")
    void faintFluxIsStillShielded() {
        ShieldEnvironmentDemand.Demand demand = ShieldEnvironmentDemand.of(bank(), 0.2, TUNING);
        assertEquals(1, demand.watts());
        EnvironmentProtection full = ShieldEnvironmentDemand.achieved(
                demand, Map.of(EMITTER, share(1, 1)), TUNING);
        assertEquals(TUNING.shieldThermalPermille() / 6, full.thermalBlockPermille());
    }

    private static ShieldBankSnapshot bank() {
        ShieldBankSnapshot base = ShieldBankSnapshot.charged(new ShipKey(3), 100.0);
        EnumMap<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            ShieldRegionState state = base.region(region);
            if (region == ShieldRegion.FORWARD) {
                state = state.withEmitters(List.of(EMITTER));
            }
            regions.put(region, state);
        }
        return new ShieldBankSnapshot(base.ship(), base.revision(), ShieldFieldGeometry.standard(), regions);
    }

    private static PowerConsumerShare share(int demand, int served) {
        return share(demand, served, PowerShedReason.NONE);
    }

    private static PowerConsumerShare share(int demand, int served, PowerShedReason reason) {
        return new PowerConsumerShare(demand, served, PowerPriority.NORMAL, reason);
    }
}
