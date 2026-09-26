package dev.voidcraft.client.alert;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Decides when an alert sounds: on the edge, never on the level.
 *
 * <p>A cue is raised when an alert appears on a surface or its level rises, not while it stays up,
 * so a held reactor alarm chimes once rather than every frame. Each severity may sound at most once
 * per {@link #MIN_REPEAT_TICKS}, so a burst that brings six caution alerts up in one delivery is one
 * chime, and a klaxon is never masked by the chime it arrived with: only the worst new edge in one
 * update sounds.
 */
public final class AlertCueTracker {

    /** The fewest client ticks between two cues of the same severity. */
    public static final int MIN_REPEAT_TICKS = 40;

    private final Map<ShipAlertKind, AlertLevel> shown = new EnumMap<>(ShipAlertKind.class);
    private final Map<AlertLevel, Long> lastCue = new EnumMap<>(AlertLevel.class);

    /**
     * Compares one surface's display against the last one and raises at most one cue.
     *
     * @param display what is shown now, or null when nothing is
     * @param clientTick the current client tick
     * @param sink where a raised cue goes
     * @return the cue raised, if any
     */
    public Optional<AlertCue> update(ShipAlertBoard.Display display, long clientTick, AlertCueSink sink) {
        Objects.requireNonNull(sink, "sink");
        Map<ShipAlertKind, AlertLevel> now = new EnumMap<>(ShipAlertKind.class);
        if (display != null) {
            for (ShipAlertEntry row : display.rows()) {
                now.put(row.kind(), row.level());
            }
        }
        ShipAlertKind worstKind = null;
        AlertLevel worst = AlertLevel.NOMINAL;
        for (Map.Entry<ShipAlertKind, AlertLevel> entry : now.entrySet()) {
            AlertLevel before = shown.get(entry.getKey());
            boolean rose = before == null || entry.getValue().compareTo(before) > 0;
            if (rose && entry.getValue().compareTo(worst) > 0) {
                worst = entry.getValue();
                worstKind = entry.getKey();
            }
        }
        shown.clear();
        shown.putAll(now);
        if (worstKind == null) {
            return Optional.empty();
        }
        Long last = lastCue.get(worst);
        if (last != null && clientTick - last < MIN_REPEAT_TICKS) {
            return Optional.empty();
        }
        lastCue.put(worst, clientTick);
        AlertCue cue = AlertCue.forLevel(worst);
        sink.raise(cue, worstKind);
        return Optional.of(cue);
    }
}
