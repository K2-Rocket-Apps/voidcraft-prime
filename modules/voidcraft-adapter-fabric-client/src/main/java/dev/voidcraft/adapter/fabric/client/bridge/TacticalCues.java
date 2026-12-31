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
    private long ship = -1, volley = -1;
    private dev.voidcraft.model.firecontrol.FireResult lastResult;
    private boolean soundingVolley;
    private final TacticalMix mix = new TacticalMix();
    private long now;

    void expectPower(boolean raise, long at) {
        mix.expectPower(raise, at);
    }

    void expectBoost(int face, long at) {
        mix.expectBoost(face, at);
    }

    void clearSeat() {
        mix.reset();
        initialised = false;
        soundingVolley = false;
        volley = -1;
        lastResult = null;
    }

    private void shields(TacticalHoloFrame frame) {
        if (!mix.pendingShieldChange() || frame.readout.isEmpty()) {
            return;
        }
        var tactical = frame.readout.get().tactical();
        if (!tactical.present()) {
            return;
        }
        boolean raised = false;
        int boosted = 0;
        for (var row : tactical.regions()) {
            raised |= row.enabled();
            if (row.overchargeTargetPermille() > 1000) {
                boosted |= 1 << row.region().ordinal();
            }
        }
        // Guns.open and STOP BOOST request Science-only samples. These three cues belong to Tactical.
        switch (mix.observeShields(now, raised, boosted)) {
            case RAISE -> play("repair", .079f * .7f);
            case BOOST -> play("repair", .079f * .7f * .95f);
            case LOWER -> play("shielddown", .12f);
            case NONE -> { }
        }
    }

    void slice(double before, double after, long now) {
        if (Math.abs(after - before) > .05) {
            this.now = now;
            play("cut", .04f, 1.5f);
        }
    }

    private List<TargetDesk.Part> prior = List.of();
    private boolean locked, scanned, initialised;
    private AimSpec aim = AimSpec.centre();

    void tick(TacticalHoloFrame frame, AimSpec.Salvo selection, List<TargetDesk.Part> parts,
            boolean armed, boolean completed, TacticalReveal reveal) {
        now = frame.nowMs;
        long seat = frame.ship.orElse(-1L);
        if (ship != seat) {
            clearSeat();
            ship = seat;
        }
        shields(frame);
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
        if (initialised && contact != null && target > 0) {
            boolean picked = reveal.takeSelection(contact, frame.reportHeldTicks, now);
            if (picked) {
                // game.js select maps to pickship at .8 times the .95 Sim.designate gain.
                play("pickship", .11f * .8f * .95f);
            }
            if (lock && (!locked || changed)) {
                play("lock", .071f);
            } else if (!picked && deep && (changed || !scanned)) {
                play("scanned", .055f);
            } else if (!changed && !current.equals(aim)) {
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
                    play("picksys", .095f);
                }
            }
            if (disabled) {
                play("partoff", .094f);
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
                        if (result.faceCollapsed()) {
                            play("shielddown", .12f);
                        } else if (result.blocksDestroyed() > 0 && result.componentsHit() > 0) {
                            play("partdead", .24f);
                        } else {
                            boolean shield = result.outcome() == FireOutcome.HIT_SHIELD;
                            play(shield ? "shieldhit" : "hullhit", shield ? .098f : .19f);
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
            play("torp", .19f);
        } else {
            play("beam", family == BankFamily.SPINAL ? .176f : .136f, TacticalMix.pitch(family));
        }
    }

    private void play(String name, float level) {
        play(name, level, 1);
    }

    private void play(String name, float level, float pitch) {
        if (!mix.ready(name, now)) {
            return;
        }
        var random = java.util.concurrent.ThreadLocalRandom.current();
        var voice = mix.voice(name, now, level, pitch, random.nextDouble(), random.nextDouble());
        SoundEvent cue = SoundEvent.createVariableRangeEvent(new ResourceLocation("voidcraft", "tactical." + name));
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(cue, voice.pitch(), voice.gain()));
    }
}
