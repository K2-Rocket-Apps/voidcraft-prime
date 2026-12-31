package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.warp.WarpScannerClasses;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * ADR-0186: the warp scanner, one component family ({@code sensor/warp_scanner}) in all five classes, authored by five
 * blocks. It is not a sensor array: it finds no contacts and earns no scan tier. It hears warp fields forming, and its
 * class decides how far ({@link WarpScannerClasses#rangeMetres}) and what it may tell ({@link WarpScannerClasses}).
 * It is a continuous power load, like a search array, so a brown-out blinds it. Its own capability, so the contact
 * sweep never finds it and it is never found by scanning a hull.
 */
public final class WarpScannerTypes {

    /** The component a placed warp scanner authors. */
    public static final ComponentTypeId WARP_SCANNER = new ComponentTypeId("voidcraft", "sensor/warp_scanner");

    /** Declared by the scanner; how the warp scan and the power solve find it. */
    public static final CapabilityId CAPABILITY = new CapabilityId("voidcraft", "sensor/warp_scanner");

    /** The standard scanner block; {@code _light}, {@code _capital} and the rest author the other classes. */
    public static final BlockTypeId WARP_SCANNER_BLOCK = new BlockTypeId("voidcraft", WarpScannerClasses.BLOCK_PATH);

    /** Every class it is built in. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** It is a power load, so the power view depends on it. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    /** It hears all round: how it is turned is only how it looks. */
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    /** Why a scanner reads nothing, the worst cause first; {@link #NONE} when it reads. */
    public enum Blindness {
        /** It reads. */
        NONE,
        /** Destroyed. */
        DESTROYED,
        /** Below half its health, or knocked out. */
        DAMAGED,
        /** The last power solve did not serve it. */
        UNPOWERED,
        /** Her own coils are over their heat limit, and their field drowns out any other. */
        HOT
    }

    private WarpScannerTypes() {
    }

    /**
     * @param record a live component
     * @return whether it is a warp scanner
     */
    public static boolean isScanner(ComponentRecord record) {
        return WARP_SCANNER.equals(Objects.requireNonNull(record, "record").typeId());
    }

    /**
     * @param record a warp scanner
     * @param powered whether the last power solve served it
     * @param hot whether her own coils are over their heat limit
     * @return why it reads nothing, or {@link Blindness#NONE}
     */
    public static Blindness blindness(ComponentRecord record, boolean powered, boolean hot) {
        Objects.requireNonNull(record, "record");
        if (record.operatingState() == ComponentOperatingState.DESTROYED || record.health().current() <= 0) {
            return Blindness.DESTROYED;
        }
        if (record.operatingState() == ComponentOperatingState.INOPERATIVE
                || 2L * record.health().current() < record.health().maximum()) {
            return Blindness.DAMAGED;
        }
        if (!powered) {
            return Blindness.UNPOWERED;
        }
        return hot ? Blindness.HOT : Blindness.NONE;
    }

    /**
     * The scanner a ship reads with: the largest class that is not blind, and between equals the lowest key, so the
     * answer never depends on the order her components were read in.
     *
     * @param scanners her warp scanners
     * @param powered whether the last power solve served a component
     * @param hot whether her own coils are over their heat limit
     * @return the one that reads, or empty when every one is blind
     */
    public static Optional<ComponentRecord> reading(Collection<ComponentRecord> scanners,
            Predicate<ComponentKey> powered, boolean hot) {
        Objects.requireNonNull(scanners, "scanners");
        Objects.requireNonNull(powered, "powered");
        ComponentRecord best = null;
        for (ComponentRecord scanner : scanners) {
            if (!isScanner(scanner) || !GRADES.contains(scanner.grade())
                    || blindness(scanner, powered.test(scanner.key()), hot) != Blindness.NONE) {
                continue;
            }
            if (best == null || scanner.grade().sizeRank() > best.grade().sizeRank()
                    || (scanner.grade() == best.grade() && scanner.key().value() < best.key().value())) {
                best = scanner;
            }
        }
        return Optional.ofNullable(best);
    }

    /** @return the scanner's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(WARP_SCANNER, Set.of(CAPABILITY)).withSupportedGrades(GRADES);
    }

    /**
     * Adds the scanner's descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }

    /**
     * Adds the scanner's discovery rules, one per class block, to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerDiscoveryInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(Objects.requireNonNull(catalog, "catalog"), WARP_SCANNER_BLOCK, GRADES, WARP_SCANNER,
                TOPICS, (sample, grade) -> Optional.of(new DiscoveredComponent(WARP_SCANNER,
                        new ComponentPlacement(sample.cell(), UP), grade.freshHealth(),
                        ComponentOperatingState.OPERATIONAL, Optional.empty(), grade)));
    }
}
