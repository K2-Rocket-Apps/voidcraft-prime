package dev.voidcraft.adapter.fabric.match.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.nio.file.Path;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The open region files and their folder, for Issue #315's shipyard purge (ADR-0124 D7). */
@Mixin(RegionFileStorage.class)
public interface RegionFileStorageAccessor {

    @Accessor("regionCache")
    Long2ObjectLinkedOpenHashMap<RegionFile> voidcraft$regionCache();

    @Accessor("folder")
    Path voidcraft$folder();
}
