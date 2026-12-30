package dev.voidcraft.adapter.fabric.client.automation;

import dev.voidcraft.adapter.fabric.bridge.AutomationConsoleMenu;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDropdown;
import dev.voidcraft.adapter.fabric.client.menu.AuditedScreen;
import dev.voidcraft.adapter.fabric.client.menu.HoloTextField;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.contract.automation.AutomationConsoleView;
import dev.voidcraft.model.automation.AutomationAction;
import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.automation.AutomationComparison;
import dev.voidcraft.model.automation.AutomationCondition;
import dev.voidcraft.model.automation.AutomationConditionKind;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationLimits;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleState;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationTemplates;
import dev.voidcraft.model.automation.AutomationTrigger;
import dev.voidcraft.model.automation.AutomationTriggerKind;
import dev.voidcraft.model.automation.AutomationValue;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The Automation Console's screen (ADR-0147 D8): the ship's existing automations and switches, her crew-made rules,
 * an editor for one rule, and the journal of what fired and what the ship refused.
 *
 * <p>Four pages, chosen by their tabs or the number keys 1 to 4. <b>Systems</b> shows one card per existing
 * automation with its live state and, where a control already exists, its keys. <b>Rules</b> lists the rules in order
 * with where each stands and why, and switches, runs, edits, moves and deletes them (delete asks twice). <b>Editor</b>
 * builds one rule: its parts listed on the left, the chosen part's controls on the right, and the rule as one sentence
 * at the foot. <b>Log</b> is the ship's journal. Every value is chosen from the closed vocabulary the server accepts;
 * nothing is typed but a rule's name and group.
 *
 * <p>It decides nothing. What it draws is the server's view of the ship; what it sends is an edit, which the station
 * pipeline admits or refuses against this seat's own session and lease.
 */
