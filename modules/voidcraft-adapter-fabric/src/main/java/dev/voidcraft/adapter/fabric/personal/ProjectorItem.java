package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.Projector;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/** The battery, field and thermal history travel with the item. The active lease never does. */
public final class ProjectorItem extends Item {
    static final String TAG = "voidcraft_aegis";

    ProjectorItem() {
        super(new Item.Properties().stacksTo(1));
    }

    @Override
    public boolean shouldOverrideMultiplayerNbt() {
        return false;
    }

    public static boolean compatible(ItemStack main, ItemStack off) {
        boolean a = main.getItem() instanceof ProjectorItem;
        boolean b = off.getItem() instanceof ProjectorItem;
        if (a == b) return false;
        return !((a ? off : main).getItem() instanceof PhaserItem phaser)
                || phaser.family() == dev.voidcraft.model.personal.PersonalWeaponFamily.PISTOL;
    }

    /** Internal meter updates are already sent to the holder. Preserve all other equipment changes. */
    public static boolean sameEquipment(ItemStack old, ItemStack current) {
        if (!(old.getItem() instanceof ProjectorItem) || old.getItem() != current.getItem()
                || old.getCount() != current.getCount()) return false;
        var a = old.getTagElement(TAG);
        var b = current.getTagElement(TAG);
        if (a == null || b == null || !a.hasUUID("id") || !b.hasUUID("id")
                || !a.getUUID("id").equals(b.getUUID("id"))) return false;
        var before = old.getTag();
        var after = current.getTag();
        if (before.size() != after.size()) return false;
        for (String key : before.getAllKeys()) {
            if (!TAG.equals(key) && !java.util.Objects.equals(before.get(key), after.get(key))) return false;
        }
        return true;
    }

    static UUID identity(ItemStack item) {
        var tag = item.getOrCreateTagElement(TAG);
        if (!tag.hasUUID("id")) tag.putUUID("id", UUID.randomUUID());
        return tag.getUUID("id");
    }

    static Projector.State read(ItemStack item, long now) {
        var t = item.getTagElement(TAG);
        if (t == null) t = new CompoundTag();
        var r = AegisServer.rules;
        return new Projector.State(bounded(t, "charge", r.cell() * 1000),
                bounded(t, "field", r.capacity() * 1000), bounded(t, "heat", r.trip()),
                t.getBoolean("hot"), t.getLong("regen"), t.getLong("lock"), 0,
                Math.min(now, Math.max(0, t.getLong("time"))), false).advance(now, r);
    }

    private static int bounded(CompoundTag t, String key, int maximum) {
        return Math.min(maximum, Math.max(0, t.getInt(key)));
    }

    static void save(ItemStack item, Projector.State s) {
        var t = item.getOrCreateTagElement(TAG);
        t.putInt("charge", s.charge());
        t.putInt("field", s.field());
        t.putInt("heat", s.heat());
        t.putBoolean("hot", s.tripped());
        t.putLong("regen", s.regenAt());
        t.putLong("lock", s.unlockAt());
        t.putLong("time", s.tick());
    }

    static boolean needsCharge(ItemStack item, long now) {
        return read(item, now).charge() < AegisServer.rules.cell() * 1000;
    }

    static void charge(ItemStack item, long amount, long now) {
        var before = read(item, now);
        save(item, before.withCharge((int) Math.min(AegisServer.rules.cell() * 1000L, before.charge() + amount)));
    }

    @Override
    public void appendHoverText(ItemStack item, Level level, List<Component> lines, TooltipFlag flag) {
        var t = item.getTagElement(TAG);
        if (t != null) lines.add(Component.translatable("voidcraft.aegis.info",
                t.getInt("field") / 1000, t.getInt("charge") / 1000, t.getInt("heat")));
        lines.add(Component.translatable("voidcraft.aegis.help"));
    }
}
