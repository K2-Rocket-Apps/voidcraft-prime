package dev.voidcraft.domain.power;

import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * The type-owned state of one power node component, persisted with its component.
 *
 * <p>Placement lives on {@code ComponentRecord.placement} and physical damage on
 * {@code ComponentRecord.health} — this extension carries only what the component system does not
 * already own: the declared node capacity, the link rating its edges are formed from, and the
 * breaker's commanded switch position. Declared node capacity is watts of generation or demand,
 * or watt-ticks of storage; the link rating remains the topology edge bound.
 *
 * <p>{@code closed} is configuration, not a derived value: it survives restart with the
 * component, which is how a tripped breaker stays tripped across unload/reload. Only a breaker
 * may be open — every other role conducts whenever it is physically able, so a non-breaker with
 * {@code closed == false} is refused at construction rather than silently isolating a conduit.
 *
 * @param typeId which of the five power node types this payload belongs to
 * @param declaredCapacity the node's declared generation, storage, or demand; zero for a conduit
 * @param linkCapacity the rating an edge formed with this node may carry, in abstract units
 * @param closed whether a breaker currently allows flow through its incident links
 */
public record PowerLinkExtension(
        ComponentTypeId typeId, int declaredCapacity, int linkCapacity, boolean closed)
        implements ComponentExtension {

    /** Schema version 1: two big-endian ints and one switch byte. */
    public static final int SCHEMA_VERSION = 1;

    public PowerLinkExtension {
        Objects.requireNonNull(typeId, "typeId");
        if (!PowerTypes.isPowerType(typeId)) {
            throw new IllegalArgumentException(typeId + " is not a power node type");
        }
        if (declaredCapacity < 0) {
            throw new IllegalArgumentException(
                    "declared capacity must not be negative, got " + declaredCapacity);
        }
        if (linkCapacity < 0) {
            throw new IllegalArgumentException(
                    "link capacity must not be negative, got " + linkCapacity);
        }
        if (!closed && !typeId.equals(PowerTypes.BREAKER)) {
            throw new IllegalArgumentException(
                    "only a breaker may be open; " + typeId + " has no switch");
        }
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(Locale.ROOT,
                "power:%s declared=%d link=%d closed=%s",
                typeId.path(), declaredCapacity, linkCapacity, closed);
    }

    /**
     * This extension with a different switch position. Only meaningful on a breaker.
     *
     * @param nextClosed the commanded position
     * @return the updated payload
     */
    public PowerLinkExtension withClosed(boolean nextClosed) {
        return new PowerLinkExtension(typeId, declaredCapacity, linkCapacity, nextClosed);
    }
}
