package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.personal.ArmoryRackBlock;
import dev.voidcraft.adapter.fabric.personal.ArmoryRackBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * Draws what an armory rack holds on its face (ADR-0149): two rows of three, each weapon or cell hung upright in its
 * cradle, so a crew sees at a glance what is in the armory. The contents are the server's (the block entity's synced
 * copy); this only draws them.
 */
public final class ArmoryRackRenderer implements BlockEntityRenderer<ArmoryRackBlockEntity> {

    public ArmoryRackRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(ArmoryRackBlockEntity rack, float partialTick, PoseStack poses, MultiBufferSource buffers,
            int light, int overlay) {
        Direction facing = rack.getBlockState().getValue(ArmoryRackBlock.FACING);
        Minecraft client = Minecraft.getInstance();
        for (int slot = 0; slot < ArmoryRackBlockEntity.SLOTS; slot++) {
            ItemStack stack = rack.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            int column = slot % 3;
            int row = slot / 3;
            poses.pushPose();
            poses.translate(0.5, 0.5, 0.5);
            poses.mulPose(Axis.YP.rotationDegrees(-facing.toYRot()));
            // On the face, a little proud of it, columns across and rows down.
            poses.translate((column - 1) * 0.28, 0.2 - row * 0.4, -0.30);
            poses.mulPose(Axis.ZP.rotationDegrees(-45.0f));
            poses.scale(0.42f, 0.42f, 0.42f);
            client.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY,
                    poses, buffers, rack.getLevel(), (int) rack.getBlockPos().asLong() + slot);
            poses.popPose();
        }
    }
}
