package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.automation.WarpFollowing;
import dev.voidcraft.application.automation.WarpPursuit;
import dev.voidcraft.domain.warp.BubbleSlots;
import dev.voidcraft.domain.warp.WarpCommands;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * One ship's warp drive and warp scanner, scripted, for ADR-0187 D18's follow through warp in process: the Helm's
 * warp, SLIPSTREAM and INTERCEPT handlers order it through the real station pipeline, and the follow reads it as it
 * reads the real runtime's {@code followSight}. The test moves it along (charged, gone, in her bubble, out of warp) as
 * the real runtime would, and every order it was given is kept, with the actor the pipeline handed it.
 */
final class ScriptedWarpDrive implements WarpCommands, WarpFollowing {

    final List<String> orders = new ArrayList<>();
    final List<String> told = new ArrayList<>();
    WarpPursuit.Scanner scanner = WarpPursuit.Scanner.READING;
    Optional<WarpPursuit.Field> field = Optional.empty();
    Optional<WarpPursuit.Wake> wake = Optional.empty();
    Warp.State state = Warp.State.IDLE;
    boolean confirmed;
    int factor = 1;
    int topFactor = 5;
    Warp.Kind kind = Warp.Kind.NORMAL;
    Warp.ChaseJoin chase = Warp.ChaseJoin.NONE;
    Warp.Refusal chaseWhy = Warp.Refusal.NONE;
    Warp.Refusal holding = Warp.Refusal.NONE;
    /** What CONFIRM from the Helm is answered: NOT_AUTHORISED while somebody sits at Engineering. */
    Warp.Refusal confirmAnswer = Warp.Refusal.NONE;
    boolean pursuitSwitch = true;
    boolean engageSwitch;
    private Warp.Refusal last = Warp.Refusal.NONE;
    private long lastTick = -1;

    private Warp.Refusal answer(Warp.Refusal refusal, TickStamp tick) {
        last = refusal;
        lastTick = tick.tick();
        return refusal;
    }

    @Override
    public Warp.Refusal command(ShipHandle ship, Warp.Intent intent, WarpMachine.Actor actor, TickStamp tick) {
        orders.add(intent + " " + actor);
        return answer(switch (intent) {
            case CONFIRM -> {
                if (confirmAnswer != Warp.Refusal.NONE) {
                    yield confirmAnswer;
                }
                confirmed = true;
                yield Warp.Refusal.NONE;
            }
            case ENGAGE -> {
                if (state != Warp.State.READY) {
                    yield Warp.Refusal.NOT_CHARGED;
                }
                if (!confirmed) {
                    yield Warp.Refusal.NOT_CONFIRMED;
                }
                state = Warp.State.ENGAGING;
                yield Warp.Refusal.NONE;
            }
            case ABORT -> {
                state = Warp.State.IDLE;
                confirmed = false;
                yield Warp.Refusal.NONE;
            }
            default -> Warp.Refusal.UNAVAILABLE;
        }, tick);
    }

    @Override
    public Warp.Refusal factor(ShipHandle ship, int factor, WarpMachine.Actor actor, TickStamp tick) {
        orders.add("FACTOR " + factor + " " + actor);
        this.factor = factor;
        return answer(Warp.Refusal.NONE, tick);
    }

    @Override
    public Warp.Refusal intercept(ShipHandle ship, int handle, WarpMachine.Actor actor, TickStamp tick) {
        orders.add("INTERCEPT " + handle + " " + actor);
        state = Warp.State.CHARGING;
        return answer(Warp.Refusal.NONE, tick);
    }

    @Override
    public Warp.Refusal slipstream(ShipHandle ship, int handle, BubbleSlots.Side side, WarpMachine.Actor actor,
            TickStamp tick) {
        orders.add("SLIPSTREAM " + handle + " " + side + " " + actor);
        state = Warp.State.CHARGING;
        chase = Warp.ChaseJoin.PURSUING;
        return answer(Warp.Refusal.NONE, tick);
    }

    @Override
    public Warp.Refusal cancelSlipstream(ShipHandle ship, WarpMachine.Actor actor, TickStamp tick) {
        orders.add("CANCEL " + actor);
        chase = Warp.ChaseJoin.NONE;
        return answer(Warp.Refusal.NONE, tick);
    }

    @Override
    public WarpPursuit.Sight sight(ShipKey ship, ShipKey target, long answeredSince) {
        return new WarpPursuit.Sight(scanner, field, wake, new WarpPursuit.Drive(state, confirmed, factor, topFactor,
                kind, chase, chaseWhy, lastTick >= answeredSince ? last : Warp.Refusal.NONE, holding));
    }

    @Override
    public boolean switchedOn(ShipKey ship, boolean pursuit) {
        return pursuit ? pursuitSwitch : engageSwitch;
    }

    @Override
    public void told(ShipKey ship, String words) {
        told.add(words);
    }

    /** @return the orders, one a line */
    @Override
    public String toString() {
        return "orders " + orders + ", told " + told;
    }
}
