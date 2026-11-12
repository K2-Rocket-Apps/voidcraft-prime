package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.TransporterTuning;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Which pads, emitters and buffers belong to which core (ADR-0152 D1, plan section 5.1): a pure function of one ship's
 * component records, computed when her component index changes, never per tick.
 *
 * <p>Every bindable part binds to the nearest core whose binding radius (ship-local Chebyshev distance, by the core's
 * class) reaches it; a part two cores reach equally binds to the core with the lower key, so the answer never depends
 * on iteration order. An emitter is paired with a pad when it stands directly above that pad's standing cells in the
 * same column, {@link #MIN_EMITTER_HEIGHT} to {@link #EMITTER_REACH} cells above the pad. The plan's further rule that
 * parts share a compartment with their core arrives with the compartment catalog in T8 (ADR-0152 amendment 2).
 */
public final class TransporterInstallations {

    /** How far above a pad its emitter may hang, in cells (plan section 5.4: the Strake's is 6). */
    public static final int EMITTER_REACH = 6;

    /** How close above a pad its emitter may hang: clear of both standing cells (the Endeavour's is 3). */
    public static final int MIN_EMITTER_HEIGHT = 3;

    private TransporterInstallations() {
    }

    /**
     * One installation: a core and what it binds.
     *
     * @param core the core
     * @param tuning the core's class
     * @param pads its pads, in key order
     * @param emitters its emitters, in key order
     * @param buffers its pattern buffers, in key order
     * @param emitterOver each pad's emitter, by pad key, when one hangs over it
     * @param brigs its brig receivers, in key order (plan section 5.12)
     */
    public record Installation(ComponentRecord core, TransporterTuning tuning, List<ComponentRecord> pads,
            List<ComponentRecord> emitters, List<ComponentRecord> buffers,
            Map<ComponentKey, ComponentKey> emitterOver, List<ComponentRecord> brigs) {

        /**
         * An installation with no brig receiver.
         *
         * @param core the core
         * @param tuning the core's class
         * @param pads its pads
         * @param emitters its emitters
         * @param buffers its buffers
         * @param emitterOver each pad's emitter
         */
        public Installation(ComponentRecord core, TransporterTuning tuning, List<ComponentRecord> pads,
                List<ComponentRecord> emitters, List<ComponentRecord> buffers,
                Map<ComponentKey, ComponentKey> emitterOver) {
            this(core, tuning, pads, emitters, buffers, emitterOver, List.of());
        }

        public Installation {
            brigs = List.copyOf(brigs);
            Objects.requireNonNull(core, "core");
            Objects.requireNonNull(tuning, "tuning");
            pads = List.copyOf(pads);
            emitters = List.copyOf(emitters);
            buffers = List.copyOf(buffers);
            emitterOver = Map.copyOf(emitterOver);
        }

        /** @return the pads still in service: not inoperative or destroyed */
        public List<ComponentRecord> padsInService() {
            return pads.stream().filter(TransporterInstallations::inService).toList();
        }

        /** @return true when at least one buffer is in service */
        public boolean hasBuffer() {
            return buffers.stream().anyMatch(TransporterInstallations::inService);
        }
    }

    /**
     * Binds one ship's transporter parts.
     *
     * @param cores the ship's cores
     * @param parts the ship's pads, emitters and buffers
     * @return the installations, in core key order; parts no core reaches are in none
     */
    public static List<Installation> bind(List<ComponentRecord> cores, List<ComponentRecord> parts) {
        Objects.requireNonNull(cores, "cores");
        Objects.requireNonNull(parts, "parts");
        List<ComponentRecord> sortedCores = new ArrayList<>();
        for (ComponentRecord core : cores) {
            if (TransporterTypes.coreTuningOf(core).isPresent()) {
                sortedCores.add(core);
            }
        }
        sortedCores.sort(Comparator.comparingLong(record -> record.key().value()));
        Map<ComponentKey, List<ComponentRecord>> bound = new LinkedHashMap<>();
        for (ComponentRecord core : sortedCores) {
            bound.put(core.key(), new ArrayList<>());
        }
        List<ComponentRecord> sortedParts = new ArrayList<>(parts);
        sortedParts.sort(Comparator.comparingLong(record -> record.key().value()));
        for (ComponentRecord part : sortedParts) {
            nearestCore(sortedCores, part.placement().cell())
                    .ifPresent(core -> bound.get(core.key()).add(part));
        }
        List<Installation> installations = new ArrayList<>();
        for (ComponentRecord core : sortedCores) {
            List<ComponentRecord> pads = new ArrayList<>();
            List<ComponentRecord> emitters = new ArrayList<>();
            List<ComponentRecord> buffers = new ArrayList<>();
            List<ComponentRecord> brigs = new ArrayList<>();
            for (ComponentRecord part : bound.get(core.key())) {
                if (TransporterTypes.PAD.equals(part.typeId())) {
                    pads.add(part);
                } else if (TransporterTypes.EMITTER.equals(part.typeId())) {
                    emitters.add(part);
                } else if (TransporterTypes.PATTERN_BUFFER.equals(part.typeId())) {
                    buffers.add(part);
                } else if (TransporterTypes.BRIG_RECEIVER.equals(part.typeId())) {
                    brigs.add(part);
                }
            }
            installations.add(new Installation(core, TransporterTypes.coreTuningOf(core).orElseThrow(), pads, emitters,
                    buffers, pairEmitters(pads, emitters), brigs));
        }
        return List.copyOf(installations);
    }

    /**
     * @param record a component
     * @return true unless it is inoperative or destroyed
     */
    public static boolean inService(ComponentRecord record) {
        ComponentOperatingState state = record.operatingState();
        return state != ComponentOperatingState.INOPERATIVE && state != ComponentOperatingState.DESTROYED;
    }

    private static Optional<ComponentRecord> nearestCore(List<ComponentRecord> cores, BlockCell cell) {
        ComponentRecord best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (ComponentRecord core : cores) {
            int distance = chebyshev(core.placement().cell(), cell);
            int radius = TransporterTypes.coreTuningOf(core).orElseThrow().bindingRadius();
            if (distance <= radius && distance < bestDistance) {
                best = core;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    private static Map<ComponentKey, ComponentKey> pairEmitters(List<ComponentRecord> pads,
            List<ComponentRecord> emitters) {
        Map<ComponentKey, ComponentKey> pairs = new LinkedHashMap<>();
        for (ComponentRecord pad : pads) {
            BlockCell padCell = pad.placement().cell();
            ComponentRecord nearest = null;
            for (ComponentRecord emitter : emitters) {
                BlockCell cell = emitter.placement().cell();
                int height = cell.y() - padCell.y();
                if (cell.x() == padCell.x() && cell.z() == padCell.z() && height >= MIN_EMITTER_HEIGHT
                        && height <= EMITTER_REACH
                        && (nearest == null || height < nearest.placement().cell().y() - padCell.y())) {
                    nearest = emitter;
                }
            }
            if (nearest != null) {
                pairs.put(pad.key(), nearest.key());
            }
        }
        return pairs;
    }

    private static int chebyshev(BlockCell a, BlockCell b) {
        return Math.max(Math.abs(a.x() - b.x()), Math.max(Math.abs(a.y() - b.y()), Math.abs(a.z() - b.z())));
    }
}
