package dev.voidcraft.client.assembly;

import dev.voidcraft.model.assembly.AssemblySummary;
import java.util.ArrayList;
import java.util.List;

/** Text derived from a server summary without deciding readiness. */
public final class AssemblyScreenModel {
    private AssemblyScreenModel() {}
    public static List<String> lines(AssemblySummary s) {
        List<String> lines = new ArrayList<>();
        lines.add("Name: " + s.name());
        lines.add("Detected blocks: " + s.blocks());
        lines.add("Footprint: " + s.width() + " x " + s.height() + " x " + s.length());
        lines.add("Helm: " + part(s.helm()) + "    Engines: " + part(s.engines()));
        lines.add("Power: " + part(s.power()) + "    Life support: " + part(s.lifeSupport()));
        lines.add("ASSEMBLY: " + (s.assemblyAllowed() ? "Allowed" : "Blocked"));
        lines.add("FLIGHT: " + (s.flightReady() ? "Ready" : "Not ready"));
        lines.addAll(s.warnings());
        return List.copyOf(lines);
    }
    private static String part(boolean present) { return present ? "Present" : "Missing"; }
}
