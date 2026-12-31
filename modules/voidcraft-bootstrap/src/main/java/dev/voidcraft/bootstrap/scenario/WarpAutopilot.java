package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.warp.Warp;
import java.util.EnumMap;
import java.util.Map;

/**
 * Takes one ship to warp once: it arms her, confirms her, sends her, and then never orders her again. One start of the
 * scenario is one jump; seen live (2026-12-28), a ship that turned round and left again by herself was taken for a bug.
 * A warp somebody calls off stays off. While her drive's own checklist shows something that passes by itself (a
 * reactor still cooling at the start, a coil still hot) nothing is ordered: it waits quietly, at most
 * {@link #HOLD_TICKS}. An order the drive refuses all the same is given again no sooner than {@link #ORDER_TICKS}
 * later, however her drive's state flaps in answer (a refused arm goes IDLE, VALIDATING, IDLE in two ticks), at most
 * {@link #MAX_TRIES} times in her leg, and then the autopilot gives up and says so.
 */
final class WarpAutopilot {

    /** What to order now. */
    enum Order { NONE, WAY, ARM, CONFIRM, ENGAGE }

    /** What has just happened to her, for the player to be told. */
    enum News { NONE, READY, CALLED_OFF, ARRIVED, GAVE_UP }

    /** How long an order is given to show before it is given again, ticks. */
    static final int ORDER_TICKS = 60;
    /** How long she stands ready before she goes, ticks. */
    static final int READY_TICKS = 80;
    /**
     * How long the way she is to travel is first given to take, ticks: it is ordered by itself, because a second order
     * in the same tick would take its place, and arming follows as soon as it shows. Asked again, it waits as any other
     * order does ({@link #ORDER_TICKS}), so that ten tries are half a minute for it too.
     */
    static final int WAY_TICKS = 5;
    /**
     * How many times one kind of order is given before she is under way before the autopilot gives up: counted over her
     * whole leg, so that a drive flapping between two states cannot keep it trying for ever (review, 2026-12-28), and
     * ten of them, half a minute, so that a passing refusal (she is still settling) does not end it.
     */
    static final int MAX_TRIES = 10;
    /** The longest she is waited for while her checklist shows what passes by itself, ticks: half a minute. */
    static final int HOLD_TICKS = MAX_TRIES * ORDER_TICKS;

    private Warp.State was = Warp.State.IDLE;
    private boolean charged;
    private boolean over;
    private long notBefore;
    /** When she was first seen held by her checklist, -1 when she is not. */
    private long heldSince = -1;
    private Warp.Refusal held = Warp.Refusal.NONE;
    private long since;
    private final Map<Order, Integer> tries = new EnumMap<>(Order.class);
    private boolean readyTold;
    private News news = News.NONE;
    /** Whether, READY and settled, she waits to be sent with others ({@link #engage}) rather than going herself. */
    private boolean heldForOthers;
    /** Whether she was found READY, confirmed and settled on the last look, waiting only to be sent. */
    private boolean poised;

    /**
     * One look at her, once a tick.
     *
     * @param state her drive's state
     * @param confirmed whether her engineer has confirmed it
     * @param now the scenario's clock, ticks
     * @return what to order her
     */
    Order tick(Warp.State state, boolean confirmed, long now) {
        return tick(state, confirmed, true, Warp.Refusal.NONE, now);
    }

