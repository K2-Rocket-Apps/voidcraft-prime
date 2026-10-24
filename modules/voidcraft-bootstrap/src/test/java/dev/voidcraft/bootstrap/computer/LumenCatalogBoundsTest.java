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
 */
class LumenCatalogBoundsTest {

    @Test
    @DisplayName("the real catalog fits in half the agent's cap, and every tool name holds an underscore")
    void realCatalogFits() {
        List<LumenToolDescriptor> tools = LumenLiveEval.realDescriptors();
        int chars = 0;
        for (LumenToolDescriptor tool : tools) {
            chars += tool.name().length() + tool.description().length() + tool.parameters().toJson().length();
            // LumenAgent.namesATool reads only names with an underscore as a tool written in words.
            assertTrue(tool.name().contains("_"), tool.name() + " has no underscore");
        }
        assertTrue(chars <= LumenAgent.MAX_CATALOG_CHARS / 2, tools.size() + " tools are " + chars
                + " characters, against a cap of " + LumenAgent.MAX_CATALOG_CHARS);
    }
}
