package dev.voidcraft.adapter.vs.mixin;

import dev.voidcraft.adapter.vs.SpawnCheckShortcut;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Answers the game's "is a player close enough for spawning here" for every entity-ticking chunk, each tick, without
 * Valkyrien Skies' conversion of the chunk to world coordinates where that conversion cannot change the answer
 * ({@link SpawnCheckShortcut}).
 *
 * <p>Valkyrien Skies 2.4.11 changes the method twice. It wraps its {@code hasPlayersNearby} call to ask about the
 * chunk's world position instead ({@code MixinChunkMap.onHasPlayersNearby}), and at its return answers true for a
 * shipyard chunk of a loaded ship ({@code tick_ship_chunks.MixinChunkMap.noPlayersCloseForSpawning}). So:
 * <ul>
 *   <li>a shipyard chunk of a loaded ship is answered true whatever the rest says, and is answered true here;</li>
 *   <li>a chunk outside the shipyard converts to itself, so the answer is the game's own:
 *       {@link ChunkMap#getPlayersCloseForSpawning} asks the same {@code hasPlayersNearby} and
 *       {@code playerIsCloseEnoughForSpawning} as the method, and is untouched by Valkyrien Skies;</li>
 *   <li>a shipyard chunk of a ship that is not loaded is left to the method and both mixins, since its conversion
 *       moves it.</li>
 * </ul>
 * With both ships parked that was 11% of the server thread (~2.3 ms a tick) for about 1,450 chunks a tick.
 *
 * <p>{@code -Dvoidcraft.spawnCheck=verify} answers every chunk both ways, keeps the method's own answer and logs any
 * difference; {@code -Dvoidcraft.spawnCheck=off} leaves the method alone. Its config is not required: if Mixin cannot
 * apply it, the game runs as before. Nor does it answer when any other mod's mixin acts on either check: answering
 * here would skip that handler ({@link SpawnCheckShortcut#othersStayOut}).
 */
@Mixin(value = ChunkMap.class, priority = 1200)
abstract class ChunkMapSpawnCheckMixin {

    @Shadow @Final ServerLevel level;

    /** True while verify asks the method itself, so this inject steps aside for that call. */
    @Unique private boolean voidcraft$asking;

    @Inject(method = "anyPlayerCloseEnoughForSpawning", at = @At("HEAD"), cancellable = true)
    private void voidcraft$answerWithoutTheConversion(ChunkPos pos, CallbackInfoReturnable<Boolean> answer) {
        if (voidcraft$asking || SpawnCheckShortcut.MODE == SpawnCheckShortcut.Mode.OFF
                || !SpawnCheckShortcut.othersStayOut()) {
            return;
        }
        ChunkMap self = (ChunkMap) (Object) this;
        SpawnCheckShortcut.Known known = SpawnCheckShortcut.classify(level, pos.x, pos.z);
        if (known == SpawnCheckShortcut.Known.LEFT_TO_THE_METHOD) {
            return;
        }
        boolean shortcut = known == SpawnCheckShortcut.Known.LOADED_SHIP
                || !self.getPlayersCloseForSpawning(pos).isEmpty();
        if (SpawnCheckShortcut.MODE == SpawnCheckShortcut.Mode.VERIFY) {
            voidcraft$asking = true;
            boolean method;
            try {
                method = ((ChunkMapSpawnCheckInvoker) self).voidcraft$anyPlayerCloseEnoughForSpawning(pos);
            } finally {
                voidcraft$asking = false;
            }
            SpawnCheckShortcut.compared(level, pos.x, pos.z, known, shortcut, method);
            answer.setReturnValue(method);
            return;
        }
        answer.setReturnValue(shortcut);
    }
}
