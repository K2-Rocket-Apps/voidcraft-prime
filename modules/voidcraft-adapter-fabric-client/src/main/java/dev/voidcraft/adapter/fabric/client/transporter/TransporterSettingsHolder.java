package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.client.transporter.TransporterVisualSettings;
import java.io.IOException;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The client's Transporter settings (plan section 14.6), loaded once and saved on every change. */
public final class TransporterSettingsHolder {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final String FILE_NAME = "voidcraft-transporter-client.json";
    private static volatile TransporterVisualSettings current = TransporterVisualSettings.defaults();

    private TransporterSettingsHolder() {
    }

    /** Loads the settings from the config directory, or the defaults. */
    public static void load() {
        current = TransporterVisualSettings.load(path());
    }

    /** @return the settings now */
    public static TransporterVisualSettings get() {
        return current;
    }

    /** @param updated the new settings, saved at once */
    public static void set(TransporterVisualSettings updated) {
        current = updated;
        try {
            updated.save(path());
        } catch (IOException failed) {
            LOG.warn("could not save the Transporter settings", failed);
        }
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
    }
}
