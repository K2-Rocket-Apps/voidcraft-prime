package dev.voidcraft.adapter.fabric.login;

import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.metadata.CustomValue;

/** Fabric's semantic predicates ignore build metadata, so also check the literal versions. */
public final class ExactDependencyPins {
    private ExactDependencyPins() {}

    public static void verify() {
        FabricLoader loader = FabricLoader.getInstance();
        CustomValue.CvObject pins = loader.getModContainer("voidcraft").orElseThrow()
                .getMetadata().getCustomValue("voidcraft:dependency_pins").getAsObject();
        for (String id : new String[] {"fabric-api", "valkyrienskies"}) {
            String expected = pins.get(id).getAsString();
            String actual = loader.getModContainer(id).orElseThrow()
                    .getMetadata().getVersion().getFriendlyString();
            requireExact(id, expected, actual);
        }
    }

    static void requireExact(String id, String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new IllegalStateException("Voidcraft requires " + id + " version " + expected +
                    " exactly, but found " + actual + ". Download the matching version from the install guide.");
        }
    }
}
