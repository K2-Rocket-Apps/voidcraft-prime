package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Why this adapter's proximity port resolves an {@link ActorKey} by lookup rather than by cast.
 *
 * <p>An earlier revision of {@code VsShipAdapter.Proximity} read the key's {@code long} <i>as</i> a
 * Minecraft entity id and refused anything beyond {@code int} range as
 * {@code ADAPTER_CONTRACT_BROKEN}. The comment beside it argued the refusal was the careful choice,
 * and against aliasing it was — but it was answering the wrong question. {@link ActorKeys#fromUuid}
 * is the only way production mints a player's key, and the values it produces are never entity ids.
 * So every physical station session on a live server was refused, {@code StationProtocol} collapsed
 * that to {@code WRONG_CONTEXT}, and a console that had bound perfectly opened nothing at all.
 *
 * <p>These assertions are the arithmetic that makes the lookup mandatory. They need no server, and
 * they are here rather than in the model module because it is this adapter's assumption they exist
 * to forbid.
 */
class VsActorKeyResolutionTest {

    @Test
    @DisplayName("a UUID-derived actor key never fits in a Minecraft entity id")
    void uuidDerivedKeysAreNotEntityIds() {
        // Deterministic, so this test cannot pass or fail by luck.
        Random random = new Random(20260817L);
        int fits = 0;
        for (int trial = 0; trial < 100_000; trial++) {
            UUID uuid = new UUID(random.nextLong(), random.nextLong());
            if (ActorKeys.fromUuid(uuid).value() <= Integer.MAX_VALUE) {
                fits++;
            }
        }
        assertEquals(0, fits,
                "not one key in a hundred thousand fits in an entity id, so an adapter that casts"
                        + " one refuses every real player");
    }

    @Test
    @DisplayName("the key is the UUID's low bits, so an entity id read of it is meaningless")
    void theKeyIsDerivedFromTheUuidNotFromAnyEntity() {
        UUID uuid = UUID.fromString("da18fbb7-8515-4922-bbdd-e48e6c925c2b");
        ActorKey key = ActorKeys.fromUuid(uuid);
        assertEquals(uuid.getLeastSignificantBits() & Long.MAX_VALUE, key.value());
        assertTrue(key.value() > Integer.MAX_VALUE);
        assertEquals(key, ActorKeys.fromUuid(uuid), "and it is stable, which is what makes the"
                + " adapter's player scan able to find its owner again");
    }

    @Test
    @DisplayName("distinct players get distinct keys, so a scan that matches one matches only one")
    void distinctPlayersGetDistinctKeys() {
        Random random = new Random(4242L);
        Set<Long> keys = new HashSet<>();
        for (int trial = 0; trial < 10_000; trial++) {
            keys.add(ActorKeys.fromUuid(new UUID(random.nextLong(), random.nextLong())).value());
        }
        assertEquals(10_000, keys.size());
    }
}
