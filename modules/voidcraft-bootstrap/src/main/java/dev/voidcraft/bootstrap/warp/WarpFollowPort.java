package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.application.automation.WarpFollowing;
import dev.voidcraft.application.automation.WarpPursuit;
import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * What PURSUE and ENGAGE ALL follow a target through warp by (ADR-0187 D18): her own warp scanner's picture and her
 * drive, read from the warp runtime, and her crew's own switches from the automation book. With no runtime running
 * nothing is followed.
 */
public final class WarpFollowPort implements WarpFollowing {

    private final Supplier<WarpRuntime> runtime;
    private final ShipAutomationBook book;

    /**
     * @param runtime the warp runtime, {@code null} while none runs
     * @param book every ship's automation switches
     */
    public WarpFollowPort(Supplier<WarpRuntime> runtime, ShipAutomationBook book) {
        this.runtime = Objects.requireNonNull(runtime, "runtime");
        this.book = Objects.requireNonNull(book, "book");
    }

    @Override
    public boolean available() {
        return runtime.get() != null;
    }

    @Override
    public WarpPursuit.Sight sight(ShipKey ship, ShipKey target, long answeredSince) {
        WarpRuntime warp = runtime.get();
        return warp == null ? WarpPursuit.Sight.NONE : warp.followSight(ship, target, answeredSince);
    }

    @Override
    public boolean switchedOn(ShipKey ship, boolean pursuit) {
        return book.on(ship, pursuit ? AutomationSwitch.WARP_FOLLOW_PURSUIT : AutomationSwitch.WARP_FOLLOW_ENGAGE);
    }

    @Override
    public void told(ShipKey ship, String words) {
        WarpRuntime warp = runtime.get();
        if (warp != null) {
            warp.tellFollow(ship, words);
        }
    }
}
