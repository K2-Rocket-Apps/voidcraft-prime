package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.client.menu.Box;
import java.util.List;

/**
 * A screen whose every line of text can be checked against the client's own font: the Voidcraft menu and Lumen's
 * screens. {@code verification/lumen-ui/}'s harness reads it after each frame to prove that nothing was clipped, cut
 * unannounced, drawn outside the panel or over another line or a key.
 */
public interface AuditedScreen {

    /** @return every line of text drawn in the last frame */
    List<UiText.Run> drawnText();

    /** @return the panel every line and key must stay inside */
    Box auditBounds();
}
