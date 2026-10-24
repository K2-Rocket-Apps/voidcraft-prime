package dev.voidcraft.bootstrap.computer;

import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.LumenService;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenText;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolResult;
import dev.voidcraft.model.computer.LumenToolStatus;
import dev.voidcraft.model.computer.ToolSchema;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A shipwide announcement (ADR-0136 D9): text to everyone the ship carries, from a seat holding COMMAND (the Captain,
 * the Conn, the Computer Station). The server chooses the recipients and strips formatting; each client speaks it in
 * its own voice. It carries only what the announcer asked to be said: never a diagnostic answer addressed to them.
 */
final class AnnounceTool implements ComputerTool {

    /** The longest announcement, in characters. */
    static final int MAX_CHARS = 280;

    /** Ticks between one player's announcements. */
    static final long COOLDOWN_TICKS = 200;

    private static final LumenToolDescriptor DESCRIPTOR = new LumenToolDescriptor("announce_shipwide",
            "Announce a short message to everyone aboard this ship, spoken by each crew member's own ship computer."
                    + " Use only when the speaker asks for a shipwide announcement, and say only what they asked to be"
                    + " announced. At most one every ten seconds.", LumenToolKind.ACTION, Set.of(CommandDomain.COMMAND),
            true, ToolSchema.object().string("text", "what to announce", MAX_CHARS, true).build());

    private final Supplier<LumenService> service;
    private final Map<ActorKey, Long> lastAnnounced = new HashMap<>();

    AnnounceTool(Supplier<LumenService> service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public LumenToolDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public ToolReply invoke(LumenCaller caller, JsonValue.Obj arguments, TickStamp tick) {
        String text = LumenText.display(arguments.string("text").orElse(""), LumenReply.MAX_ANNOUNCEMENT_BYTES);
        if (text.isBlank()) {
            return new ToolReply.Done(LumenToolResult.of(LumenToolStatus.INVALID_ARGUMENTS,
                    "There is nothing to announce."));
        }
        Long last = lastAnnounced.get(caller.actor());
        if (last != null && tick.tick() - last < COOLDOWN_TICKS) {
            return new ToolReply.Done(LumenToolResult.of(LumenToolStatus.RATE_LIMITED,
                    "An announcement was made moments ago; wait a few seconds."));
        }
        lastAnnounced.put(caller.actor(), tick.tick());
        int reached = service.get().announce(caller, text);
        return new ToolReply.Done(new LumenToolResult(LumenToolStatus.APPLIED, JsonValue.object()
                .put("announced", text).put("crewReached", reached).build()));
    }

    void forget(ActorKey actor) {
        lastAnnounced.remove(actor);
    }
}
