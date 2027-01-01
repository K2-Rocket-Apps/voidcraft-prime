package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.automation.ShipAutomationRules;
import dev.voidcraft.contract.automation.AutomationConsoleView;
import dev.voidcraft.domain.automation.ShipAutomationBook;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.AutomationEdit;
import dev.voidcraft.model.automation.AutomationRule;
import dev.voidcraft.model.automation.AutomationRuleSet;
import dev.voidcraft.model.automation.AutomationSwitch;
import dev.voidcraft.model.automation.AutomationTemplates;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationFaultCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * {@code /voidcraftdev automation} and {@code inspect automation} (ADR-0147): one ship's automation, read and changed
 * as her Automation Console would, with the developer suite's server-origin grant in place of a seat at the console.
 * An edit made here lands in the same book the console's edits do; what a rule then does is still pressed from the
 * ship's own consoles and decided by the station pipeline.
 */
final class DevAutomation {

    private DevAutomation() {
    }

    static String run(DevCommandContext ctx, ShipKey ship, ActorKey actor, String verb, String arguments) {
        ShipAutomationBook book = ctx.automationBook()
                .orElseThrow(() -> new DevCommandException("ship automation is not composed on this server"));
        String[] words = arguments.isBlank() ? new String[0] : arguments.trim().split("\\s+");
        AutomationRuleSet set = book.of(ship);
        AutomationEdit edit = switch (verb.toLowerCase(Locale.ROOT)) {
            case "list" -> null;
            case "add" -> new AutomationEdit.SaveRule(set.revision(), AutomationTemplates.named(word(words, 0, verb))
                    .orElseThrow(() -> new DevCommandException("no template '" + words[0] + "'; templates: "
                            + String.join(", ", AutomationTemplates.names()))));
            case "enable" -> new AutomationEdit.EnableRule(rule(words, verb), true);
            case "disable" -> new AutomationEdit.EnableRule(rule(words, verb), false);
            case "run" -> new AutomationEdit.RunRule(rule(words, verb));
            case "delete" -> new AutomationEdit.DeleteRule(set.revision(), rule(words, verb));
            case "switch" -> new AutomationEdit.SetSwitch(switchNamed(word(words, 0, verb)),
                    onOff(word(words, 1, verb)));
            default -> throw new DevCommandException("expected list, add, enable, disable, run, delete or switch, got '"
                    + verb + "'");
        };
        if (edit == null) {
            return String.join("\n", inspect(ctx, ship));
        }
        Optional<StationFaultCode> refused = book.apply(ship, edit, actor, ctx.tick().tick());
        if (refused.isPresent()) {
            throw new DevCommandException("automation refused " + verb + ": " + refused.orElseThrow());
        }
        AutomationRuleSet after = book.of(ship);
        return String.format(Locale.ROOT,
                "automation %s applied to %s: revision %d, %d rule(s), switches changed %s", verb, ship,
                after.revision(), after.rules().size(), after.switches().changed());
    }

    static List<String> inspect(DevCommandContext ctx, ShipKey ship) {
        ShipAutomationBook book = ctx.automationBook()
                .orElseThrow(() -> new DevCommandException("ship automation is not composed on this server"));
        ShipAutomationRules rules = ctx.automationRules()
                .orElseThrow(() -> new DevCommandException("ship automation is not composed on this server"));
        List<String> lines = new ArrayList<>();
        AutomationRuleSet set = book.of(ship);
        lines.add(String.format(Locale.ROOT, "automation %s: revision %d, %d rule(s); %s", ship, set.revision(),
                set.rules().size(), rules.describe(ship)));
        StringBuilder switches = new StringBuilder("  switches:");
        for (AutomationSwitch which : AutomationSwitch.values()) {
            switches.append(' ').append(which.name().toLowerCase(Locale.ROOT)).append('=')
                    .append(set.switches().on(which) ? "on" : "off");
        }
        lines.add(switches.toString());
        book.lastEdit(ship).ifPresent(edit -> lines.add("  last edit: " + edit));
        ctx.automationViews().ifPresent(views -> {
            AutomationConsoleView view = views.apply(ship);
            for (AutomationConsoleView.SystemRow system : view.systems()) {
                lines.add(String.format(Locale.ROOT, "  system %s [%s] %s: %s", system.name(), system.lamp(),
                        system.state(), system.detail()));
            }
        });
        for (ShipAutomationRules.RuleStatus status : rules.status(ship)) {
            AutomationRule rule = set.rule(status.id()).orElseThrow();
            lines.add(String.format(Locale.ROOT, "  rule %d '%s'%s %s: %s (fired %d time(s)%s)", rule.id(),
                    rule.name(), rule.group().isEmpty() ? "" : " [" + rule.group() + "]", status.state(),
                    status.reason(), status.firings(), status.lastFiredTick() == Long.MIN_VALUE ? ""
                            : ", last at tick " + status.lastFiredTick()));
            lines.add("    " + rule.describe());
        }
        for (String line : rules.journal(ship)) {
            lines.add("  journal " + line);
        }
        return lines;
    }

    private static String word(String[] words, int index, String verb) {
        if (index >= words.length) {
            throw new DevCommandException("automation " + verb + " needs more arguments");
        }
        return words[index];
    }

    private static int rule(String[] words, String verb) {
        try {
            return Integer.parseInt(word(words, 0, verb));
        } catch (NumberFormatException malformed) {
            throw new DevCommandException("expected a rule number, got '" + words[0] + "'");
        }
    }

    private static AutomationSwitch switchNamed(String name) {
        try {
            return AutomationSwitch.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DevCommandException("expected return_fire, course_keeper, custom_rules, warp_follow_pursuit or"
                    + " warp_follow_engage, got '" + name + "'");
        }
    }

    private static boolean onOff(String word) {
        return switch (word.toLowerCase(Locale.ROOT)) {
            case "on" -> true;
            case "off" -> false;
            default -> throw new DevCommandException("expected on or off, got '" + word + "'");
        };
    }
}
