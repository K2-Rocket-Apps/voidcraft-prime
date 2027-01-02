package dev.voidcraft.adapter.fabric.client.transporter.look;

/** The transporter's beam as light (#1114). While {@link #loaded} says no, the plain beam is drawn instead. */
public final class TransporterLook {

    private TransporterLook() {
    }

    /** Registers the shaders and the passes that draw; once. */
    public static void registerAll() {
    }

    /** @return whether the beam can be drawn as light; never so under a shader pack, or once a shader failed */
    public static boolean loaded() {
        return false;
    }
}
