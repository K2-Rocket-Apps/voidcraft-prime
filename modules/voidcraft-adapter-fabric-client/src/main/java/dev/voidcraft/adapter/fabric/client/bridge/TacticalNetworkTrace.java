package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.sensor.PowerNetworkReading;
import java.util.Arrays;
import java.util.List;

/** Display only. A trace can only complete a pick from the same still-disclosed seat report. */
final class TacticalNetworkTrace {
    private List<PowerNetworkReading> known = List.of();
    private final double[] progress = new double[PowerNetworkReading.MAX_INDEX];
    private final long[] found = new long[PowerNetworkReading.MAX_INDEX];
    private long token, last;
    private PowerNetworkReading wanted;

    void cancel() {
        wanted = null;
    }

    void prefer(PowerNetworkReading bus) {
        wanted = known.contains(bus) && progress(bus) < 1 && !bus.equals(wanted) ? bus : null;
    }

    boolean waiting(PowerNetworkReading bus) {
        return bus.equals(wanted);
    }

    double progress(PowerNetworkReading bus) {
        return known.contains(bus) ? progress[bus.index() - 1] : 0;
    }

    long foundAt(PowerNetworkReading bus) {
        return found[bus.index() - 1];
    }

    PowerNetworkReading step(long contact, List<PowerNetworkReading> buses, long now, boolean reduced) {
        if (contact != token || !known.equals(buses)) {
            cancel();
            Arrays.fill(progress, 0);
            Arrays.fill(found, 0);
            known = List.copyOf(buses);
            token = contact;
            last = now;
        }
        double elapsed = Math.max(0, Math.min(100, now - last));
        last = now;
        if (contact <= 0) {
            return null;
        }
        PowerNetworkReading picked = null;
        for (var bus : known) {
            int i = bus.index() - 1;
            if (progress[i] == 1 || wanted != null && !waiting(bus) && !reduced) {
                continue;
            }
            progress[i] = reduced ? 1 : Math.min(1, progress[i] + elapsed / (waiting(bus) ? 380 : 620));
            if (progress[i] == 1) {
                found[i] = reduced ? now - 1000 : now;
                if (waiting(bus)) {
                    picked = bus;
                    cancel();
                }
            }
            if (!reduced) {
                break;
            }
        }
        return picked;
    }
}
