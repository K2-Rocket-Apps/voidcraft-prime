package dev.voidcraft.model.assembly;

/** Validates a client proposal against the authoritative summary. */
public final class AssemblyProposal {
    private AssemblyProposal() {}
    public record Result(AssemblySummary summary, String reason) {}
    public static Result rescan(AssemblySummary current, String name) {
        var error = AssemblyName.validate(name);
        if (error.isPresent()) return new Result(current, error.orElseThrow());
        return new Result(new AssemblySummary(name, current.blocks(), current.width(), current.height(),
                current.length(), current.helm(), current.engines(), current.power(), current.lifeSupport(),
                current.assemblyAllowed(), current.flightReady(), current.warnings()), "");
    }
}
