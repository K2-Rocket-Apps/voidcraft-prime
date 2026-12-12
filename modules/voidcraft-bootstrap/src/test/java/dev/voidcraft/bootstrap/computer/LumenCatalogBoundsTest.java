package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.agent.LumenAgent;
import dev.voidcraft.model.computer.LumenToolDescriptor;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The server's real tool catalog against the client's bounds on what it offers a model (ADR-0136 D8): the agent cuts
 * the catalog at {@link LumenAgent#MAX_CATALOG_CHARS} so a hostile server cannot run up the player's bill, and that cut
 * must never reach the catalog this server actually sends.
 *
 * <p>Until 2026-11-28 the margin was half the cap. The catalog then grew to cover every system added since (warp,
 * routes, planets, defense, drones, automation), and those tools alone needed more than the room left, so the margin
 * is two thirds: the cap itself is unchanged, and the catalog must still fit with every tool offered as unavailable
 * under a long reason, the largest form the agent ever sends.
 */
class LumenCatalogBoundsTest {

    /** A generous unavailable reason: the longest the callers give is a sentence. */
    private static final int LONG_REASON = 160;

    @Test
    @DisplayName("the real catalog fits in two thirds of the agent's cap, and every tool name holds an underscore")
    void realCatalogFits() {
        List<LumenToolDescriptor> tools = LumenLiveEval.realDescriptors();
        int chars = 0;
        for (LumenToolDescriptor tool : tools) {
            chars += tool.name().length() + tool.description().length() + tool.parameters().toJson().length();
            // LumenAgent.namesATool reads only names with an underscore as a tool written in words.
            assertTrue(tool.name().contains("_"), tool.name() + " has no underscore");
        }
        assertTrue(chars <= LumenAgent.MAX_CATALOG_CHARS * 2 / 3, tools.size() + " tools are " + chars
                + " characters, against a cap of " + LumenAgent.MAX_CATALOG_CHARS);
        int unavailable = chars + tools.size() * ("[Unavailable now: ] ".length() + LONG_REASON);
        assertTrue(unavailable <= LumenAgent.MAX_CATALOG_CHARS, "with every tool unavailable the catalog is "
                + unavailable + " characters, against a cap of " + LumenAgent.MAX_CATALOG_CHARS);
    }
}
