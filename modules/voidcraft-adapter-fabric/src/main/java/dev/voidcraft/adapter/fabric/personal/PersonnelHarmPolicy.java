package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.damage.DamageProvenance;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;

/**
 * Who an energy weapon may harm (ADR-0149). Vanilla's own rules come first and are not here: an attacking player is
 * asked {@link ServerPlayer#canHarmPlayer}, which checks the server's {@code pvp} setting and team friendly fire. This
 * is the extra, server-composed rule the bootstrap installs: a Fleet Battle's sides.
 *
 * <p>A body the attacker may not harm is not on the shot's path at all: the shot passes it, as it always did, so a
 * protected player cannot be used as a shield.
 */
@FunctionalInterface
public interface PersonnelHarmPolicy {

    /** No rule beyond vanilla's. */
    PersonnelHarmPolicy VANILLA_ONLY = (attacker, attackerPlayer, target) -> true;

    /**
     * @param attacker who fired, as the server resolved them
     * @param attackerPlayer the attacker as an online player, when they are one
     * @param target the body
     * @return true when the attacker may affect the target
     */
    boolean mayHarm(Optional<DamageProvenance> attacker, Optional<ServerPlayer> attackerPlayer, LivingEntity target);
}
