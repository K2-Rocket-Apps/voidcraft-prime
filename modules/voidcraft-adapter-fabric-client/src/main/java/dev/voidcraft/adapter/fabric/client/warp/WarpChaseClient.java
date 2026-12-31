package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.warp.WarpPackets;
import dev.voidcraft.contract.warp.WarpChaseProjection;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0187: the slipstream chase's channels on the client. Each receiver only stores what the server told it, in the
 * state classes the look reads ({@link #cues()}, {@link #chase()}); it decides nothing and draws nothing.
 */
public final class WarpChaseClient {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-chase");
    private static final WarpBreachCues CUES = new WarpBreachCues();
    private static final WarpHelmFree HELM_FREE = new WarpHelmFree();
    private static volatile WarpChaseView chase = WarpChaseView.NONE;

    private WarpChaseClient() {
    }

    /** @return the break-ins this client's crew were told of; client thread only */
    public static WarpBreachCues cues() {
        return CUES;
    }

    /**
     * @return when the server said this crew's Helm answers again in the bubble they broke into (exacthull finding
     *     3); client thread only
     */
    public static WarpHelmFree helmFree() {
        return HELM_FREE;
    }

    /** @return the Helm chase page as the server last told this crew; {@link WarpChaseView#NONE} until it does */
    public static WarpChaseView chase() {
        return chase;
    }

    /**
     * The server's page in the look's terms: a reckoning's words are its refusal's own text and fix, and a row
     * nothing has been reckoned for yet is not possible and says nothing.
     *
     * @param page the page as it came off the wire
     * @return the view
     */
    static WarpChaseView viewOf(WarpChaseProjection page) {
        if (page.equals(WarpChaseProjection.NONE)) {
            return WarpChaseView.NONE;
        }
        List<WarpChaseView.Row> rows = new ArrayList<>(page.rows().size());
        for (WarpChaseProjection.Row row : page.rows()) {
            WarpChaseView.Catch chance = row.chance().map(c -> new WarpChaseView.Catch(c.possible(), c.ticks(),
                    c.permille(), c.yours(), c.hers(), c.possible() ? "" : c.why().text(),
                    c.possible() ? "" : c.why().fix())).orElse(new WarpChaseView.Catch(false, 0, 0, 0, 0, "", ""));
            String lane = row.fromName().isEmpty() || row.toName().isEmpty() ? ""
                    : row.fromName() + " to " + row.toName();
            rows.add(new WarpChaseView.Row(row.handle(), row.label(), row.kind().map(Enum::ordinal).orElse(-1),
                    row.factor(), row.topFactor(), lane, row.toName(),
                    row.progressPermille(), row.etaTicks(), row.wakeAgeTicks(),
                    chance));
        }
        return new WarpChaseView(rows, page.chased(), WarpChaseView.Side.values()[page.side().ordinal()],
                WarpChaseView.Join.values()[page.join().ordinal()], page.mates(), page.cap());
    }

    /** Registers the channels. Called once at client start. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.BREACH, (client, handler, buffer, sender) -> {
            Warp.Breach cue;
            try {
                cue = WarpPackets.readBreach(buffer);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp breach cue", malformed);
                return;
            }
            long arrived = System.nanoTime();
            client.execute(() -> {
                if (client.getConnection() != handler) {
                    return;
                }
                LOGGER.info("WARP-CLIENT breach stage={} role={} host={} guest={} side={} in={}", cue.stage(),
                        cue.role(), cue.host(), cue.guest(), cue.side(), cue.tearInTicks());
                CUES.told(cue, arrived);
                HELM_FREE.told(cue, arrived);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(WarpPackets.CHASE, (client, handler, buffer, sender) -> {
            WarpChaseView view;
            try {
                view = viewOf(WarpPackets.readChase(buffer));
            } catch (RuntimeException malformed) {
                LOGGER.warn("Rejected a malformed warp chase page", malformed);
                return;
            }
            client.execute(() -> {
                if (client.getConnection() == handler) {
                    chase = view;
                }
            });
        });
        // The break-ins of a trip end with it: on the tick this crew's record leaves TRANSIT (WarpBreachCues.crew).
        ClientTickEvents.END_CLIENT_TICK.register(client -> CUES.crew(WarpClient.visuals().current().state()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            CUES.clear();
            HELM_FREE.clear();
            chase = WarpChaseView.NONE;
        }));
    }
}
