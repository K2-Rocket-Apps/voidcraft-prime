package dev.voidcraft.domain.component;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Maps physical block types to the component shape they author.
 *
 * <p>The catalog starts empty. It contains no gameplay block assumptions; the issue that registers
 * a real component owns its physical rule and downstream dependency topics.
 */
public final class ComponentDiscoveryCatalog {

    private final Map<BlockTypeId, Entry> byBlock = new LinkedHashMap<>();
    private final Map<ComponentTypeId, LinkedHashSet<InvalidationTopic>> topicsByType =
            new LinkedHashMap<>();

    /** Registers one block type exactly once. */
    public void register(
            BlockTypeId blockType,
            ComponentTypeId componentType,
            Set<InvalidationTopic> topics,
            ComponentDiscoveryRule rule) {
        Objects.requireNonNull(blockType, "blockType");
        Objects.requireNonNull(componentType, "componentType");
        Objects.requireNonNull(topics, "topics");
        Objects.requireNonNull(rule, "rule");
        Set<InvalidationTopic> copiedTopics = Set.copyOf(topics);
        if (copiedTopics.isEmpty()) {
            throw new IllegalArgumentException("a discovery rule must name downstream topics");
        }
        Entry entry = new Entry(componentType, copiedTopics, rule);
        if (byBlock.putIfAbsent(blockType, entry) != null) {
            throw new IllegalArgumentException("duplicate discovery rule for " + blockType);
        }
        topicsByType.computeIfAbsent(componentType, ignored -> new LinkedHashSet<>())
                .addAll(copiedTopics);
    }

    /** Returns the rule for a sampled block, if that block authors a component. */
    public Optional<Entry> find(BlockTypeId blockType) {
        return Optional.ofNullable(byBlock.get(Objects.requireNonNull(blockType, "blockType")));
    }

    /** Downstream topics declared by every physical rule for this component type. */
    public Set<InvalidationTopic> topicsFor(ComponentTypeId typeId) {
        Set<InvalidationTopic> topics = topicsByType.get(Objects.requireNonNull(typeId, "typeId"));
        return topics == null ? Set.of(InvalidationTopic.COMPONENT_INDEX) : Set.copyOf(topics);
    }

    /** One immutable physical rule registration. */
    public record Entry(
            ComponentTypeId componentType,
            Set<InvalidationTopic> topics,
            ComponentDiscoveryRule rule) {

        public Entry {
            Objects.requireNonNull(componentType, "componentType");
            Objects.requireNonNull(topics, "topics");
            Objects.requireNonNull(rule, "rule");
            topics = Set.copyOf(topics);
        }
    }
}
