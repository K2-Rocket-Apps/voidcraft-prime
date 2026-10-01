package dev.voidcraft.domain.component;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * How one component family's standard block id becomes its light and capital block ids, and how
 * a discovery rule is registered for every class the family is built in (Issue #271, ADR-0070).
 *
 * <p><b>A class is a block, not a type.</b> {@code voidcraft:beam_mount_light} authors the same
 * {@code voidcraft:weapon/beam_mount} component type that {@code voidcraft:beam_mount} does; what
 * differs is the {@link ComponentGrade} on the record, which every system reads to pick its
 * tuning. So the ids follow one rule — the standard path, then {@code _light} or
 * {@code _capital} — and this class is the only place that spells it. The Fabric {@code *Ids}
 * classes repeat the strings because they must name Minecraft {@code ResourceLocation}s, and a
 * bootstrap test holds the two sides to this rule, exactly as {@code ThrusterBlockRegistrationTest}
 * holds the standard ids to their {@code BlockTypeId}s.
 *
 * <p><b>Adding a family</b> (a phaser array, a tractor emitter) is: give its descriptor
 * {@code withSupportedGrades}, register its rule through {@link #register} with the grades it
 * comes in, let its system look its tuning up by {@code record.grade()}, and add the block ids and
 * assets on the Fabric side. Nothing here names any family.
 */
public final class GradedBlocks {

    private GradedBlocks() {
    }

    /**
     * What a placed block of one class authors.
     *
     * <p>Identical in contract to {@link ComponentDiscoveryRule#discover}, with the class the
     * sampled block names passed in, so one function serves every class of a family and the
     * standard block's output cannot drift from its variants'.
     */
    @FunctionalInterface
    public interface GradedRule {

        /**
         * @param sample the sampled block
         * @param grade the class the sampled block id names
         * @return registry input whose grade must be {@code grade}, or empty to refuse
         */
        Optional<DiscoveredComponent> discover(BlockSample sample, ComponentGrade grade);
    }

    /**
     * The block id of one class of a family.
     *
     * @param standard the family's standard block id
     * @param grade the class
     * @return {@code standard} itself for {@link ComponentGrade#STANDARD}, otherwise the same
     *     namespace with {@code _light} or {@code _capital} appended to the path
     */
    public static BlockTypeId variant(BlockTypeId standard, ComponentGrade grade) {
        Objects.requireNonNull(standard, "standard");
        Objects.requireNonNull(grade, "grade");
        if (grade == ComponentGrade.STANDARD) {
            return standard;
        }
        return new BlockTypeId(standard.namespace(), standard.path() + "_" + grade.id());
    }

    /**
     * Every block id a family is built as, keyed by class in size order.
     *
     * @param standard the family's standard block id
     * @param grades the classes the family comes in
     * @return an unmodifiable map from class to block id
     */
    public static Map<ComponentGrade, BlockTypeId> variantsOf(
            BlockTypeId standard, Set<ComponentGrade> grades) {
        Objects.requireNonNull(standard, "standard");
        Objects.requireNonNull(grades, "grades");
        Map<ComponentGrade, BlockTypeId> variants = new LinkedHashMap<>();
        for (ComponentGrade grade : ComponentGrade.values()) {
            if (grades.contains(grade)) {
                variants.put(grade, variant(standard, grade));
            }
        }
        return Collections.unmodifiableMap(variants);
    }

    /**
     * Whether a block id is any class of a family.
     *
     * @param block the sampled block id
     * @param standard the family's standard block id
     * @param grades the classes the family comes in
     * @return true when {@code block} is one of them
     */
    public static boolean isVariantOf(
            BlockTypeId block, BlockTypeId standard, Set<ComponentGrade> grades) {
        Objects.requireNonNull(block, "block");
        return variantsOf(standard, grades).containsValue(block);
    }

    /**
     * Registers one family's rule once per class it comes in.
     *
     * <p>The rule is called with the class its sampled block names; a result in any other class
     * is a defect in the rule, not a routine refusal, and is thrown, exactly as discovery throws
     * on a rule that names an undeclared type.
     *
     * @param catalog the discovery catalog
     * @param standard the family's standard block id
     * @param grades the classes the family comes in; must include {@link ComponentGrade#STANDARD}
     * @param type the component type every class authors
     * @param topics what a placed or broken block of any class invalidates
     * @param rule what a block of one class authors
     */
    public static void register(
            ComponentDiscoveryCatalog catalog,
            BlockTypeId standard,
            Set<ComponentGrade> grades,
            ComponentTypeId type,
            Set<InvalidationTopic> topics,
            GradedRule rule) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(topics, "topics");
        Objects.requireNonNull(rule, "rule");
        if (!grades.contains(ComponentGrade.STANDARD)) {
            throw new IllegalArgumentException("every family has a standard block, got " + grades);
        }
        for (Map.Entry<ComponentGrade, BlockTypeId> variant : variantsOf(standard, grades).entrySet()) {
            ComponentGrade grade = variant.getKey();
            catalog.register(variant.getValue(), type, topics, sample -> {
                Optional<DiscoveredComponent> authored = rule.discover(sample, grade);
                if (authored.isPresent() && authored.get().grade() != grade) {
                    throw new IllegalStateException("rule for " + variant.getValue()
                            + " authored class " + authored.get().grade() + ", not " + grade);
                }
                return authored;
            });
        }
    }
}
