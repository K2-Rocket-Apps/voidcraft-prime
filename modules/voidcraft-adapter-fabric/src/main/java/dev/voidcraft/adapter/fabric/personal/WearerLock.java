package dev.voidcraft.adapter.fabric.personal;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

/** A collapse cannot be cancelled by equipping a spare, changing level or relogging. */
final class WearerLock extends SavedData {
    private final Map<UUID, Long> until = new HashMap<>();

    static WearerLock get(ServerPlayer owner) {
        return owner.serverLevel().getServer().overworld().getDataStorage().computeIfAbsent(tag -> {
            var locks = new WearerLock();
            for (var key : tag.getAllKeys()) locks.until.put(UUID.fromString(key), tag.getLong(key));
            return locks;
        }, WearerLock::new, "voidcraft_aegis");
    }

    void block(ServerPlayer owner, long end) {
        long now = owner.serverLevel().getServer().overworld().getGameTime();
        until.values().removeIf(value -> value <= now);
        until.merge(owner.getUUID(), end, Math::max);
        setDirty();
    }

    boolean blocked(ServerPlayer owner, long now) {
        return until.getOrDefault(owner.getUUID(), 0L) > now;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        until.forEach((key, value) -> tag.putLong(key.toString(), value));
        return tag;
    }
}
