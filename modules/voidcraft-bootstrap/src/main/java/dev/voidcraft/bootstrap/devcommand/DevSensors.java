package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * {@code /voidcraftdev inspect sensors <ship>} (ADR-0192): every sensor array a ship carries, one line each, read from
 * retained state only. A line names the array's type and class, the console whose command sets its mode (Science for
 * every array but the fire-control array, which is Tactical's), the commanded mode, the heat the last sweep left it at
 * against its limit in that class, and the watts the last allocation served it of what it asked. It is the command to
 * reach for when an array senses less than its tuning says: the mode, heat and power say which of the three it is.
 *
 * <p>Bounded by the ship's own arrays, which {@link ComponentRegistry#byCapability} already indexes; nothing here
 * sweeps, solves power or seeds the sweep's runtime ({@link SensorArrayRuntime#peek}).
 */
final class DevSensors {

    private DevSensors() {
    }

    /**
     * @param registry the component registry
     * @param runtime the sweep's live array state
     * @param served each attached load's last served share, by component
     * @param ship the ship
     * @return the header line, then one line per array
     */
    static List<String> inspect(ComponentRegistry registry, SensorArrayRuntime runtime,
            Map<ComponentKey, PowerConsumerShare> served, ShipKey ship) {
        List<ComponentRecord> arrays = registry.byCapability(ship, SensorTypes.SENSOR_ARRAY);
        if (arrays.isEmpty()) {
            return List.of("sensors of " + ship + ": none fitted");
        }
        List<String> lines = new ArrayList<>(arrays.size() + 1);
        lines.add("sensors of " + ship + ": " + arrays.size() + (arrays.size() == 1 ? " array" : " arrays"));
        for (ComponentRecord array : arrays) {
            lines.add(line(array, runtime.peek(ship, array.key()), Optional.ofNullable(served.get(array.key())),
                    runtime.surveyLoans().focusOf(array.key()).isPresent()));
        }
        return List.copyOf(lines);
    }

    private static String line(ComponentRecord array, Optional<SensorArrayState> state,
            Optional<PowerConsumerShare> share, boolean borrowed) {
        Optional<SensorArrayTuning> tuning = SensorTypes.tuningOf(array.typeId())
                .map(standard -> standard.inClass(array.grade()));
        String mode = array.extension()
                .filter(SensorExtension.class::isInstance)
                .map(extension -> ((SensorExtension) extension).mode())
                .map(SensorMode::name)
                .orElse("none");
        if (borrowed) {
            mode = "FOCUSED borrowed=tactical saved=" + mode;
        }
        String heat = state.map(live -> live.heat() + "/" + tuning.map(t -> String.valueOf(t.heatLimit()))
                .orElse("?")).orElse("unswept");
        String power = share.map(found -> found.served() + "/" + found.demand() + "W"
                        + (found.served() < found.demand() ? " shed=" + found.reason().name() : ""))
                .orElse("unserved");
        return "  #" + array.key().value() + " " + array.typeId() + " " + array.grade().name().toLowerCase(Locale.ROOT)
                + " console=" + (SensorTypes.firesControl(array.typeId()) ? "tactical" : "science")
                + " mode=" + mode + " heat=" + heat + " power=" + power
                + " state=" + array.operatingState().name()
                + " at " + array.placement().cell() + " facing " + array.placement().forward();
    }
}
