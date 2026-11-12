package dev.voidcraft.adapter.fabric.bridge;

import net.minecraft.resources.ResourceLocation;

/**
 * Registry ids shared by this module and {@code voidcraft-adapter-fabric-client}.
 *
 * <p>Kept as plain {@link ResourceLocation} constants rather than a cross-module class reference
 * to the registered objects themselves in the few places a genuinely client-only artifact (a
 * texture/model resource path) needs one without pulling in gameplay types.
 */
public final class BridgeIds {

    /** Physical Helm console block, block entity, and menu. */
    public static final ResourceLocation HELM_CONSOLE = id("helm_console");

    /** Physical Engineering console block, block entity, and menu. */
    public static final ResourceLocation ENGINEERING_CONSOLE = id("engineering_console");

    /** Physical Tactical console block, block entity, and menu. */
    public static final ResourceLocation TACTICAL_CONSOLE = id("tactical_console");

    /** Physical Science console block, block entity, and menu. */
    public static final ResourceLocation SCIENCE_CONSOLE = id("science_console");

    /** Physical Captain console block, block entity, and menu. */
    public static final ResourceLocation CAPTAIN_CONSOLE = id("captain_console");

    /** Physical Damage Control console block, block entity, and menu. */
    public static final ResourceLocation DAMAGE_CONTROL_CONSOLE = id("damage_control_console");

    /** Physical external-view instrument block, block entity, and menu. */
    public static final ResourceLocation VIEWPORT = id("viewport");

    /** Physical hull-mounted exterior camera block. */
    public static final ResourceLocation HULL_CAMERA = id("hull_camera");

    /** Physical multi-block exterior viewscreen block, block entity, and menu. */
    public static final ResourceLocation VIEWSCREEN = id("viewscreen");

    /** Physical main-viewer console block, block entity, and menu (ADR-0078). */
    public static final ResourceLocation VIEWSCREEN_CONSOLE = id("viewscreen_console");

    /** The Operations console (ADR-0119): the tractor beams' own console. */
    public static final ResourceLocation OPERATIONS_CONSOLE = id("operations_console");

    /** The Computer Station (ADR-0136): the ship computer's own console, where Lumen's full screen lives. */
    public static final ResourceLocation COMPUTER_STATION = id("computer_station");

    /** The Automation Console (ADR-0147): the ship's automation rules and switches. */
    public static final ResourceLocation AUTOMATION_CONSOLE = id("automation_console");

    /** The Defense Console (ADR-0148): hull polarization, breach containment, camouflage and the cloak. */
    public static final ResourceLocation DEFENSE_CONSOLE = id("defense_console");

    /** The Transporter Operations console (ADR-0152): the ship's transporters. */
    public static final ResourceLocation TRANSPORTER_CONSOLE = id("transporter_console");

    private BridgeIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
