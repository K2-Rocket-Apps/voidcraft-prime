package dev.voidcraft.adapter.fabric.content;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * The class line and key-stat line a graded block shows on its item tooltip (Issue #271).
 *
 * <p>Common code on purpose: {@code Block#appendHoverText} is declared on the common
 * {@code Block} class and only ever called on a client, so a block can carry its tooltip without
 * this module naming anything in {@code net.minecraft.client}. Every number in a stat line comes
 * from the same model tuning the server simulates with — see {@link ComponentClassStats} — so the
 * tooltip cannot quote a rating the block does not have.
 */
public final class ComponentClassTooltip {

    private static final Component SEPARATOR = Component.literal(" · ");

    private final ComponentGrade grade;
    private final List<Component> stats;

    /**
     * @param grade the block's class
     * @param stats its key stats, in reading order; may be empty
     */
    public ComponentClassTooltip(ComponentGrade grade, List<Component> stats) {
        this.grade = Objects.requireNonNull(grade, "grade");
        this.stats = List.copyOf(Objects.requireNonNull(stats, "stats"));
    }

    /** @return the block's class */
    public ComponentGrade grade() {
        return grade;
    }

    /** @return the key stats, in reading order */
    public List<Component> stats() {
        return stats;
    }

    /**
     * The translation key a class's own name is under, {@code voidcraft.component_class.light}
     * and so on.
     *
     * @param grade the class
     * @return the key
     */
    public static String classNameKey(ComponentGrade grade) {
        return "voidcraft.component_class." + grade.id();
    }

    /**
     * Appends the class line and, when there are stats, one stat line.
     *
     * @param tooltip the item tooltip being built
     */
    public void appendTo(List<Component> tooltip) {
        Objects.requireNonNull(tooltip, "tooltip");
        tooltip.add(Component.translatable(
                        "tooltip.voidcraft.component_class", Component.translatable(classNameKey(grade)))
                .withStyle(colourOf(grade)));
        if (stats.isEmpty()) {
            return;
        }
        MutableComponent line = Component.empty();
        for (int i = 0; i < stats.size(); i++) {
            if (i > 0) {
                line.append(SEPARATOR);
            }
            line.append(stats.get(i));
        }
        tooltip.add(line.withStyle(ChatFormatting.GRAY));
    }

    /**
     * A cool blue for light, gold for capital, light purple for supercapital and dark aqua for strategic, the nearest chat colours to the blue-grey and
     * amber bands the class textures carry, so a block's tooltip and its faces say the same thing.
     */
    private static ChatFormatting colourOf(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> ChatFormatting.AQUA;
            case STANDARD -> ChatFormatting.WHITE;
            case CAPITAL -> ChatFormatting.GOLD;
            // ADR-0174: violet-white for supercapital and cyan-white for strategic, as their bands are drawn.
            case SUPERCAPITAL -> ChatFormatting.LIGHT_PURPLE;
            case STRATEGIC -> ChatFormatting.DARK_AQUA;
        };
    }
}
