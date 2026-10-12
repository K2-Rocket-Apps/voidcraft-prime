package dev.voidcraft.adapter.fabric.client.model;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Optional;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.Test;

class StaticMeshModelsTest {

    @Test
    void missingMandatoryIndexFailsInsteadOfPublishingInvisibleVanillaModels() throws Exception {
        ResourceManager resources = (ResourceManager) Proxy.newProxyInstance(
                ResourceManager.class.getClassLoader(), new Class<?>[] {ResourceManager.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("getResource")) {
                        return Optional.empty();
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        var prepare = StaticMeshModels.class.getDeclaredMethod("prepare", ResourceManager.class);
        prepare.setAccessible(true);

        var thrown = assertThrows(InvocationTargetException.class, () -> prepare.invoke(null, resources));
        var cause = assertInstanceOf(IllegalStateException.class, thrown.getCause());
        assertTrue(cause.getMessage().contains("voidcraft:asset_pipeline_index.json"));
    }
}
