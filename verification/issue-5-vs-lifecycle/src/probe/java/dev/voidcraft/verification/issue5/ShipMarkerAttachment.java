package dev.voidcraft.verification.issue5;

/**
 * A persisted attachment carrying nothing but a label and the moment it was
 * stamped.
 *
 * <p>It exists to answer one question the issue asks and ADR-0001 refuses to
 * assume: what happens to third-party per-ship state across unload/reload,
 * across a server save and restart, and across a connectivity split. Anything
 * richer would blur the answer — this records the identity of the stamp, so if
 * it comes back the ship carried it, and if it does not, that is the finding.</p>
 *
 * <p>Public no-argument constructor and public accessors because the Valkyrien
 * Skies Jackson serializer is documented to use public getters and creators, and
 * because Valkyrien Skies requires attachment classes to be final.</p>
 */
public final class ShipMarkerAttachment {

    private String marker = "";
    private long stampedAtEpochMs;
    private long stampedOnShipId;

    public ShipMarkerAttachment() {
    }

    public String getMarker() {
        return marker;
    }

    public void setMarker(String marker) {
        this.marker = marker;
    }

    public long getStampedAtEpochMs() {
        return stampedAtEpochMs;
    }

    public void setStampedAtEpochMs(long stampedAtEpochMs) {
        this.stampedAtEpochMs = stampedAtEpochMs;
    }

    public long getStampedOnShipId() {
        return stampedOnShipId;
    }

    public void setStampedOnShipId(long stampedOnShipId) {
        this.stampedOnShipId = stampedOnShipId;
    }
}
