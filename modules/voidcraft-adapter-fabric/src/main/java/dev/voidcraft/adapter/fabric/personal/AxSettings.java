package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.AxProfile;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** The server accepts bounded configuration values, never hit positions or energy accounts. */
public final class AxSettings {
    public static final ResourceLocation CHANNEL = PersonalCombatIds.id("ax07_profile");
    private static final String KEY = "ax07_profile";

    private AxSettings() {
    }

    public static AxProfile of(ItemStack stack) {
        int mode = AxMode.of(stack).ordinal();
        if (stack.getTag() != null && stack.getTag().contains(KEY)) {
            try {
                return AxProfile.decode(stack.getTag().getIntArray(KEY)).withMode(mode);
            } catch (IllegalArgumentException badTag) {
                // Invalid operator-supplied NBT gets the conservative preset.
            }
        }
        AxProfile light = AxProfile.preset(0, mode);
        if (mode == 2) {
            return light;
        }
        int[] values = light.encode();
        values[7] = 1;
        return AxProfile.decode(values);
    }

    static void save(ItemStack stack, AxProfile profile) {
        stack.getOrCreateTag().putInt(AxMode.TAG, profile.mode());
        stack.getOrCreateTag().putIntArray(KEY, profile.encode());
    }

    public static void write(FriendlyByteBuf buf, AxProfile profile) {
        for (int v : profile.encode()) {
            buf.writeInt(v);
        }
    }

    public static Optional<AxProfile> read(FriendlyByteBuf buf) {
        if (buf.readableBytes() != AxProfile.SIZE * 4) {
            return Optional.empty();
        }
        int[] v = new int[AxProfile.SIZE];
        for (int i = 0; i < v.length; i++) {
            v[i] = buf.readInt();
        }
        try {
            return Optional.of(AxProfile.decode(v));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }
}