    /**
     * As above, for a leg that must go a particular way (transwarp, Riptide): while she is idle and set to another, the
     * way is ordered first, and is tried no more than {@link #MAX_TRIES} times like any other order.
     *
     * @param state her drive's state
     * @param confirmed whether her engineer has confirmed it
     * @param way whether she is set to go the way this leg goes
     * @param hold what her checklist shows that passes by itself, {@link Warp.Refusal#NONE} for nothing
     * @param now the scenario's clock, ticks
     * @return what to order her
     */
    Order tick(Warp.State state, boolean confirmed, boolean way, Warp.Refusal hold, long now) {
        news = News.NONE;
        poised = false;
        if (state != was) {
            changed(state, now);
            was = state;
        }
        if (over) {
            return Order.NONE;
        }
        if (state == Warp.State.IDLE && hold != Warp.Refusal.NONE) {
            // Arming her now would only be refused: she is waited for, and nothing is said but in the log.
            held = hold;
            heldSince = heldSince < 0 ? now : heldSince;
            if (now - heldSince > HOLD_TICKS) {
                over = true;
                news = News.GAVE_UP;
            }
            return Order.NONE;
        }
        heldSince = -1;
        if (now < notBefore) {
            return Order.NONE;
        }
        Order order = switch (state) {
            case IDLE -> way ? Order.ARM : Order.WAY;
            case READY -> !confirmed ? Order.CONFIRM : now - since < READY_TICKS ? Order.NONE
                    : heldForOthers ? poise() : Order.ENGAGE;
            default -> Order.NONE;
        };
        if (order != Order.NONE) {
            if (tries.merge(order, 1, Integer::sum) > MAX_TRIES) {
                over = true;
                news = News.GAVE_UP;
                return Order.NONE;
            }
            notBefore = now + (order == Order.WAY && tries.get(order) == 1 ? WAY_TICKS : ORDER_TICKS);
        }
        return order;
    }

    private Order poise() {
        poised = true;
        return Order.NONE;
    }

    /**
     * In a group: whether she waits, READY and settled, to be sent with the others rather than going by herself.
     *
     * @param held whether she waits
     */
    void hold(boolean held) {
        heldForOthers = held;
    }

    /** @return whether the last look found her READY, confirmed and settled, waiting only to be sent */
    boolean poised() {
        return poised;
    }

    /**
     * Sends her now: the engage she was held back from on this tick's look, counted and spaced as any order is.
     *
     * @param now the scenario's clock, ticks
     * @return {@link Order#ENGAGE}, or {@link Order#NONE} when she was not poised
     */
    Order engage(long now) {
        if (over || !poised) {
            return Order.NONE;
        }
        poised = false;
        if (tries.merge(Order.ENGAGE, 1, Integer::sum) > MAX_TRIES) {
            over = true;
            news = News.GAVE_UP;
            return Order.NONE;
        }
        notBefore = now + ORDER_TICKS;
        return Order.ENGAGE;
    }

    /** The others went without her: she is ordered nothing more, and nothing more is said of her. */
    void standDown() {
        over = true;
        poised = false;
    }

    private void changed(Warp.State state, long now) {
        since = now;
        // An order's own echo (a refused arm goes IDLE, VALIDATING, IDLE) keeps its wait; only a drive that has taken
        // it (charging, or ready to be confirmed) is answered at once.
        notBefore = state == Warp.State.CHARGING || state == Warp.State.READY ? now : Math.max(notBefore, now);
        if (over) {
            return;
        }
        if (state.inWarp()) {
            // She is under way: nothing more is ordered in this leg, and nothing tried is held against her.
            tries.clear();
        }
        if (was.inWarp() && !state.busy() && was != Warp.State.ENGAGING) {
            over = true;
            news = News.ARRIVED;
        } else if (state == Warp.State.CHARGING) {
            charged = true;
        } else if (state == Warp.State.READY) {
            charged = true;
            if (!readyTold) {
                readyTold = true;
                news = News.READY;
            }
        } else if (charged && !state.busy()) {
            // Whoever called it off meant it. A refusal before she ever charged is only tried again.
            over = true;
            news = News.CALLED_OFF;
        }
    }

    /** @return what her checklist last held her for, {@link Warp.Refusal#NONE} when it never did */
    Warp.Refusal held() {
        return held;
    }

    /** @return whether she is being waited for, her checklist holding her */
    boolean holding() {
        return heldSince >= 0;
    }

    /** @return what the last look found out */
    News news() {
        return news;
    }

    /** @return ticks since her drive last changed state */
    long inState(long now) {
        return now - since;
    }

    /** @return whether she has had her trip and is the player's */
    boolean over() {
        return over;
    }
}
