package dev.voidcraft.replication.sensor;

import dev.voidcraft.contract.sensor.TacticalPictureProjection;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * When a reader of a ship's screens is owed its tactical picture: change-only, on the Science report's
 * own two gates ({@link ScienceReportCadence}), plus a change of ship or of whether the bridge is
 * manned, which always goes out at once.
 *
 * <p>The picture is the Tactical seat's report, so its bandwidth behaviour is that report's: a picture
 * that only aged is re-sent once a second, a structural change (a contact, a designation, a lock moving)
 * goes out at the next publish interval, and nothing is ever sent twice unchanged. A reader who leaves
 * the screen's range is told once, by {@link #retain}, so the client stops drawing a picture it is no
 * longer being sent.
 *
 * <p>Server game thread only.
 */
public final class TacticalPictureCadence {

    private final ScienceReportCadence pictures = new ScienceReportCadence();
    private final Map<Long, Key> keys = new LinkedHashMap<>();

    /**
     * @param actor the reader's actor id
     * @param ship the ship whose screens they read
     * @param picture that ship's picture
     * @param tick the publishing tick
     * @return whether the picture should be sent now
     */
    public boolean due(long actor, ShipKey ship, TacticalPictureProjection picture, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(picture, "picture");
        Key last = keys.get(actor);
        if (last == null || !last.equals(new Key(ship, picture.manned()))) {
            return true;
        }
        return pictures.due(actor, picture.picture(), tick);
    }

    /**
     * Records that a picture was queued.
     *
     * @param actor the reader
     * @param ship the ship
     * @param picture what was sent
     * @param tick when
     */
    public void sent(long actor, ShipKey ship, TacticalPictureProjection picture, long tick) {
        keys.put(actor, new Key(Objects.requireNonNull(ship, "ship"), picture.manned()));
        pictures.sent(actor, picture.picture(), tick);
    }

    /**
     * Forgets every reader not entitled this publish.
     *
     * @param entitled the readers entitled now
     * @return the readers who had been sent a picture and are no longer entitled, to be told to clear it
     */
    public Set<Long> retain(Set<Long> entitled) {
        Set<Long> retired = new LinkedHashSet<>(keys.keySet());
        retired.removeAll(entitled);
        keys.keySet().retainAll(entitled);
        pictures.retain(entitled);
        return Set.copyOf(retired);
    }

    /**
     * Forgets one reader whose connection closed.
     *
     * @param actor the reader
     */
    public void disconnect(long actor) {
        keys.remove(actor);
        Set<Long> others = new LinkedHashSet<>(keys.keySet());
        pictures.retain(others);
    }

    private record Key(ShipKey ship, boolean manned) {
    }
}
