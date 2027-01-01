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
    private long nextEffect, nextCut, nextTorpedo;
    private final TacticalMix mix = new TacticalMix();
    private long now;

    void slice(double before, double after, long now) {
        if (Math.abs(after - before) > .05 && now >= nextCut) {
            this.now = now;
            play("cut", .04f, 1.5f);
            nextCut = now + 350;
        }
    }
    private long nextLock;
    private List<TargetDesk.Part> prior = List.of();
    private boolean locked, scanned, initialised;
    private AimSpec aim = AimSpec.centre();

    void tick(TacticalHoloFrame frame, AimSpec.Salvo selection, List<TargetDesk.Part> parts,
            boolean armed, boolean completed) {
        now = frame.nowMs;
        long seat = frame.ship.orElse(-1L);
        if (ship != seat) {
            mix.reset();
            initialised = false;
            ship = seat;
            volley = -1;
            lastResult = null;
            soundingVolley = false;
            nextLock = nextEffect = nextLaunch = nextHit = nextCut = nextTorpedo = 0;
        }
        var contact = TargetDesk.contact(frame);
        long target = contact == null ? -1 : contact.token().value();
        boolean changed = target != token;
        boolean deep = contact != null && contact.tier() == ScanTier.DEEP;
        boolean lock = target > 0 && frame.lock == LockState.LOCKED;
        var current = TargetDesk.aim(frame);
        if (completed && initialised && !changed && target > 0) {
            // Aim.finish uses the demo's "done" mapping. A held volley gets only the short release.
            play("disabled", .096f);
            soundingVolley = false;
        } else if (soundingVolley && (!armed || changed)) {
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
                // SHIP is a silent tab change in Tac. Only explicit part selections sound.
                if (selection != null && !selection.whole()) {
                    if (selection.networkIndex() != 0) {
                        play("picknet", .12f);
                    } else if (selection.parts() != 0 || selection.mapVersion() != 0) {
                        play("pickblock", .09f);
                    } else {
                        play("picksys", .13f);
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
                    play("fire", .125f);
                }
                result.banks().stream().filter(bank -> bank.count(SalvoCount.FIRED) > 0)
                        .map(bank -> bank.bank().family()).distinct().forEach(this::discharge);
            }
            volley = result.sequence();
        });
        frame.latest.ifPresent(result -> {
            if (initialised && !result.equals(lastResult)) {
                switch (result.outcome()) {
                    case LAUNCHED -> discharge(BankFamily.LAUNCHER);
                    case FIRED -> discharge(null);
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
                                play(shield ? "shieldhit" : "hullhit", shield ? .098f : .19f);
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

    private void discharge(BankFamily family) {
        if (family == BankFamily.LAUNCHER) {
            if (now >= nextTorpedo) {
                play("torp", .19f);
                nextTorpedo = now + 300;
            }
        } else if (now >= nextLaunch) {
            play("beam", family == BankFamily.SPINAL ? .176f : .136f, TacticalMix.pitch(family));
            nextLaunch = now + 300;
        }
    }

    private void play(String name, float level) {
        play(name, level, 1);
    }

    private void play(String name, float level, float pitch) {
        var random = java.util.concurrent.ThreadLocalRandom.current();
        var voice = mix.voice(name, now, level, pitch, random.nextDouble(), random.nextDouble());
        SoundEvent cue = SoundEvent.createVariableRangeEvent(new ResourceLocation("voidcraft", "tactical." + name));
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(cue, voice.pitch(), voice.gain()));
    }
}
