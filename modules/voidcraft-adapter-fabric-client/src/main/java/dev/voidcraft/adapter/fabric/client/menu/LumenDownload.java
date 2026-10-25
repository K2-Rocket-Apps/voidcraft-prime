package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.client.lumen.CancelToken;
import dev.voidcraft.client.lumen.LumenServices;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * The one Lumen download at a time (ADR-0136 D10): a model and its runtime, the speech runtime, or the wake word's
 * model. It belongs to the client rather than to a page, so it carries on when the menu closes, and its progress and
 * how it ended are there whenever the page that started it is opened again.
 *
 * <p>Nothing is fetched but the plan the player was shown and approved; the runtime re-plans with full checks and
 * refuses anything else ({@code LocalRuntimeService}).
 */
final class LumenDownload {

    private static final LumenDownload INSTANCE = new LumenDownload();

    private volatile String plan = "";
    private volatile CancelToken cancel;
    private volatile double fraction;
    private volatile String line = "";
    private volatile String endedFor = "";
    private volatile Component ended = Component.empty();
    private volatile boolean failed;

    private LumenDownload() {
    }

    static LumenDownload get() {
        return INSTANCE;
    }

    /** @return whether a download is running */
    boolean running() {
        return cancel != null;
    }

    /**
     * @param planId a plan
     * @return whether that plan is downloading now
     */
    boolean running(String planId) {
        return cancel != null && plan.equals(planId);
    }

    /** @return how far the running download is, 0 to 1 */
    double fraction() {
        return fraction;
    }

    /** @return what the running download is doing */
    String line() {
        return line;
    }

    /**
     * @param planId a plan
     * @return how its last download ended, when it has ended since the client started
     */
    Optional<Component> ended(String planId) {
        return endedFor.equals(planId) && cancel == null ? Optional.of(ended) : Optional.empty();
    }

    /** @return whether the last download that ended failed */
    boolean failed() {
        return failed;
    }

    /**
     * Downloads exactly an approved plan.
     *
     * @param runtime the local runtime
     * @param planId the plan's id: a model's, {@code speech} or {@code wake}
     * @param approved the files the player saw and approved
     * @param done told on the game's thread when it ends
     */
    void start(LumenServices.LocalRuntime runtime, String planId, List<LumenServices.LocalRuntime.PlannedFile> approved,
            Runnable done) {
        Objects.requireNonNull(runtime, "runtime");
        if (cancel != null) {
            return;
        }
        CancelToken token = new CancelToken();
        cancel = token;
        plan = planId;
        fraction = 0;
        line = "";
        runtime.download(planId, approved, (progress, said) -> Minecraft.getInstance().execute(() -> {
            fraction = progress;
            line = said;
        }), token).whenComplete((finished, failure) -> Minecraft.getInstance().execute(() -> {
            cancel = null;
            endedFor = planId;
            failed = failure != null && !token.cancelled();
            if (failure == null) {
                ended = Component.translatable("screen.voidcraft.menu.download.done");
            } else if (token.cancelled()) {
                ended = Component.translatable("screen.voidcraft.menu.download.cancelled");
            } else {
                Throwable cause = Optional.ofNullable(failure.getCause()).orElse(failure);
                ended = Component.translatable("screen.voidcraft.menu.download.failed",
                        Optional.ofNullable(cause.getMessage()).orElse(cause.getClass().getSimpleName()));
            }
            done.run();
        }));
    }

    /** Stops the running download; the runtime removes its partial files. */
    void cancel() {
        CancelToken token = cancel;
        if (token != null) {
            token.cancel();
        }
    }
}
