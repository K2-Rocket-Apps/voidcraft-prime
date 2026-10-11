package dev.voidcraft.adapter.fabric.content;

import dev.voidcraft.model.presentation.MachineryCondition;
import java.util.Locale;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/** Chunk-replicated presentation only. No command or simulation reads this property. */
public final class MachineryConditionProperty {

    public static final EnumProperty<Value> CONDITION = EnumProperty.create("condition", Value.class);

    private MachineryConditionProperty() {
    }

    /** Offline is first so a vanilla property definition also starts fail-closed. */
    public enum Value implements StringRepresentable {
        OFFLINE,
        ACTIVE,
        DAMAGED;

        @Override
        public String getSerializedName() {
            return name().toLowerCase(Locale.ROOT);
        }

        /** Converts the engine-independent committed projection to a blockstate value. */
        public static Value of(MachineryCondition condition) {
            return valueOf(condition.name());
        }
    }
}
