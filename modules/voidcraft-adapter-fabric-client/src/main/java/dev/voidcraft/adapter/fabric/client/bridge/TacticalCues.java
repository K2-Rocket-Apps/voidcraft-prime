package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.targeting.AimSpec;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;

/** Sonify changes in the seat's report. Clicking a control never plays a sound. */
final class TacticalCues {
    private long token = -1;
    private long fire = -1;
    private long nextEffect;
    private long nextLock;
    private int working;
    private boolean locked, scanned, initialised;
    private AimSpec aim = AimSpec.centre();

    void tick(TacticalHoloFrame frame, AimSpec.Salvo selection, List<TargetDesk.Part> parts) {
        var contact = TargetDesk.contact(frame);
        long target = contact == null ? -1 : contact.token().value();
        boolean changed = target != token;
        boolean deep = contact != null && contact.tier() == ScanTier.DEEP;
        boolean lock = target > 0 && frame.lock == LockState.LOCKED;
        var current = TargetDesk.aim(frame);
        int alive = 0;
        int offline = 0;
        for (var part : parts) {
            if (part.hp() > 0) {
                alive |= 1 << part.index();
            } else if (part.hp() == 0) {
                offline |= 1 << part.index();
            }
        }
        if (initialised && target > 0) {
            if (lock && (!locked || changed) && frame.nowMs >= nextLock) {
                play("lock", .071f);
                nextLock = frame.nowMs + 1500;
            } else if (deep && (changed || !scanned)) {
                play("scanned", .055f);
            } else if (!changed && !current.equals(aim) && frame.nowMs >= nextEffect) {
                if (selection != null) {
                    if (selection.whole()) {
                        play("pickship", .11f);
                    } else if (selection.networkIndex() != 0) {
                        play("picknet", .12f);
                    } else if (selection.parts() != 0) {
                        play("pickblock", .09f);
                    } else {
                        play("picksys", .10f);
                    }
                } else if (current instanceof AimSpec.Area) {
                    play("pickzone", .095f);
                }
                nextEffect = frame.nowMs + 75;
            } else if (!changed && (offline & working) != 0 && frame.nowMs >= nextEffect) {
                play("partoff", .094f);
                nextEffect = frame.nowMs + 500;
            }
        }
        frame.latest.ifPresent(result -> {
            if (initialised && fire != result.sequence() && frame.nowMs >= nextEffect) {
                if (result.blocksDestroyed() > 0) {
                    play("partdead", .15f);
                } else {
                    switch (result.outcome()) {
                        case LAUNCHED -> play("torp", .14f);
                        case FIRED -> play("beam", .11f);
                        case HIT_SHIELD -> play("shieldhit", .071f);
                        case HIT_HULL -> play("hullhit", .12f);
                        default -> { }
                    }
                }
                nextEffect = frame.nowMs + 300;
            }
            fire = result.sequence();
        });
        initialised = true;
        working = alive;
        scanned = deep;
        locked = lock;
        token = target;
        aim = current;
    }

    private static void play(String name, float level) {
        SoundEvent cue = SoundEvent.createVariableRangeEvent(new ResourceLocation("voidcraft", "tactical." + name));
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(cue, 1f, level));
    }
}
