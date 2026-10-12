package dev.voidcraft.verification.issue2.boundary;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

final class ClientResourceBoundaryTest {

    @Test
    void staticModelsMayReadSharedResourcesWithoutReachingServerAuthority() throws Exception {
        ModuleRules rules = ModuleRules.parse(Path.of(System.getProperty("voidcraft.moduleRules")));
        ModuleRules.Module adapter = rules.moduleForPath("voidcraft-adapter-fabric-client/src/main/java/Model.java");
        String resources = "net.minecraft.server.packs.resources.";
        assertTrue(rules.resolve(adapter, resources + "ResourceManager").allowed());
        assertTrue(rules.resolve(adapter, resources + "Resource").allowed());
        assertFalse(rules.resolve(adapter, resources + "ReloadableResourceManager").allowed());
        assertFalse(rules.resolve(adapter, "net.minecraft.server.MinecraftServer").allowed());
        assertFalse(rules.resolve(adapter, "net.minecraft.server.level.ServerLevel").allowed());
        ModuleRules.Module presentation = rules.moduleForPath("voidcraft-client/src/main/java/Model.java");
        assertFalse(rules.resolve(presentation, resources + "ResourceManager").allowed());
    }
}
