package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The brig receivers' cages (plan section 5.12, ADR-0156 D5): the only landing of an involuntary transport aboard a
 * ship. A prisoner stands on the receiver in its 1 x 1 x 2 cell, and the receiver raises {@code voidcraft:brig_field}
 * blocks into the air round that cell (its four sides at both heights, and its ceiling). It owns exactly the cells it
 * filled, as hull defense's breach fields own theirs (ADR-0148): it never writes over anything but air and never removes
 * anything but its own field. A cage drops after {@value #DETENTION_TICKS} ticks, when its receiver loses power or
 * service, or when the Transporter console releases it; whichever comes first. Server thread only.
 */
public final class BrigFields {

    /** How long a receiver holds its prisoner: 60 s (D-13). */
    public static final long DETENTION_TICKS = 1_200L;

    private static final int[][] WALLS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final long PLAN_BASE = 0x5B16_0000_0000L;

    /** One prisoner held. */
    private static final class Detention {
        private final UUID prisoner;
        private final long until;
        private final Set<BlockCell> owned = new LinkedHashSet<>();

        private Detention(UUID prisoner, long until) {
            this.prisoner = prisoner;
            this.until = until;
        }
    }

    private final TransporterSystem system;
    private final ShipBlockPort blocks;
    private final Map<ShipKey, Map<ComponentKey, Detention>> held = new HashMap<>();
    private long nextPlan = PLAN_BASE;

    /**
     * @param system the installations, whose brig receivers these are and which serve their watts
     * @param blocks the ships' blocks
     */
    public BrigFields(TransporterSystem system, ShipBlockPort blocks) {
        this.system = Objects.requireNonNull(system, "system");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        system.useBrigHolding(this::holding);
    }

    /**
     * @param ship a ship
     * @param brig one of her brig receivers
     * @return whether it holds someone
     */
    public boolean holding(ShipKey ship, ComponentKey brig) {
        return held.getOrDefault(ship, Map.of()).containsKey(brig);
    }

    /**
     * The first of an installation's brig receivers that may take a prisoner now: in service, served, holding nobody,
     * with two clear cells above it.
     *
     * @param ship the installation's ship
     * @param installation the installation
     * @return the receiver, in key order, empty when none
     */
    public Optional<ComponentRecord> free(ShipHandle ship, TransporterInstallations.Installation installation) {
        for (ComponentRecord brig : installation.brigs()) {
            if (TransporterInstallations.inService(brig) && !holding(ship.ship(), brig.key())
                    && system.brigServed(ship.ship(), brig.key()) && clear(ship, brig.placement().cell())) {
                return Optional.of(brig);
            }
        }
        return Optional.empty();
    }

    /**
     * Whether a brig receiver still may take the prisoner its transport is bringing: in service, served, holding
     * nobody and clear above.
     *
     * @param ship the ship
     * @param brig the receiver
     * @return whether it may
     */
    public boolean stillFree(ShipHandle ship, ComponentRecord brig) {
        return TransporterInstallations.inService(brig) && !holding(ship.ship(), brig.key())
                && system.brigServed(ship.ship(), brig.key()) && clear(ship, brig.placement().cell());
    }

    /**
     * Holds a prisoner who has just arrived on a brig receiver: raises the cage into the air round their cell.
     *
     * @param ship the ship
     * @param brig the receiver
     * @param prisoner who arrived
     * @param tick the server tick
     */
    public void detain(ShipHandle ship, ComponentRecord brig, UUID prisoner, long tick) {
        Objects.requireNonNull(prisoner, "prisoner");
        Detention detention = new Detention(prisoner, tick + DETENTION_TICKS);
        held.computeIfAbsent(ship.ship(), key -> new LinkedHashMap<>()).put(brig.key(), detention);
        List<BlockMutation> mutations = new ArrayList<>();
        for (BlockCell cell : cage(brig.placement().cell())) {
            if (isAir(ship, cell)) {
                mutations.add(new BlockMutation.SetBlock(cell, TransporterTypes.BRIG_FIELD_BLOCK));
                detention.owned.add(cell);
            }
        }
        if (!mutations.isEmpty() && !blocks.commit(new BlockMutationPlan(ship, new PlanId(nextPlan++), mutations))
                .isAvailable()) {
            detention.owned.clear();
        }
    }

    /**
     * Drops every cage whose time is up or whose receiver is no longer served or in service.
     *
     * @param ship the ship
     * @param tick the server tick
     */
    public void step(ShipHandle ship, long tick) {
        Map<ComponentKey, Detention> detentions = held.get(ship.ship());
        if (detentions == null) {
            return;
        }
        Map<ComponentKey, ComponentRecord> brigs = new HashMap<>();
        for (TransporterSystem.InstallationView view : system.installationsOf(ship.ship())) {
            for (ComponentRecord brig : view.installation().brigs()) {
                brigs.put(brig.key(), brig);
            }
        }
        for (ComponentKey key : List.copyOf(detentions.keySet())) {
            ComponentRecord brig = brigs.get(key);
            if (tick >= detentions.get(key).until || brig == null || !TransporterInstallations.inService(brig)
                    || !system.brigServed(ship.ship(), key)) {
                release(ship, key);
            }
        }
    }

    /**
     * Releases every prisoner an installation's brig receivers hold (the console's RELEASE).
     *
     * @param ship the ship
     * @param installation the installation
     * @return how many were released
     */
    public int release(ShipHandle ship, TransporterInstallations.Installation installation) {
        int released = 0;
        for (ComponentRecord brig : installation.brigs()) {
            if (holding(ship.ship(), brig.key())) {
                release(ship, brig.key());
                released++;
            }
        }
        return released;
    }

    private void release(ShipHandle ship, ComponentKey brig) {
        Map<ComponentKey, Detention> detentions = held.get(ship.ship());
        Detention detention = detentions == null ? null : detentions.remove(brig);
        if (detention == null) {
            return;
        }
        if (detentions.isEmpty()) {
            held.remove(ship.ship());
        }
        List<BlockMutation> mutations = new ArrayList<>();
        for (BlockCell cell : detention.owned) {
            ShipResult<BlockSample> sample = blocks.sample(ship, cell);
            if (sample.isAvailable() && sample.orElseThrow().type().equals(TransporterTypes.BRIG_FIELD_BLOCK)) {
                mutations.add(new BlockMutation.RemoveBlock(cell));
            }
        }
        if (!mutations.isEmpty()) {
            blocks.commit(new BlockMutationPlan(ship, new PlanId(nextPlan++), mutations));
        }
    }

    /**
     * Whether a field cell belongs to a cage held now; a field block nobody owns (left by a crash) removes itself.
     *
     * @param ship the ship
     * @param cell a cell of hers
     * @return whether a held cage owns it
     */
    public boolean owns(ShipKey ship, BlockCell cell) {
        for (Detention detention : held.getOrDefault(ship, Map.of()).values()) {
            if (detention.owned.contains(cell)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param ship a ship
     * @param tick the server tick
     * @return ticks left on her longest detention, 0 when nobody is held
     */
    public long longestHold(ShipKey ship, long tick) {
        long longest = 0;
        for (Detention detention : held.getOrDefault(ship, Map.of()).values()) {
            longest = Math.max(longest, detention.until - tick);
        }
        return Math.max(0, longest);
    }

    /**
     * @param ship a ship
     * @return who each of her brig receivers holds
     */
    public Map<ComponentKey, UUID> prisoners(ShipKey ship) {
        Map<ComponentKey, UUID> prisoners = new LinkedHashMap<>();
        held.getOrDefault(ship, Map.of()).forEach((brig, detention) -> prisoners.put(brig, detention.prisoner));
        return prisoners;
    }

    /** @param ship a ship retired: her cages are forgotten (her blocks go with her) */
    public void forget(ShipKey ship) {
        held.remove(ship);
    }

    /**
     * @param receiver a brig receiver's cell
     * @return the cells its cage fills: the four sides of the prisoner's two cells, and the ceiling over them
     */
    public static List<BlockCell> cage(BlockCell receiver) {
        List<BlockCell> cells = new ArrayList<>();
        for (int height = 1; height <= 2; height++) {
            for (int[] side : WALLS) {
                cells.add(new BlockCell(receiver.x() + side[0], receiver.y() + height, receiver.z() + side[1]));
            }
        }
        cells.add(new BlockCell(receiver.x(), receiver.y() + 3, receiver.z()));
        return cells;
    }

    /** Whether the prisoner's two cells above a receiver are clear. */
    private boolean clear(ShipHandle ship, BlockCell receiver) {
        return isAir(ship, new BlockCell(receiver.x(), receiver.y() + 1, receiver.z()))
                && isAir(ship, new BlockCell(receiver.x(), receiver.y() + 2, receiver.z()));
    }

    private boolean isAir(ShipHandle ship, BlockCell cell) {
        ShipResult<BlockSample> sample = blocks.sample(ship, cell);
        return sample.isAvailable() && sample.orElseThrow().type().equals(BlockTypeId.AIR);
    }
}
