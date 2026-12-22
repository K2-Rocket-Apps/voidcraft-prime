package dev.voidcraft.model.environment;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegionState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The environmental watt demand of one shield bank, and the block those watts actually bought.
 *
 * <p>A face counts when it is enabled, uncollapsed, still charged, and has an emitter. The watt
 * cost is {@link ShipThermalMath#shieldGameWatts} at the tuning's full thermal block, charged to
 * the first such emitter. The block the sample uses is that full block scaled by how many faces
 * are up and by the permille of that emitter's demand the allocation served. A collapsed bank, an
 * empty capacitor, or a starved emitter blocks nothing.
 */
public final class ShieldEnvironmentDemand {

    /** The most one ship's environmental block bills, so adding it to a load cannot overflow. */
    public static final int MAXIMUM_WATTS = 1_000_000;

    private ShieldEnvironmentDemand() {
    }

    /**
     * One tick's environmental demand.
     *
     * @param raisedFaces faces that can block, 0 to 6
     * @param emitters emitters on those faces, first one is billed
     * @param watts game watts to reserve, zero when there is nothing to stop
     */
    public record Demand(int raisedFaces, List<ComponentKey> emitters, int watts) {
        public Demand {
            if (raisedFaces < 0 || raisedFaces > 6) {
                throw new IllegalArgumentException("raisedFaces must be in [0, 6], got " + raisedFaces);
            }
            emitters = List.copyOf(emitters);
            if (watts < 0) {
                throw new IllegalArgumentException("watts must not be negative, got " + watts);
            }
        }
    }

    /**
     * The demand a bank makes at the ship's last solar multiples.
     *
     * @param bank the shield bank
     * @param solarMultiples last sampled flux, relative to the solar constant
     * @param tuning watt cost and the full-shield block
     * @return the demand; watts are zero when no face is up or the flux rounds to no cost
     */
    public static Demand of(ShieldBankSnapshot bank, double solarMultiples, EnvironmentTuning tuning) {
        return of(bank, solarMultiples, tuning, key -> true);
    }

    /**
     * As {@link #of(ShieldBankSnapshot, double, EnvironmentTuning)}, billing only emitters the power solve will serve.
     *
     * @param bank the ship's shield bank
     * @param solarMultiples the flux to hold off
     * @param tuning the watt cost and block
     * @param operational whether an emitter can take load: a destroyed or inoperative one cannot
     * @return the demand
     */
    public static Demand of(ShieldBankSnapshot bank, double solarMultiples, EnvironmentTuning tuning,
            java.util.function.Predicate<ComponentKey> operational) {
        Objects.requireNonNull(operational, "operational");
        Objects.requireNonNull(bank, "bank");
        Objects.requireNonNull(tuning, "tuning");
        int faces = 0;
        List<ComponentKey> emitters = new ArrayList<>();
        for (ShieldRegionState region : bank.regionList()) {
            List<ComponentKey> working = region.emitters().stream().filter(operational).toList();
            if (!region.enabled() || region.collapsed() || region.charge() <= 0.0 || working.isEmpty()) {
                continue;
            }
            faces++;
            emitters.addAll(working);
        }
        int watts = 0;
        if (faces > 0 && solarMultiples > 0.0 && tuning.shieldThermalPermille() > 0
                && tuning.shieldWattsAtOneSolar() > 0) {
            // Faint flux still costs a watt: rounding it to nothing would switch the protection off.
            watts = Math.max(1, Math.min(MAXIMUM_WATTS,
                    ShipThermalMath.shieldGameWatts(solarMultiples, tuning.shieldThermalPermille(), tuning)));
        }
        return new Demand(faces, emitters, watts);
    }

    /**
     * The block the allocation bought.
     *
     * @param demand the demand reserved this tick
     * @param attached served and demanded watts by component
     * @param tuning the full-shield permille
     * @return none when the billed emitter was not in the allocation
     */
    public static EnvironmentProtection achieved(
            Demand demand, Map<ComponentKey, PowerConsumerShare> attached, EnvironmentTuning tuning) {
        Objects.requireNonNull(demand, "demand");
        Objects.requireNonNull(attached, "attached");
        Objects.requireNonNull(tuning, "tuning");
        if (demand.watts() <= 0 || demand.emitters().isEmpty() || demand.raisedFaces() == 0) {
            return EnvironmentProtection.NONE;
        }
        PowerConsumerShare share = attached.get(demand.emitters().get(0));
        if (share == null || share.demand() <= 0) {
            return EnvironmentProtection.NONE;
        }
        int servedPermille = (int) Math.min(1000L, share.served() * 1000L / share.demand());
        return ShieldEnvironmentMath.protection(demand.raisedFaces(), servedPermille, tuning);
    }
}