public final class AutomationConsoleScreen extends AbstractContainerScreen<AutomationConsoleMenu>
        implements AuditedScreen {

    private static final int GREEN = 0x60EB82;
    private static final int AMBER = 0xFFB347;
    private static final int RED = 0xFF4D5E;
    private static final int GREY = 0x8A96A0;
    private static final int TEXT = 0xFFD8F4FF;
    private static final int DIM = 0xFF8FB4C4;
    private static final int KEY_HEIGHT = 14;
    private static final int ROW_HEIGHT = 38;
    private static final int CARD_HEIGHT = 44;
    private static final long CONFIRM_MILLIS = 3000;

    private enum Page { SYSTEMS, RULES, EDITOR, LOG }

    private static Page lastPage = Page.SYSTEMS;

    private Page page = lastPage;
    private Box panel;
    private Box content;
    private UiText text;
    private long drawnView = -1;
    private int scroll;
    private int template;
    private int groupFilter;
    private int deleteArmed;
    private long deleteArmedAt;
    private Draft draft;
    private int part;
    private final List<HoloDropdown> dropdowns = new ArrayList<>();

    /**
     * @param menu the console's menu
     * @param inventory the player's inventory
     * @param title the screen's title
     */
    public AutomationConsoleScreen(AutomationConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        AutomationClient.reset();
    }

    // -----------------------------------------------------------------
    // Layout and widgets
    // -----------------------------------------------------------------

    @Override
    protected void init() {
        int w = Math.min(width - 16, 560);
        int h = Math.min(height - 16, 320);
        panel = new Box((width - w) / 2, (height - h) / 2, w, h);
        this.imageWidth = w;
        this.imageHeight = h;
        super.init();
        this.leftPos = panel.x();
        this.topPos = panel.y();
        text = new UiText(font);
        dropdowns.clear();
        content = new Box(panel.x() + 10, panel.y() + 40, panel.width() - 20, panel.height() - 50);
        int tabWidth = Math.min(90, (panel.width() - 20 - 9) / 4);
        Page[] pages = Page.values();
        for (int index = 0; index < pages.length; index++) {
            Page target = pages[index];
            addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.automation.page."
                    + target.name().toLowerCase(Locale.ROOT), index + 1), button -> show(target))
                    .bounds(panel.x() + 10 + index * (tabWidth + 3), panel.y() + 20, tabWidth, KEY_HEIGHT)
                    .build().selected(page == target));
        }
        AutomationConsoleView view = AutomationClient.view();
        switch (page) {
            case SYSTEMS -> initSystems(view);
            case RULES -> initRules(view);
            case EDITOR -> initEditor(view);
            case LOG -> { }
        }
        drawnView = AutomationClient.received();
    }

    private void show(Page target) {
        if (target == Page.EDITOR && draft == null) {
            draft = Draft.fresh();
            part = 0;
        }
        page = target;
        lastPage = target == Page.EDITOR ? Page.RULES : target;
        scroll = 0;
        rebuildWidgets();
    }

    private HoloButton key(int x, int y, int w, Component label, Runnable press) {
        return addRenderableWidget(HoloButton.holo(label, button -> press.run()).bounds(x, y, w, KEY_HEIGHT).build());
    }

    private HoloButton key(int x, int y, int w, String literal, Runnable press) {
        return key(x, y, w, Component.literal(literal), press);
    }

    private static void send(AutomationEdit edit) {
        AutomationClient.send(edit);
    }

    // -----------------------------------------------------------------
    // Systems
    // -----------------------------------------------------------------

    private int columns() {
        return content.width() >= 420 ? 2 : 1;
    }

    private int cardWidth() {
        return (content.width() - (columns() - 1) * 8) / columns();
    }

    private int visibleCardRows() {
        return Math.max(1, content.height() / (CARD_HEIGHT + 6));
    }

    private void initSystems(AutomationConsoleView view) {
        List<AutomationConsoleView.SystemRow> systems = view.systems();
        int perRow = columns();
        int rows = (systems.size() + perRow - 1) / perRow;
        scroll = Math.max(0, Math.min(scroll, rows - visibleCardRows()));
        boolean locked = view.suspended();
        for (int index = 0; index < systems.size(); index++) {
            int row = index / perRow - scroll;
            if (row < 0 || row >= visibleCardRows()) {
                continue;
            }
            int x = content.x() + (index % perRow) * (cardWidth() + 8);
            int y = content.y() + 4 + row * (CARD_HEIGHT + 6);
            int keyY = y + CARD_HEIGHT - KEY_HEIGHT - 4;
            int right = x + cardWidth() - 6;
            String name = systems.get(index).name();
            switch (name) {
                case "RETURN FIRE" -> switchKeys(view, AutomationSwitch.RETURN_FIRE, right, keyY, locked);
                case "COURSE KEEPER" -> switchKeys(view, AutomationSwitch.COURSE_KEEPER, right, keyY, false);
                case "PURSUE WARP FOLLOW" ->
                        switchKeys(view, AutomationSwitch.WARP_FOLLOW_PURSUIT, right, keyY, locked);
                case "ENGAGE ALL WARP FOLLOW" ->
                        switchKeys(view, AutomationSwitch.WARP_FOLLOW_ENGAGE, right, keyY, locked);
                case "CUSTOM RULES" -> switchKeys(view, AutomationSwitch.CUSTOM_RULES, right, keyY, false);
                case "ENGAGE ALL" -> actionKeys(right, keyY, locked,
                        new String[] {"ENGAGE", "STOP"},
                        AutomationAction.of(AutomationActionKind.ENGAGE_ALL, 2, 0),
                        AutomationAction.of(AutomationActionKind.ENGAGE_ALL, 0, 0));
                case "AUTOPILOT" -> actionKeys(right, keyY, locked, new String[] {"HOLD", "OFF"},
                        AutomationAction.of(AutomationActionKind.AUTOPILOT, 1, 0),
                        AutomationAction.of(AutomationActionKind.AUTOPILOT, 0, 0));
                case "POINT DEFENSE" -> actionKeys(right, keyY, locked, new String[] {"AUTO", "OFF"},
                        AutomationAction.of(AutomationActionKind.POINT_DEFENSE, PointDefenseMode.AUTO.ordinal(), 0),
                        AutomationAction.of(AutomationActionKind.POINT_DEFENSE, PointDefenseMode.OFF.ordinal(), 0));
                default -> { }
            }
        }
    }

    private void switchKeys(AutomationConsoleView view, AutomationSwitch which, int right, int y, boolean locked) {
        boolean on = view.switches().stream().filter(row -> row.which() == which)
                .map(AutomationConsoleView.SwitchRow::on).findFirst().orElse(which.defaultOn());
        HoloButton off = key(right - 32, y, 32, "OFF", () -> send(new AutomationEdit.SetSwitch(which, false)));
        off.selected(!on);
        off.active = !locked;
        off.setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.automation.switch.tooltip",
                which.label())));
        HoloButton onKey = key(right - 66, y, 32, "ON", () -> send(new AutomationEdit.SetSwitch(which, true)));
        onKey.selected(on);
        onKey.active = !locked;
    }

    private void actionKeys(int right, int y, boolean locked, String[] labels, AutomationAction first,
            AutomationAction second) {
        HoloButton b = key(right - 40, y, 40, labels[1], () -> send(new AutomationEdit.RunAction(second)));
        HoloButton a = key(right - 84, y, 42, labels[0], () -> send(new AutomationEdit.RunAction(first)));
        a.active = !locked;
        b.active = !locked;
        a.setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.automation.action.tooltip")));
    }

    private void renderSystems(GuiGraphics graphics, AutomationConsoleView view) {
        List<AutomationConsoleView.SystemRow> systems = view.systems();
        if (systems.isEmpty()) {
            text.draw(graphics, Component.translatable("screen.voidcraft.automation.waiting").getString(),
                    content.x() + 4, content.y() + 8, content.width() - 8, DIM);
            return;
        }
        int perRow = columns();
        for (int index = 0; index < systems.size(); index++) {
            int row = index / perRow - scroll;
            if (row < 0 || row >= visibleCardRows()) {
                continue;
            }
            AutomationConsoleView.SystemRow system = systems.get(index);
            int x = content.x() + (index % perRow) * (cardWidth() + 8);
            int y = content.y() + 4 + row * (CARD_HEIGHT + 6);
            int lamp = lampColour(system.lamp());
            HoloChrome.card(graphics, font, x, y, cardWidth(), CARD_HEIGHT, Component.literal(system.name()), lamp);
            HoloChrome.pill(graphics, font, x + 6, y + 8, Math.min(120, cardWidth() / 2),
                    Component.literal(system.state().toUpperCase(Locale.ROOT)), lamp);
            text.draw(graphics, system.detail(), x + 6, y + 22, cardWidth() - 12, DIM);
        }
    }

    private static int lampColour(AutomationConsoleView.Lamp lamp) {
        return switch (lamp) {
            case ACTIVE -> GREEN;
            case STANDBY -> HoloChrome.CYAN;
            case OFF -> GREY;
            case BLOCKED -> RED;
        };
    }

    // -----------------------------------------------------------------
    // Rules
    // -----------------------------------------------------------------

    private List<String> groups(AutomationConsoleView view) {
        List<String> groups = new ArrayList<>();
        groups.add("");
        for (AutomationConsoleView.RuleRow row : view.rules()) {
            if (!row.rule().group().isEmpty() && !groups.contains(row.rule().group())) {
                groups.add(row.rule().group());
            }
        }
        return groups;
    }

    private List<AutomationConsoleView.RuleRow> shownRules(AutomationConsoleView view) {
        List<String> groups = groups(view);
        groupFilter = Math.max(0, Math.min(groupFilter, groups.size() - 1));
        String group = groups.get(groupFilter);
        return view.rules().stream().filter(row -> group.isEmpty() || row.rule().group().equals(group)).toList();
    }

    private int visibleRuleRows() {
        return Math.max(1, (content.height() - 22) / ROW_HEIGHT);
    }

    private void initRules(AutomationConsoleView view) {
        int y = content.y();
        boolean full = view.rules().size() >= AutomationLimits.MAX_RULES;
        HoloButton fresh = key(content.x(), y, 60, Component.translatable("screen.voidcraft.automation.new"), () -> {
            draft = Draft.fresh();
            part = 0;
            show(Page.EDITOR);
        });
        fresh.active = !full;
        List<String> templates = AutomationTemplates.names();
        template = Math.floorMod(template, templates.size());
        stepper(content.x() + 64, y, 150, templates.get(template), delta -> {
            template = Math.floorMod(template + delta, templates.size());
            rebuildWidgets();
        });
        HoloButton add = key(content.x() + 218, y, 48, Component.translatable("screen.voidcraft.automation.add"),
                () -> AutomationTemplates.named(templates.get(template)).ifPresent(rule ->
                        send(new AutomationEdit.SaveRule(view.revision(), rule))));
        add.active = !full && view.revision() >= 0;
        add.setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.automation.template.tooltip")));
        List<String> groups = groups(view);
        groupFilter = Math.max(0, Math.min(groupFilter, groups.size() - 1));
        if (content.width() >= 420) {
            String group = groups.get(groupFilter);
            stepper(content.x() + content.width() - 140, y, 140, group.isEmpty()
                    ? Component.translatable("screen.voidcraft.automation.all_groups").getString() : group,
                    delta -> {
                        groupFilter = Math.floorMod(groupFilter + delta, groups.size());
                        scroll = 0;
                        rebuildWidgets();
                    });
        }
        List<AutomationConsoleView.RuleRow> rules = shownRules(view);
        scroll = Math.max(0, Math.min(scroll, rules.size() - visibleRuleRows()));
        for (int shown = 0; shown < visibleRuleRows() && scroll + shown < rules.size(); shown++) {
            AutomationRule rule = rules.get(scroll + shown).rule();
            int rowY = content.y() + 22 + shown * ROW_HEIGHT;
            int right = content.x() + content.width();
            boolean confirming = deleteArmed == rule.id()
                    && System.currentTimeMillis() - deleteArmedAt < CONFIRM_MILLIS;
            HoloButton delete = key(right - 34, rowY, 34, confirming ? "SURE?" : "DEL", () -> {
                if (deleteArmed == rule.id() && System.currentTimeMillis() - deleteArmedAt < CONFIRM_MILLIS) {
                    send(new AutomationEdit.DeleteRule(view.revision(), rule.id()));
                    deleteArmed = 0;
                } else {
                    deleteArmed = rule.id();
                    deleteArmedAt = System.currentTimeMillis();
                }
                rebuildWidgets();
            });
            if (confirming) {
                delete.accent(RED);
            }
            delete.setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.automation.delete.tooltip")));
            key(right - 50, rowY, 14, "v", () -> send(new AutomationEdit.MoveRule(view.revision(), rule.id(), 1)));
            key(right - 66, rowY, 14, "^", () -> send(new AutomationEdit.MoveRule(view.revision(), rule.id(), -1)));
            key(right - 100, rowY, 32, "EDIT", () -> {
                draft = Draft.of(rule);
                part = 0;
                show(Page.EDITOR);
            });
            HoloButton run = key(right - 132, rowY, 30, "RUN", () -> send(new AutomationEdit.RunRule(rule.id())));
            run.active = !view.suspended();
            run.setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.automation.run.tooltip")));
            HoloButton toggle = key(right - 166, rowY, 32, rule.enabled() ? "ON" : "OFF",
                    () -> send(new AutomationEdit.EnableRule(rule.id(), !rule.enabled())));
            toggle.selected(rule.enabled());
        }
    }

    private void renderRules(GuiGraphics graphics, AutomationConsoleView view) {
        List<AutomationConsoleView.RuleRow> rules = shownRules(view);
        if (rules.isEmpty()) {
            text.draw(graphics, Component.translatable(view.rules().isEmpty() ? "screen.voidcraft.automation.no_rules"
                    : "screen.voidcraft.automation.no_rules_in_group").getString(), content.x() + 4,
                    content.y() + 28, content.width() - 8, DIM);
            return;
        }
        for (int shown = 0; shown < visibleRuleRows() && scroll + shown < rules.size(); shown++) {
            AutomationConsoleView.RuleRow row = rules.get(scroll + shown);
            int rowY = content.y() + 22 + shown * ROW_HEIGHT;
            int colour = stateColour(row.state());
            graphics.fill(content.x(), rowY - 2, content.x() + content.width(), rowY + ROW_HEIGHT - 4,
                    HoloChrome.argb(0x30, 0x020A12));
            graphics.fill(content.x(), rowY - 2, content.x() + 2, rowY + ROW_HEIGHT - 4,
                    HoloChrome.argb(0xC0, colour));
            int nameWidth = content.width() - 170 - 76;
            HoloChrome.pill(graphics, font, content.x() + 6, rowY + 1, 70,
                    Component.literal(row.state().name()), colour);
            String name = row.rule().name() + (row.rule().group().isEmpty() ? "" : "  [" + row.rule().group() + "]");
            text.draw(graphics, name, content.x() + 80, rowY + 3, Math.max(20, nameWidth), TEXT);
            text.draw(graphics, row.rule().describe(), content.x() + 6, rowY + 15, content.width() - 12, DIM);
            String fired = row.lastFiredTick() == Long.MIN_VALUE ? "never fired"
                    : "fired " + age(view.tick() - row.lastFiredTick()) + " ago, " + row.firings() + "x";
            boolean explain = row.state() == AutomationRuleState.BLOCKED || row.state() == AutomationRuleState.WAITING
                    || row.state() == AutomationRuleState.SUSPENDED || row.state() == AutomationRuleState.ACTIVE;
            text.draw(graphics, explain ? row.reason() + "  -  " + fired : fired, content.x() + 6, rowY + 25,
                    content.width() - 12, HoloChrome.argb(0xFF, HoloChrome.hot(colour, 0.35)));
        }
        if (rules.size() > visibleRuleRows()) {
            text.draw(graphics, (scroll + 1) + "-" + Math.min(rules.size(), scroll + visibleRuleRows()) + " of "
                    + rules.size(), content.x() + content.width() - 70, panel.y() + panel.height() - 10, 70, DIM);
        }
    }

    private static int stateColour(AutomationRuleState state) {
        return switch (state) {
            case DISABLED -> GREY;
            case ARMED -> HoloChrome.CYAN;
            case ACTIVE -> GREEN;
            case WAITING, SUSPENDED -> AMBER;
            case BLOCKED -> RED;
        };
    }

    private static String age(long ticks) {
        long seconds = Math.max(0, ticks / 20);
        return seconds < 120 ? seconds + "s" : seconds < 7200 ? seconds / 60 + "m" : seconds / 3600 + "h";
    }

    // -----------------------------------------------------------------
    // The editor
    // -----------------------------------------------------------------

    private int partCount() {
        return 2 + draft.conditions.size() + draft.actions.size();
    }

    private void initEditor(AutomationConsoleView view) {
        if (draft == null) {
            draft = Draft.fresh();
        }
        part = Math.max(0, Math.min(part, partCount() - 1));
        int listWidth = Math.max(140, content.width() * 2 / 5);
        int y = content.y();
        int listRows = Math.max(1, (content.height() - 60) / (KEY_HEIGHT + 2));
        for (int index = 0; index < Math.min(partCount(), listRows); index++) {
            int chosen = index;
            HoloButton entry = key(content.x(), y + index * (KEY_HEIGHT + 2), listWidth, partLabel(index), () -> {
                part = chosen;
                rebuildWidgets();
            });
            entry.selected(index == part);
        }
        int addY = y + Math.min(partCount(), listRows) * (KEY_HEIGHT + 2) + 2;
        HoloButton addIf = key(content.x(), addY, listWidth / 2 - 2,
                Component.translatable("screen.voidcraft.automation.add_if"), () -> {
                    draft.conditions.add(new int[] {AutomationConditionKind.SHIELDS_RAISED.ordinal(),
                            AutomationComparison.IS.ordinal(), 1});
                    part = 1 + draft.conditions.size();
                    rebuildWidgets();
                });
        addIf.active = draft.conditions.size() < AutomationLimits.MAX_CONDITIONS && partCount() < listRows;
        HoloButton addThen = key(content.x() + listWidth / 2, addY, listWidth / 2,
                Component.translatable("screen.voidcraft.automation.add_then"), () -> {
                    draft.actions.add(new int[] {AutomationActionKind.SHIELDS.ordinal(), 1, 0, 0});
                    part = partCount() - 1;
                    rebuildWidgets();
                });
        addThen.active = draft.actions.size() < AutomationLimits.MAX_ACTIONS && partCount() < listRows;
        int x = content.x() + listWidth + 10;
        int w = content.width() - listWidth - 10;
        initPart(view, x, y, w);
        int footY = content.y() + content.height() - KEY_HEIGHT;
        HoloButton save = key(content.x() + content.width() - 124, footY, 60,
                Component.translatable("screen.voidcraft.automation.save"), () -> {
                    Optional<AutomationRule> rule = draft.build();
                    if (rule.isPresent()) {
                        send(new AutomationEdit.SaveRule(view.revision(), rule.orElseThrow()));
                        draft = null;
                        show(Page.RULES);
                    }
                });
        save.active = draft.build().isPresent() && view.revision() >= 0;
        save.accent(GREEN);
        key(content.x() + content.width() - 60, footY, 60, Component.translatable("screen.voidcraft.automation.cancel"),
                () -> {
                    draft = null;
                    show(Page.RULES);
                });
    }

    private String partLabel(int index) {
        if (index == 0) {
            return "WHEN  " + draft.triggerKind().describe(draft.triggerArgument);
        }
        int condition = index - 1;
        if (condition < draft.conditions.size()) {
            return (condition == 0 ? (draft.matchAll ? "IF ALL  " : "IF ANY  ") : "  AND  ".replace("AND",
                    draft.matchAll ? "AND" : "OR")) + draft.condition(condition).map(AutomationCondition::describe)
                    .orElse("(incomplete)");
        }
        int action = condition - draft.conditions.size();
        if (action < draft.actions.size()) {
            return "THEN " + (action + 1) + "  " + draft.action(action).map(AutomationAction::describe)
                    .orElse("(choose a breaker, door or airlock)");
        }
        return Component.translatable("screen.voidcraft.automation.settings").getString() + "  " + draft.name;
    }

    private void initPart(AutomationConsoleView view, int x, int y, int w) {
        if (part == 0) {
            AutomationTriggerKind[] kinds = AutomationTriggerKind.values();
            choice(x, y + 12, w, labels(kinds), draft.triggerKind, chosen -> {
                draft.triggerKind = chosen;
                draft.triggerArgument = kinds[chosen].value().min();
                rebuildWidgets();
            });
            value(x, y + 40, w, kinds[draft.triggerKind].value(), draft.triggerArgument, chosen -> {
                draft.triggerArgument = chosen;
                rebuildWidgets();
            });
            return;
        }
        int condition = part - 1;
        if (condition < draft.conditions.size()) {
            int[] c = draft.conditions.get(condition);
            AutomationConditionKind[] kinds = AutomationConditionKind.values();
            AutomationConditionKind kind = kinds[c[0]];
            choice(x, y + 12, w, labels(kinds), c[0], chosen -> {
                c[0] = chosen;
                c[1] = AutomationComparison.IS.ordinal();
                c[2] = kinds[chosen].value() == AutomationValue.BOOLEAN ? 1 : kinds[chosen].value().min();
                rebuildWidgets();
            });
            List<AutomationComparison> comparisons = kind.ordered() ? List.of(AutomationComparison.values())
                    : List.of(AutomationComparison.IS, AutomationComparison.IS_NOT);
            int at = Math.max(0, comparisons.indexOf(AutomationComparison.values()[c[1]]));
            stepper(x, y + 40, w, comparisons.get(at).words(), delta -> {
                c[1] = comparisons.get(Math.floorMod(at + delta, comparisons.size())).ordinal();
                rebuildWidgets();
            });
            value(x, y + 58, w, kind.value(), c[2], chosen -> {
                c[2] = chosen;
                rebuildWidgets();
            });
            key(x, y + 84, 70, Component.translatable("screen.voidcraft.automation.remove"), () -> {
                draft.conditions.remove(condition);
                part = Math.max(0, part - 1);
                rebuildWidgets();
            }).accent(RED);
            return;
        }
        int action = condition - draft.conditions.size();
        if (action < draft.actions.size()) {
            int[] a = draft.actions.get(action);
            AutomationActionKind[] kinds = AutomationActionKind.values();
            AutomationActionKind kind = kinds[a[0]];
            choice(x, y + 12, w, labels(kinds), a[0], chosen -> {
                a[0] = chosen;
                a[1] = kinds[chosen].first().min();
                a[2] = kinds[chosen].second().min();
                a[3] = 0;
                rebuildWidgets();
            });
            int rowY = y + 40;
            if (kind.first() != AutomationValue.NONE) {
                value(x, rowY, w, kind.first(), a[1], chosen -> {
                    a[1] = chosen;
                    rebuildWidgets();
                });
                rowY += 18;
            }
            if (kind.second() != AutomationValue.NONE && !(kind == AutomationActionKind.POWER_PIPS && a[1] == 3)) {
                value(x, rowY, w, kind.second(), a[2], chosen -> {
                    a[2] = chosen;
                    rebuildWidgets();
                });
                rowY += 18;
            }
            if (kind.needsCell()) {
                List<BlockCell> cells = cellsOf(view, kind);
                if (cells.isEmpty()) {
                    a[3] = 0;
                } else {
                    a[3] = Math.floorMod(a[3], cells.size());
                    stepper(x, rowY, w, AutomationAction.cellWords(cells.get(a[3])), delta -> {
                        a[3] = Math.floorMod(a[3] + delta, cells.size());
                        rebuildWidgets();
                    });
                }
                rowY += 18;
            }
            HoloButton remove = key(x, rowY + 8, 70, Component.translatable("screen.voidcraft.automation.remove"),
                    () -> {
                        draft.actions.remove(action);
                        part = Math.max(0, part - 1);
                        rebuildWidgets();
                    });
            remove.accent(RED);
            remove.active = draft.actions.size() > 1;
            return;
        }
        HoloTextField name = addRenderableWidget(new HoloTextField(font, x, y + 12, w, KEY_HEIGHT + 2,
                Component.translatable("screen.voidcraft.automation.name")));
        name.setMaxLength(AutomationLimits.MAX_NAME);
        name.setValue(draft.name);
        name.setResponder(value -> draft.name = value);
        HoloTextField group = addRenderableWidget(new HoloTextField(font, x, y + 42, w, KEY_HEIGHT + 2,
                Component.translatable("screen.voidcraft.automation.group")));
        group.setMaxLength(AutomationLimits.MAX_GROUP);
        group.setValue(draft.group);
        group.setResponder(value -> draft.group = value);
        HoloButton enabled = key(x, y + 66, w / 2 - 2, draft.enabled ? "ENABLED" : "DISABLED", () -> {
            draft.enabled = !draft.enabled;
            rebuildWidgets();
        });
        enabled.selected(draft.enabled);
        key(x + w / 2, y + 66, w / 2, draft.matchAll ? "MATCH ALL" : "MATCH ANY", () -> {
            draft.matchAll = !draft.matchAll;
            rebuildWidgets();
        }).setTooltip(Tooltip.create(Component.translatable("screen.voidcraft.automation.match.tooltip")));
        stepper(x, y + 96, w, "cooldown " + draft.cooldown + "s", delta -> {
            int step = draft.cooldown >= 60 ? 30 : draft.cooldown >= 10 ? 5 : 1;
            draft.cooldown = Math.max(AutomationLimits.MIN_COOLDOWN_SECONDS,
                    Math.min(AutomationLimits.MAX_COOLDOWN_SECONDS, draft.cooldown + delta * step));
            rebuildWidgets();
        });
    }

    private static List<BlockCell> cellsOf(AutomationConsoleView view, AutomationActionKind kind) {
        return view.cells().stream().filter(row -> row.kind() == kind).map(AutomationConsoleView.CellRow::cell)
                .toList();
    }

    private void renderEditor(GuiGraphics graphics, AutomationConsoleView view) {
        int listWidth = Math.max(140, content.width() * 2 / 5);
        int x = content.x() + listWidth + 10;
        int w = content.width() - listWidth - 10;
        String heading = part == 0 ? "WHEN" : part - 1 < draft.conditions.size() ? "IF"
                : part - 1 - draft.conditions.size() < draft.actions.size() ? "THEN" : "SETTINGS";
        HoloChrome.glowText(graphics, font, Component.literal(heading), x, content.y(),
                HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, 0.4)));
        if (heading.equals("SETTINGS")) {
            text.draw(graphics, Component.translatable("screen.voidcraft.automation.group").getString(), x,
                    content.y() + 33, w, DIM);
        }
        if (heading.equals("THEN")) {
            int action = part - 1 - draft.conditions.size();
            AutomationActionKind kind = AutomationActionKind.values()[draft.actions.get(action)[0]];
            text.draw(graphics, "pressed at: " + String.join(" or ", kind.roles().stream()
                    .map(role -> role.path().replace('_', ' ')).toList()) + " console", x, content.y() + 28, w,
                    DIM);
            if (kind.needsCell() && cellsOf(view, kind).isEmpty()) {
                text.draw(graphics, "this ship has no " + kind.name().toLowerCase(Locale.ROOT) + " to choose", x,
                        content.y() + 76, w, HoloChrome.argb(0xFF, RED));
            }
        }
        int footY = content.y() + content.height() - KEY_HEIGHT - 26;
        Optional<AutomationRule> rule = draft.build();
        List<String> lines = UiText.wrap(font, rule.map(AutomationRule::describe).orElse(draft.problem),
                content.width() - 8);
        for (int index = 0; index < Math.min(2, lines.size()); index++) {
            text.draw(graphics, lines.get(index), content.x() + 4, footY + index * 10, content.width() - 8,
                    rule.isPresent() ? TEXT : HoloChrome.argb(0xFF, RED));
        }
    }

    // -----------------------------------------------------------------
    // The log
    // -----------------------------------------------------------------

    private void renderLog(GuiGraphics graphics, AutomationConsoleView view) {
        text.draw(graphics, Component.translatable("screen.voidcraft.automation.legend").getString(), content.x() + 4,
                content.y() + 2, content.width() - 8, DIM);
        List<String> wrapped = new ArrayList<>();
        for (String line : view.journal()) {
            wrapped.addAll(UiText.wrap(font, line, content.width() - 8));
        }
        if (wrapped.isEmpty()) {
            text.draw(graphics, Component.translatable("screen.voidcraft.automation.no_log").getString(),
                    content.x() + 4, content.y() + 18, content.width() - 8, DIM);
            return;
        }
        int rows = Math.max(1, (content.height() - 16) / 10);
        int start = Math.max(0, wrapped.size() - rows - scroll);
        for (int index = 0; index < rows && start + index < wrapped.size(); index++) {
            String line = wrapped.get(start + index);
            int colour = line.contains("refused") || line.contains("not sent") || line.contains("stopped")
                    ? HoloChrome.argb(0xFF, RED) : line.contains(": done") ? HoloChrome.argb(0xFF, GREEN) : TEXT;
            text.draw(graphics, line, content.x() + 4, content.y() + 16 + index * 10, content.width() - 8, colour);
        }
    }

    // -----------------------------------------------------------------
    // Controls
    // -----------------------------------------------------------------

    private static List<String> labels(Enum<?>[] kinds) {
        List<String> labels = new ArrayList<>();
        for (Enum<?> kind : kinds) {
            labels.add(kind instanceof AutomationConditionKind condition ? condition.reading()
                    : kind.name().toLowerCase(Locale.ROOT).replace('_', ' '));
        }
        return labels;
    }

    /** A dropdown when its open list fits the screen, otherwise a stepper. */
    private void choice(int x, int y, int w, List<String> options, int selected, IntConsumer chosen) {
        if ((options.size() + 1) * 12 <= height - 8) {
            List<Component> components = options.stream().map(option -> (Component) Component.literal(option))
                    .toList();
            HoloDropdown dropdown = addRenderableWidget(new HoloDropdown(x, y, w, 12, components, selected, chosen));
            dropdowns.add(dropdown);
        } else {
            stepper(x, y, w, options.get(selected), delta -> chosen.accept(Math.floorMod(selected + delta,
                    options.size())));
        }
    }

    /** A value of the vocabulary: a stepper through its choices or its numeric range. */
    private void value(int x, int y, int w, AutomationValue type, int current, IntConsumer chosen) {
        if (type == AutomationValue.NONE) {
            return;
        }
        int step = type == AutomationValue.PERCENT ? 5 : type == AutomationValue.SECONDS
                ? (current >= 300 ? 60 : 10) : 1;
        stepper(x, y, w, type.label(current), delta -> {
            int next = current + delta * step;
            if (type.named()) {
                next = Math.floorMod(current + delta, type.max() + 1);
            } else {
                next = Math.max(type.min(), Math.min(type.max(), next));
            }
            chosen.accept(next);
        });
    }

    private void stepper(int x, int y, int w, String label, IntConsumer delta) {
        key(x, y, 14, "<", () -> delta.accept(-1));
        HoloButton middle = key(x + 16, y, Math.max(10, w - 32), label, () -> delta.accept(1));
        middle.setTooltip(Tooltip.create(Component.literal(label)));
        key(x + w - 14, y, 14, ">", () -> delta.accept(1));
    }

    // -----------------------------------------------------------------
    // Frame
    // -----------------------------------------------------------------

    @Override
    protected void containerTick() {
        super.containerTick();
        boolean confirmExpired = deleteArmed != 0 && System.currentTimeMillis() - deleteArmedAt >= CONFIRM_MILLIS;
        if (confirmExpired) {
            deleteArmed = 0;
        }
        if ((AutomationClient.received() != drawnView && page != Page.EDITOR && page != Page.LOG) || confirmExpired) {
            rebuildWidgets();
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Drawn in render, under the widgets.
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The header carries the console's identity.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        text.clear();
        AutomationConsoleView view = AutomationClient.view();
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                HoloChrome.argb(0xFF, HoloChrome.CYAN), true);
        HoloChrome.glowText(graphics, font, Component.translatable("screen.voidcraft.automation.title"),
                panel.x() + 10, panel.y() + 7, HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, 0.45)));
        Component status = view.revision() < 0 ? Component.translatable("screen.voidcraft.automation.connecting")
                : view.suspended() ? Component.translatable("screen.voidcraft.automation.suspended")
                : Component.translatable("screen.voidcraft.automation.rules_count", view.rules().size(),
                        AutomationLimits.MAX_RULES);
        HoloChrome.pill(graphics, font, panel.x() + panel.width() - 170, panel.y() + 6, 160, status,
                view.suspended() ? AMBER : HoloChrome.CYAN);
        switch (page) {
            case SYSTEMS -> renderSystems(graphics, view);
            case RULES -> renderRules(graphics, view);
            case EDITOR -> renderEditor(graphics, view);
            case LOG -> renderLog(graphics, view);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        for (HoloDropdown dropdown : dropdowns) {
            dropdown.renderList(graphics, mouseX, mouseY, height);
        }
        renderTooltip(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (HoloDropdown dropdown : dropdowns) {
            if (dropdown.listClicked(mouseX, mouseY, height)) {
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (page == Page.EDITOR) {
            return super.mouseScrolled(mouseX, mouseY, delta);
        }
        scroll = Math.max(0, scroll - (int) Math.signum(delta));
        if (page != Page.LOG) {
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        boolean typing = getFocused() instanceof HoloTextField field && field.isFocused();
        if (typing && keyCode != GLFW.GLFW_KEY_ESCAPE && keyCode != GLFW.GLFW_KEY_TAB) {
            // Typing a name must not trigger the inventory key or switch pages.
            getFocused().keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_4) {
            show(Page.values()[keyCode - GLFW.GLFW_KEY_1]);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public List<UiText.Run> drawnText() {
        return text == null ? List.of() : text.runs();
    }

    @Override
    public Box auditBounds() {
        return panel;
    }

    // -----------------------------------------------------------------
    // The rule being edited
    // -----------------------------------------------------------------

    /** A rule while it is edited: plain fields the controls write, built into a validated rule on demand. */
    private static final class Draft {
        int id;
        String name = "New rule";
        String group = "";
        boolean enabled = true;
        boolean matchAll = true;
        int cooldown = 10;
        int triggerKind = AutomationTriggerKind.SHIELD_FACE_COLLAPSED.ordinal();
        int triggerArgument;
        /** Each: kind, comparison, value. */
        final List<int[]> conditions = new ArrayList<>();
        /** Each: kind, first, second, the index of its cell in the view's picker. */
        final List<int[]> actions = new ArrayList<>();
        /** Cells the actions named when the draft was made from a rule, by action index. */
        final List<Optional<BlockCell>> namedCells = new ArrayList<>();
        String problem = "";

        static Draft fresh() {
            Draft draft = new Draft();
            draft.actions.add(new int[] {AutomationActionKind.SHIELDS.ordinal(), 1, 0, 0});
            draft.namedCells.add(Optional.empty());
            return draft;
        }

        static Draft of(AutomationRule rule) {
            Draft draft = new Draft();
            draft.id = rule.id();
            draft.name = rule.name();
            draft.group = rule.group();
            draft.enabled = rule.enabled();
            draft.matchAll = rule.matchAll();
            draft.cooldown = rule.cooldownSeconds();
            draft.triggerKind = rule.trigger().kind().ordinal();
            draft.triggerArgument = rule.trigger().argument();
            for (AutomationCondition condition : rule.conditions()) {
                draft.conditions.add(new int[] {condition.kind().ordinal(), condition.comparison().ordinal(),
                        condition.value()});
            }
            for (AutomationAction action : rule.actions()) {
                draft.actions.add(new int[] {action.kind().ordinal(), action.first(), action.second(), 0});
                draft.namedCells.add(action.cell());
            }
            return draft;
        }

        AutomationTriggerKind triggerKind() {
            return AutomationTriggerKind.values()[triggerKind];
        }

        Optional<AutomationCondition> condition(int index) {
            int[] c = conditions.get(index);
            try {
                return Optional.of(new AutomationCondition(AutomationConditionKind.values()[c[0]],
                        AutomationComparison.values()[c[1]], c[2]));
            } catch (IllegalArgumentException invalid) {
                return Optional.empty();
            }
        }

        Optional<AutomationAction> action(int index) {
            int[] a = actions.get(index);
            AutomationActionKind kind = AutomationActionKind.values()[a[0]];
            Optional<BlockCell> cell = Optional.empty();
            if (kind.needsCell()) {
                List<BlockCell> cells = cellsOf(AutomationClient.view(), kind);
                Optional<BlockCell> named = index < namedCells.size() ? namedCells.get(index) : Optional.empty();
                if (named.isPresent() && cells.indexOf(named.orElseThrow()) >= 0) {
                    a[3] = cells.indexOf(named.orElseThrow());
                    if (index < namedCells.size()) {
                        namedCells.set(index, Optional.empty());
                    }
                }
                if (cells.isEmpty()) {
                    return named.flatMap(kept -> build(kind, a, Optional.of(kept)));
                }
                cell = Optional.of(cells.get(Math.floorMod(a[3], cells.size())));
            }
            return build(kind, a, cell);
        }

        private static Optional<AutomationAction> build(AutomationActionKind kind, int[] a, Optional<BlockCell> cell) {
            try {
                return Optional.of(new AutomationAction(kind, a[1], a[2], cell));
            } catch (IllegalArgumentException invalid) {
                return Optional.empty();
            }
        }

        Optional<AutomationRule> build() {
            try {
                List<AutomationCondition> built = new ArrayList<>();
                for (int index = 0; index < conditions.size(); index++) {
                    built.add(condition(index).orElseThrow(() -> new IllegalArgumentException(
                            "a condition is incomplete")));
                }
                List<AutomationAction> done = new ArrayList<>();
                for (int index = 0; index < actions.size(); index++) {
                    done.add(action(index).orElseThrow(() -> new IllegalArgumentException(
                            "an action needs a breaker, door or airlock this ship has")));
                }
                AutomationRule rule = new AutomationRule(id, name, group, enabled,
                        new AutomationTrigger(triggerKind(), triggerArgument), matchAll, built, done, cooldown);
                problem = "";
                return Optional.of(rule);
            } catch (IllegalArgumentException invalid) {
                problem = "Not ready: " + invalid.getMessage();
                return Optional.empty();
            }
        }
    }
}
