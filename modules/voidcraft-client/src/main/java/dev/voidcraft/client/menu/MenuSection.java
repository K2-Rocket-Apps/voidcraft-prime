package dev.voidcraft.client.menu;

import java.util.Locale;
import java.util.Optional;

/**
 * The pages of the Voidcraft menu, in the order its navigation lists them. Lumen's five pages sit under one group
 * heading; the rest stand alone.
 */
public enum MenuSection {
    /** Lumen on or off, and how it speaks. */
    LUMEN_GENERAL(Group.LUMEN),
    /** Where Lumen's answers come from: the typed console, a local model, or a cloud provider. */
    LUMEN_AI(Group.LUMEN),
    /** The cloud provider, its model, the API key and the consent. */
    LUMEN_CLOUD(Group.LUMEN),
    /** This machine, the local model, its download and its runtime. */
    LUMEN_LOCAL(Group.LUMEN),
    /** Spoken replies, push-to-talk, the wake word and the speech runtime. */
    LUMEN_VOICE(Group.LUMEN),
    /** The client's accessibility switches. */
    ACCESSIBILITY(null),
    /** Client graphics quality. */
    GRAPHICS(null),
    /** How much of a transport is drawn (plan section 14.6). */
    TRANSPORTER(null),
    /** Voidcraft's key bindings. */
    CONTROLS(null),
    /** Crew invitations waiting for this player. */
    CREW(null),
    /** The mod's version, and where Lumen keeps its files. */
    ABOUT(null);

    /** A heading the navigation draws over the pages that belong to it. */
    public enum Group {
        /** Lumen, the ship computer. */
        LUMEN;

        /** @return its translation key */
        public String key() {
            return "screen.voidcraft.menu.group." + name().toLowerCase(Locale.ROOT);
        }
    }

    private final Group group;

    MenuSection(Group group) {
        this.group = group;
    }

    /** @return the group heading it is listed under, if any */
    public Optional<Group> group() {
        return Optional.ofNullable(group);
    }

    /** @return its translation key */
    public String key() {
        return "screen.voidcraft.menu.section." + name().toLowerCase(Locale.ROOT);
    }

    /** @return how many group headings the navigation draws */
    public static int groupHeadings() {
        int count = 0;
        Group last = null;
        for (MenuSection section : values()) {
            if (section.group != null && section.group != last) {
                count++;
            }
            last = section.group;
        }
        return count;
    }
}
