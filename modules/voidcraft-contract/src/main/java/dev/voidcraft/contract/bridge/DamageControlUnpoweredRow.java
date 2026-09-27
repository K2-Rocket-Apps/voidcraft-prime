package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.power.PowerShedReason;
import java.util.Objects;

/**
 * One piece of intact equipment that is offline because of something upstream of it — not itself
 * damaged, so owed no repair task, but shown so the crew can see why it is dark (ADR-0068).
 *
 * @param type its component type id, {@code namespace:path}, at most {@link #MAX_TYPE_CHARS}
 * @param cellX ship-local x
 * @param cellY ship-local y
 * @param cellZ ship-local z
 * @param reason the committed allocation's reason it was not fed; never {@link PowerShedReason#NONE}
 */
public record DamageControlUnpoweredRow(String type, int cellX, int cellY, int cellZ, PowerShedReason reason) {

    /** The longest type id a row carries. */
    public static final int MAX_TYPE_CHARS = 48;

    public DamageControlUnpoweredRow {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(reason, "reason");
        if (type.isBlank() || type.length() > MAX_TYPE_CHARS) {
            throw new IllegalArgumentException("type must be nonblank and at most " + MAX_TYPE_CHARS + " characters");
        }
        if (reason == PowerShedReason.NONE) {
            throw new IllegalArgumentException("fed equipment is not unpowered");
        }
    }
}
