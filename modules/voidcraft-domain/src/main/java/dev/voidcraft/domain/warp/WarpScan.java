package dev.voidcraft.domain.warp;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.warp.WarpFieldReading;
import dev.voidcraft.model.warp.WarpScannerClasses;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0186: what a warp scanner reads of another ship's forming warp field, by its class. Pure: the runtime gives it
 * the server's truth of her drive ({@link Field}) and how far away she is, and it keeps only what the class may tell.
 * A field forms while she charges, waits ready and spins up; an armed drive still checking its guards draws no power
 * into one, and a ship gone to warp has left. Whether her stealth hides her from a crew is decided before this is
 * asked: a hidden ship is not read.
 */
public final class WarpScan {

    /**
     * The server's truth of one ship's forming field. Never sent: {@link #read} reduces it.
     *
     * @param state where her drive is
     * @param chargePermille how full her field is, 0 to 1000
     * @param kind her drive
     * @param coilClass her coils' class, the lowest that works
     * @param coils how many coils she carries, at least one
     * @param leg the lane she is lined up on
     * @param etaTicks the server's best figure for how long until she arrives at the lane's end, ticks
     * @param setFactor the factor she will fly at, 1 to 9
     * @param topFactor the highest her coils and core reach, at least {@code setFactor}
     */
    public record Field(Warp.State state, int chargePermille, Warp.Kind kind, ComponentGrade coilClass, int coils,
            WarpLeg leg, long etaTicks, int setFactor, int topFactor) {
        public Field {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(coilClass, "coilClass");
            Objects.requireNonNull(leg, "leg");
            if (chargePermille < 0 || chargePermille > 1000 || coils < 1 || etaTicks < 0
                    || setFactor < WarpFactors.MIN || setFactor > topFactor || topFactor > WarpFactors.MAX) {
                throw new IllegalArgumentException("invalid warp field");
            }
        }

        /** A field whose factors do not matter to the caller: factor 1 of 1. */
        public Field(Warp.State state, int chargePermille, Warp.Kind kind, ComponentGrade coilClass, int coils,
                WarpLeg leg, long etaTicks) {
            this(state, chargePermille, kind, coilClass, coils, leg, etaTicks, WarpFactors.MIN, WarpFactors.MIN);
        }
    }

    private WarpScan() {
    }

    /**
     * @param state where a drive is
     * @return whether its field is forming, and so can be heard
     */
    public static boolean forming(Warp.State state) {
        return state == Warp.State.CHARGING || state == Warp.State.READY || state == Warp.State.ENGAGING;
    }

    /**
     * @param scanner the class of the scanner that reads, empty when the ship has none that can
     * @param distanceMetres how far away she is
     * @param field her drive, as the server holds it
     * @return what the scanner reads, or empty when it hears nothing
     */
    public static Optional<WarpFieldReading> read(Optional<ComponentGrade> scanner, double distanceMetres,
            Field field) {
        Objects.requireNonNull(scanner, "scanner");
        Objects.requireNonNull(field, "field");
        if (scanner.isEmpty() || !forming(field.state()) || !Double.isFinite(distanceMetres)
                || distanceMetres > WarpScannerClasses.rangeMetres(scanner.get(), field.kind())) {
            return Optional.empty();
        }
        ComponentGrade grade = scanner.get();
        if (!WarpScannerClasses.readsCharge(grade)) {
            return Optional.of(WarpFieldReading.charging());
        }
        boolean spinning = field.state() == Warp.State.ENGAGING;
        int charge = spinning ? 1000 : field.chargePermille();
        if (!WarpScannerClasses.readsLane(grade)) {
            return Optional.of(new WarpFieldReading(Optional.of(field.state()), charge, spinning, Optional.empty(), 0,
                    Optional.empty(), Optional.empty(), "", "", WarpFieldReading.UNKNOWN, Optional.empty()));
        }
        return Optional.of(new WarpFieldReading(Optional.of(field.state()), charge, spinning,
                Optional.of(field.coilClass()), Math.min(255, field.coils()), Optional.of(field.leg().lane()),
                Optional.of(field.leg().to()), name(field.leg().fromName(), field.leg().from()),
                name(field.leg().toName(), field.leg().to()),
                WarpScannerClasses.readsEta(grade) ? field.etaTicks() : WarpFieldReading.UNKNOWN,
                Optional.of(field.kind()), field.setFactor(), field.topFactor()));
    }

    private static String name(String name, dev.voidcraft.model.celestial.CelestialKey key) {
        return WarpFieldReading.fit(name.isBlank() ? key.path() : name);
    }
}
