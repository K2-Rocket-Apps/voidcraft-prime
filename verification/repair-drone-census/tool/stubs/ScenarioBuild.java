package dev.voidcraft.bootstrap.scenario;
/** Census-only stub. */
public final class ScenarioBuild {
    public record Fitted() {}
    public static Fitted fitted(Object... any) { return new Fitted(); }
}
