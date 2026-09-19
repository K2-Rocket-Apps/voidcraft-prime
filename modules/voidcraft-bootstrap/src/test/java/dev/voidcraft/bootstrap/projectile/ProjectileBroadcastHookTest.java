package dev.voidcraft.bootstrap.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.adapter.fabric.projectile.ProjectileEventKind;
import dev.voidcraft.adapter.fabric.projectile.ProjectileEventPacket;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one place the server chooses which causal moment carries munition identity.
 *
 * <p><b>Why this tests a function rather than the hook's four methods.</b> Every send goes through
 * {@code ProjectileBroadcast}, which needs a running {@code MinecraftServer} to enumerate players —
 * the same constraint {@code GuidedWeaponsBootstrapWiringTest}'s own javadoc records about the
 * composition root — so a plain JVM test cannot observe a payload leaving the hook. Issue #153
 * therefore put the whole choice in one package-private function gated on the event kind, so the
 * behaviour that matters is the function's, and a call site cannot disagree with it: the cases below
 * prove that a moment which is not a launch carries no family <em>even when handed one</em>.
 */
class ProjectileBroadcastHookTest {

    @Test
    @DisplayName("a launch carries its own munition family, whichever family it is")
    void aLaunchCarriesItsFamily() {
        for (MunitionKind family : MunitionKind.values()) {
            assertEquals((byte) family.ordinal(),
                    ProjectileBroadcastHook.munitionKindOrdinalFor(
                            ProjectileEventKind.LAUNCH, Optional.of(family)),
                    family + " must reach the wire as its own ordinal");
        }
    }

    @Test
    @DisplayName("no moment but a launch carries a family, even when one is handed to it")
    void onlyALaunchCarriesAFamily() {
        for (ProjectileEventKind kind : ProjectileEventKind.values()) {
            if (kind == ProjectileEventKind.LAUNCH) {
                continue;
            }
            for (MunitionKind family : MunitionKind.values()) {
                assertEquals(ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                        ProjectileBroadcastHook.munitionKindOrdinalFor(kind, Optional.of(family)),
                        kind + " names a round the client was already told the family of, so "
                                + "re-sending it would cost a byte a moment for nothing");
            }
            assertEquals(ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                    ProjectileBroadcastHook.munitionKindOrdinalFor(kind, Optional.empty()),
                    kind + " carries no family");
        }
    }

    @Test
    @DisplayName("a launch with no family named falls back to the sentinel rather than an ordinal")
    void aLaunchWithoutAFamilyCarriesTheSentinel() {
        assertEquals(ProjectileEventPacket.UNKNOWN_MUNITION_KIND,
                ProjectileBroadcastHook.munitionKindOrdinalFor(
                        ProjectileEventKind.LAUNCH, Optional.empty()));
    }

    @Test
    @DisplayName("every munition family survives the narrowing cast the wire's one byte forces")
    void everyFamilyFitsTheOneByteTheWireGivesIt() {
        for (MunitionKind family : MunitionKind.values()) {
            byte onTheWire = ProjectileBroadcastHook.munitionKindOrdinalFor(
                    ProjectileEventKind.LAUNCH, Optional.of(family));

            assertEquals(family.ordinal(), onTheWire,
                    "a family whose ordinal does not survive the cast would be mis-sent");
            assertEquals(family, MunitionKind.values()[onTheWire],
                    "and must decode back to itself");
        }
    }

    @Test
    @DisplayName("a missing argument is a programming error rather than a silently wrong byte")
    void nullArgumentsAreRefused() {
        assertThrows(NullPointerException.class,
                () -> ProjectileBroadcastHook.munitionKindOrdinalFor(null, Optional.empty()));
        assertThrows(NullPointerException.class,
                () -> ProjectileBroadcastHook.munitionKindOrdinalFor(ProjectileEventKind.LAUNCH, null));
    }
}
