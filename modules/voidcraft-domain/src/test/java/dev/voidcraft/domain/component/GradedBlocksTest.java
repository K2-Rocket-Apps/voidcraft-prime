package dev.voidcraft.domain.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #271's one block-id rule and the registration helper every graded family uses. */
class GradedBlocksTest {

    private static final BlockTypeId PHASER = new BlockTypeId("voidcraft", "phaser_array");
    private static final ComponentTypeId TYPE = new ComponentTypeId("voidcraft", "test/phaser");
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.COMPONENT_INDEX);

    @Test
    @DisplayName("a variant id is the standard path plus _light or _capital, in the same namespace")
    void variantIds() {
        assertSame(PHASER, GradedBlocks.variant(PHASER, ComponentGrade.STANDARD));
        assertEquals(new BlockTypeId("voidcraft", "phaser_array_light"),
                GradedBlocks.variant(PHASER, ComponentGrade.LIGHT));
        assertEquals(new BlockTypeId("voidcraft", "phaser_array_capital"),
                GradedBlocks.variant(PHASER, ComponentGrade.CAPITAL));
        assertEquals(List.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD, ComponentGrade.CAPITAL,
                        ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC),
                List.copyOf(GradedBlocks.variantsOf(PHASER, ComponentGrade.all()).keySet()), "size order");
        assertEquals(new BlockTypeId("voidcraft", "phaser_array_supercapital"),
                GradedBlocks.variant(PHASER, ComponentGrade.SUPERCAPITAL));
        assertEquals(new BlockTypeId("voidcraft", "phaser_array_strategic"),
                GradedBlocks.variant(PHASER, ComponentGrade.STRATEGIC));
        assertEquals(Map.of(ComponentGrade.STANDARD, PHASER, ComponentGrade.CAPITAL,
                        new BlockTypeId("voidcraft", "phaser_array_capital")),
                GradedBlocks.variantsOf(PHASER, ComponentGrade.standardAndCapital()));
        assertTrue(GradedBlocks.isVariantOf(new BlockTypeId("voidcraft", "phaser_array_light"), PHASER,
                ComponentGrade.all()));
        assertFalse(GradedBlocks.isVariantOf(new BlockTypeId("voidcraft", "phaser_array_light"), PHASER,
                ComponentGrade.standardAndCapital()), "a class the family is not built in is not one of its blocks");
        assertFalse(GradedBlocks.isVariantOf(new BlockTypeId("minecraft", "phaser_array_light"), PHASER,
                ComponentGrade.all()));
    }

    @Test
    @DisplayName("a new family plugs in with one call: every class registered, each told its own class")
    void aNewFamilyPlugsIn() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        GradedBlocks.register(catalog, PHASER, ComponentGrade.all(), TYPE, TOPICS, GradedBlocksTest::discover);
        for (ComponentGrade grade : ComponentGrade.values()) {
            BlockTypeId block = GradedBlocks.variant(PHASER, grade);
            ComponentDiscoveryCatalog.Entry entry = catalog.find(block).orElseThrow();
            assertEquals(TYPE, entry.componentType());
            DiscoveredComponent authored = entry.rule().discover(new BlockSample(new BlockCell(1, 2, 3), block, true))
                    .orElseThrow();
            assertEquals(grade, authored.grade());
            assertEquals(grade.freshHealth(), authored.health());
        }
        assertEquals(TOPICS, catalog.topicsFor(TYPE));
    }

    @Test
    @DisplayName("a rule that authors the wrong class is a defect, thrown, not a quiet standard component")
    void aRuleThatAuthorsTheWrongClassThrows() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        GradedBlocks.register(catalog, PHASER, ComponentGrade.all(), TYPE, TOPICS,
                (sample, grade) -> discover(sample, ComponentGrade.STANDARD));
        BlockTypeId light = GradedBlocks.variant(PHASER, ComponentGrade.LIGHT);
        assertThrows(IllegalStateException.class, () -> catalog.find(light).orElseThrow().rule()
                .discover(new BlockSample(new BlockCell(0, 0, 0), light, true)));
        assertTrue(catalog.find(PHASER).orElseThrow().rule()
                .discover(new BlockSample(new BlockCell(0, 0, 0), PHASER, true)).isPresent());
    }

    @Test
    @DisplayName("a refusal passes through, and a family must have a standard block")
    void refusalsAndStandardRequirement() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        GradedBlocks.register(catalog, PHASER, ComponentGrade.all(), TYPE, TOPICS, (sample, grade) -> Optional.empty());
        assertTrue(catalog.find(GradedBlocks.variant(PHASER, ComponentGrade.CAPITAL)).orElseThrow().rule()
                .discover(new BlockSample(new BlockCell(0, 0, 0), PHASER, true)).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> GradedBlocks.register(new ComponentDiscoveryCatalog(),
                PHASER, Set.of(ComponentGrade.CAPITAL), TYPE, TOPICS, GradedBlocksTest::discover));
    }

    private static Optional<DiscoveredComponent> discover(BlockSample sample, ComponentGrade grade) {
        return Optional.of(new DiscoveredComponent(TYPE,
                new ComponentPlacement(sample.cell(), new ModelVector(0, 1, 0)),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(), grade));
    }
}
