package dev.voidcraft.adapter.fabric.match;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Removes a match's crew entity that belongs to no match now running, as it loads (Issue #315, ADR-0124 D5).
 *
 * <p>Vanilla saves an entity in the chunk it stands in. A server that dies mid-match leaves its NPC crew (#336) saved
 * wherever their ship was, and those chunks load only when something goes near them, long after the crash sweep has
 * run. So every entity that loads carrying the generic match tag and not the running match's own tag is queued here
 * and discarded at the end of that server tick (never inside the load callback, while the level is adding it).
 *
 * <p>One set lookup per loaded entity, and only for an entity that carries tags at all. Global Fabric callbacks,
 * registered once per process; server thread only.
 */
public final class MatchEntityGuard {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-match");

    /** The tags a guard judges by. */
    public interface Rule {
        /** @return the tag every match entity carries */
        String matchTag();

        /** @return the tag the running match's entities also carry; one no entity carries while there is none */
        String runningTag();
    }

    private static volatile Rule rule;
    private static boolean registered;
    private static final List<Entity> DOOMED = new ArrayList<>();
    private static long removed;

    private MatchEntityGuard() {
    }

    /**
     * Installs the rule, or removes it with {@code null} when the server stops.
     *
     * @param newRule the tags, or null
     */
    public static synchronized void install(Rule newRule) {
        rule = newRule;
        synchronized (DOOMED) {
            DOOMED.clear();
        }
        if (registered) {
            return;
        }
        registered = true;
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> judge(entity));
        ProfileCallbacks.end(TickWork.MATCH, server -> discardQueued());
    }

    /**
     * A rule from two suppliers.
     *
     * @param matchTag the generic tag
     * @param runningTag the running match's tag
     * @return the rule
     */
    public static Rule rule(String matchTag, Supplier<String> runningTag) {
        Objects.requireNonNull(matchTag, "matchTag");
        Objects.requireNonNull(runningTag, "runningTag");
        return new Rule() {
            @Override
            public String matchTag() {
                return matchTag;
            }

            @Override
            public String runningTag() {
                return runningTag.get();
            }
        };
    }

    /** @return how many entities this guard has removed since the process started */
    public static long removed() {
        return removed;
    }

    static boolean strays(java.util.Set<String> tags, Rule current) {
        return tags.contains(current.matchTag()) && !tags.contains(current.runningTag());
    }

    private static void judge(Entity entity) {
        Rule current = rule;
        if (current == null || entity instanceof Player || entity.getTags().isEmpty()) {
            return;
        }
        if (strays(entity.getTags(), current)) {
            synchronized (DOOMED) {
                DOOMED.add(entity);
            }
        }
    }

    private static void discardQueued() {
        List<Entity> now;
        synchronized (DOOMED) {
            if (DOOMED.isEmpty()) {
                return;
            }
            now = List.copyOf(DOOMED);
            DOOMED.clear();
        }
        for (Entity entity : now) {
            if (!entity.isRemoved()) {
                LOGGER.info("match entity guard: removed {} ({}) at {}: it carries {} and belongs to no running match",
                        entity.getStringUUID(), BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()),
                        entity.blockPosition(), rule == null ? "the match tag" : rule.matchTag());
                entity.discard();
                removed++;
            }
        }
    }
}
