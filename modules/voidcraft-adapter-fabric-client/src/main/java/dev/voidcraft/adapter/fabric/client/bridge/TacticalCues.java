package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.FireOutcome;
import dev.voidcraft.model.firecontrol.SalvoCount;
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
    private long ship = -1, volley = -1, nextLaunch, nextHit;
    private dev.voidcraft.model.firecontrol.FireResult lastResult;
    private boolean soundingVolley;
    private long nextEffect, nextCut;

    void slice(double before, double after, long now) {
        if (Math.abs(after - before) > .05 && now >= nextCut) {
            play("cut", .04f);
            nextCut = now + 350;
        }
    }
    private long nextLock;
    private List<TargetDesk.Part> prior = List.of();
    private boolean locked, scanned, initialised;
    private AimSpec aim = AimSpec.centre();

    void tick(TacticalHoloFrame frame, AimSpec.Salvo selection, List<TargetDesk.Part> parts,
            boolean armed) {
        long seat = frame.ship.orElse(-1L);
        if (ship != seat) {
            initialised = false;
            ship = seat;
            volley = -1;
            lastResult = null;
            soundingVolley = false;
            nextLock = nextEffect = nextLaunch = nextHit = 0;
        }
        var contact = TargetDesk.contact(frame);
        long target = contact == null ? -1 : contact.token().value();
        boolean changed = target != token;
        boolean deep = contact != null && contact.tier() == ScanTier.DEEP;
        boolean lock = target > 0 && frame.lock == LockState.LOCKED;
        var current = TargetDesk.aim(frame);
        if (soundingVolley && (!armed || changed)) {
            if (!changed && lock && current.equals(aim)) {
                play("hold", .10f);
            }
            soundingVolley = false;
        }
        boolean disabled = false;
        for (var part : parts) {
            if (!changed && part.cell() != null && part.hp() == 0 && part.index() < prior.size()) {
                var previous = prior.get(part.index());
                disabled |= part.cell().equals(previous.cell()) && part.type() == previous.type() && previous.hp() > 0;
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
                    } else if (selection.parts() != 0 || selection.mapVersion() != 0) {
                        play("pickblock", .09f);
                    } else {
                        play("picksys", .089f);
                    }
                } else if (current instanceof AimSpec.Area) {
                    play("pickzone", .095f);
                }
                nextEffect = frame.nowMs + 75;
            } else if (disabled && frame.nowMs >= nextEffect) {
                play("partoff", .094f);
                nextEffect = frame.nowMs + 500;
            }
        }
        // A bank acknowledgement names a family and count only. Its unlocated hit counter
        // cannot distinguish a shield from plating, or even identify the affected contact.
        frame.ship.flatMap(FireResultClientState::salvo).ifPresent(result -> {
            if (initialised && volley != result.sequence() && result.total(SalvoCount.FIRED) > 0) {
                if (armed && !soundingVolley) {
                    soundingVolley = true;
                    play("fire", .084f);
                }
                boolean launch = result.banks().stream().anyMatch(bank -> bank.count(SalvoCount.FIRED) > 0
                        && bank.bank().family() == BankFamily.LAUNCHER);
                discharge(frame.nowMs, launch);
            }
            volley = result.sequence();
        });
        frame.latest.ifPresent(result -> {
            if (initialised && !result.equals(lastResult)) {
                switch (result.outcome()) {
                    case LAUNCHED, FIRED -> discharge(frame.nowMs, result.outcome() == FireOutcome.LAUNCHED);
                    case HIT_SHIELD, HIT_HULL -> {
                        if (result.faceCollapsed() || frame.nowMs >= nextHit) {
                            if (result.faceCollapsed()) {
                                play("shielddown", .12f);
                                nextHit = frame.nowMs + 500;
                            } else if (result.blocksDestroyed() > 0 && result.componentsHit() > 0) {
                                play("partdead", .24f);
                                nextHit = frame.nowMs + 350;
                            } else {
                                boolean shield = result.outcome() == FireOutcome.HIT_SHIELD;
                                play(shield ? "shieldhit" : "hullhit", shield ? .071f : .15f);
                                nextHit = frame.nowMs + (shield ? 280 : 260);
                            }
                        }
                    }
                    default -> { }
                }
            }
            lastResult = result;
        });
        initialised = true;
        prior = List.copyOf(parts);
        scanned = deep;
        locked = lock;
        token = target;
        aim = current;
    }

    private void discharge(long now, boolean launch) {
        if (now >= nextLaunch) {
            play(launch ? "torp" : "beam", launch ? .14f : .11f);
            nextLaunch = now + 300;
        }
    }

    private static void play(String name, float level) {
        SoundEvent cue = SoundEvent.createVariableRangeEvent(new ResourceLocation("voidcraft", "tactical." + name));
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(cue, 1f, level));
    }
}
