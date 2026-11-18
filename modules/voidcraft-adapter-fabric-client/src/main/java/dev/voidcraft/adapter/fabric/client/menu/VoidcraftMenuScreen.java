package dev.voidcraft.adapter.fabric.client.menu;

import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDropdown;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.client.menu.MenuSection;
import dev.voidcraft.client.menu.VoidcraftMenuLayout;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * The Voidcraft menu (Issue #526), opened by the <b>Voidcraft</b> key on the title screen and the pause menu: Lumen's
 * setup (its General, AI, Cloud AI, Local AI and Voice pages), the client's accessibility switches, Voidcraft's
 * controls, and where everything is kept. It works before any world is joined, and every change is saved as it is
 * made, on this machine only.
 *
 * <p>One opaque holographic panel: the navigation down the left, the page in a scrolling column beside it. The page is
 * built by its {@link MenuPage} into a {@link MenuForm} and drawn here, clipped to the column; its controls move with
 * the scroll, take clicks only inside the column, and scroll into view when the keyboard reaches them, so Tab, Enter
 * and Escape reach everything. Every line of text is fitted or wrapped to its width ({@link UiText}).
 */
public final class VoidcraftMenuScreen extends Screen implements AuditedScreen {

    private static MenuSection lastSection = MenuSection.LUMEN_GENERAL;

    private final @Nullable Screen parent;
    private final Map<MenuSection, MenuPage> pages = new EnumMap<>(MenuSection.class);
    private final CrewInvitationsPage invitations;
    private final List<MenuForm.Placed> content = new ArrayList<>();
    private final List<HoloButton> navigation = new ArrayList<>();
    private final List<HoloDropdown> dropdowns = new ArrayList<>();
    private MenuSection section;
    private VoidcraftMenuLayout layout;
    private MenuForm form;
    private UiText text;
    private int scroll;
    private int navScroll;
    private Component message = Component.empty();
    private int messageArgb = MenuForm.NOTE;
    private long messageAt;

    /**
     * @param parent where Done goes back to
     */
    public VoidcraftMenuScreen(@Nullable Screen parent) {
        this(parent, lastSection);
    }

    /**
     * @param parent where Done goes back to
     * @param section the page to open on
     */
    public VoidcraftMenuScreen(@Nullable Screen parent, MenuSection section) {
        super(Component.translatable("screen.voidcraft.menu.title"));
        this.parent = parent;
        this.section = section;
        pages.put(MenuSection.LUMEN_GENERAL, new LumenGeneralPage(this));
        pages.put(MenuSection.LUMEN_AI, new LumenAiPage(this));
        pages.put(MenuSection.LUMEN_CLOUD, new LumenCloudPage(this));
        pages.put(MenuSection.LUMEN_LOCAL, new LumenLocalPage(this));
        pages.put(MenuSection.LUMEN_VOICE, new LumenVoicePage(this));
        pages.put(MenuSection.ACCESSIBILITY, new AccessibilityPage());
        pages.put(MenuSection.GRAPHICS, new GraphicsPage(this));
        pages.put(MenuSection.TRANSPORTER, new TransporterPage());
        pages.put(MenuSection.CONTROLS, new ControlsPage(this));
        invitations = new CrewInvitationsPage(this);
        pages.put(MenuSection.CREW, invitations);
        pages.put(MenuSection.ABOUT, new AboutPage(this));
    }

    /** @return whether this client is in a world */
    boolean inWorld() {
        return minecraft != null && minecraft.level != null;
    }

    /** Opens the crew invitations page. */
    public void openCrewInvitations() {
        show(MenuSection.CREW);
    }

    /**
     * Accepts the first invitation on the crew page. The page's Accept key uses the same call.
     */
    public void acceptFirstInvitation() {
        if (section == MenuSection.CREW) {
            invitations.acceptFirst();
        }
    }

    /** @return the page showing */
    public MenuSection section() {
        return section;
    }

    /**
     * Shows another page.
     *
     * @param next the page
     */
    public void show(MenuSection next) {
        settle();
        section = next;
        lastSection = next;
        scroll = 0;
        rebuildWidgets();
    }

    /** Builds the page again, keeping what was typed, the scroll and which control had the keyboard. */
    void rebuild() {
        settle();
        int focused = focusedIndex();
        rebuildWidgets();
        if (focused >= 0 && focused < content.size()) {
            setFocused(content.get(focused).widget());
        }
    }

    /**
     * Before the page's controls are thrown away: a slider still being moved hands on its position, and the page keeps
     * what was typed into its fields.
     */
    private void settle() {
        for (MenuForm.Placed placed : content) {
            if (placed.widget() instanceof HoloSlider slider) {
                slider.commit();
            }
        }
        page().keep();
    }

    /** A resize (F11, the window dragged, the GUI scale changed) builds the page again as {@link #rebuild} does. */
    @Override
    protected void repositionElements() {
        rebuild();
    }

    /**
     * Says something in the footer: what a key press did.
     *
     * @param said the words
     * @param argb their colour
     */
    void say(Component said, int argb) {
        message = said;
        messageArgb = argb;
        messageAt = Util.getMillis();
    }

    private MenuPage page() {
        return pages.get(section);
    }

    private int focusedIndex() {
        GuiEventListener focused = getFocused();
        for (int index = 0; index < content.size(); index++) {
            if (content.get(index).widget() == focused) {
                return index;
            }
        }
        return -1;
    }

    @Override
    protected void init() {
        layout = VoidcraftMenuLayout.of(Math.max(VoidcraftMenuLayout.MIN_WIDTH, width),
                Math.max(VoidcraftMenuLayout.MIN_HEIGHT, height));
        text = new UiText(font);
        content.clear();
        dropdowns.clear();
        navigation.clear();
        navScroll = Math.max(0, Math.min(navScroll, layout.navMaxScroll()));
        List<Box> keys = layout.navKeys();
        MenuSection[] sections = MenuSection.values();
        for (int index = 0; index < sections.length; index++) {
            MenuSection each = sections[index];
            Box key = keys.get(index);
            HoloButton navButton = HoloButton.holo(Component.translatable(each.key()), button -> show(each))
                    .bounds(key.x(), key.y() - navScroll, key.width(), key.height()).build().selected(each == section);
            addWidget(navButton);
            navigation.add(navButton);
        }
        revealNav(section.ordinal());
        form = new MenuForm(font, layout);
        page().build(form);
        for (MenuForm.Placed placed : form.widgets()) {
            addWidget(placed.widget());
            content.add(placed);
            if (placed.widget() instanceof HoloDropdown dropdown) {
                dropdowns.add(dropdown);
            }
        }
        Box done = layout.done();
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.done"), button -> onClose())
                .bounds(done.x(), done.y(), done.width(), done.height()).build());
        scroll = Math.max(0, Math.min(scroll, layout.maxScroll(form.height())));
        placeContent();
    }

    private void revealNav(int index) {
        Box key = layout.navKeys().get(index);
        if (key.y() - navScroll < layout.nav().y()) {
            navScroll = key.y() - layout.nav().y();
        } else if (key.bottom() - navScroll > layout.nav().bottom()) {
            navScroll = key.bottom() - layout.nav().bottom();
        }
        scrollNav(0);
    }

    private void scrollNav(int pixels) {
        navScroll = Math.max(0, Math.min(layout.navMaxScroll(), navScroll + pixels));
        List<Box> keys = layout.navKeys();
        for (int index = 0; index < navigation.size(); index++) {
            navigation.get(index).setY(keys.get(index).y() - navScroll);
        }
    }

    private void placeContent() {
        for (MenuForm.Placed placed : content) {
            placed.widget().setY(layout.content().y() + placed.y() - scroll);
        }
    }

    private void scrollBy(int pixels) {
        int next = Math.max(0, Math.min(scroll + pixels, layout.maxScroll(form.height())));
        if (next != scroll) {
            scroll = next;
            dropdowns.forEach(HoloDropdown::close);
            placeContent();
        }
    }

    @Override
    public void tick() {
        page().tick();
        for (MenuForm.Placed placed : content) {
            if (placed.widget() instanceof EditBox box) {
                box.tick();
            }
        }
    }

    @Override
    public void setFocused(@Nullable GuiEventListener listener) {
        GuiEventListener before = getFocused();
        super.setFocused(listener);
        if (before != listener && before instanceof HoloSlider slider) {
            // Another control took the keyboard: a slider moved by its arrow keys is let go of.
            slider.commit();
        }
        int navIndex = navigation.indexOf(listener);
        if (navIndex >= 0 && layout != null) {
            revealNav(navIndex);
        }
        for (MenuForm.Placed placed : content) {
            if (placed.widget() == listener) {
                int top = placed.y() - scroll;
                int bottom = top + placed.widget().getHeight();
                if (top < 0) {
                    scrollBy(top - 4);
                } else if (bottom > layout.content().height()) {
                    scrollBy(bottom - layout.content().height() + 4);
                }
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        text.clear();
        Box panel = layout.panel();
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                HoloChrome.argb(0xFF, HoloChrome.CYAN), true);
        header(graphics);
        graphics.enableScissor(layout.nav().x(), layout.nav().y(), layout.nav().right(), layout.nav().bottom());
        List<Box> headings = layout.navHeadings();
        for (int index = 0; index < headings.size(); index++) {
            Box heading = headings.get(index);
            int y = heading.y() + 1 - navScroll;
            if (y >= layout.nav().y() && y + font.lineHeight <= layout.nav().bottom()) {
                text.draw(graphics, Component.translatable(MenuSection.Group.values()[index].key()).getString()
                        .toUpperCase(Locale.ROOT), heading.x() + 2, y, heading.width() - 2, 0xFF7FB8CC);
            }
        }
        boolean inNav = layout.nav().contains(mouseX, mouseY);
        for (HoloButton button : navigation) {
            button.render(graphics, inNav ? mouseX : -1, inNav ? mouseY : -1, partialTick);
        }
        graphics.disableScissor();
        graphics.fill(layout.nav().right() + 5, layout.nav().y(), layout.nav().right() + 6, layout.nav().bottom(),
                HoloChrome.argb(0x50, HoloChrome.CYAN));
        super.render(graphics, mouseX, mouseY, partialTick);
        page(graphics, mouseX, mouseY, partialTick);
        footer(graphics);
        for (HoloDropdown dropdown : dropdowns) {
            dropdown.renderList(graphics, mouseX, mouseY, height);
        }
        Optional<String> cut = text.cutUnder(mouseX, mouseY);
        if (cut.isPresent() && dropdowns.stream().noneMatch(HoloDropdown::isOpen)) {
            setTooltipForNextRenderPass(font.split(Component.literal(cut.get()), 260));
        }
    }

    private void header(GuiGraphics graphics) {
        Box header = layout.header();
        UiText.Run title = text.glow(graphics, getTitle().getString().toUpperCase(Locale.ROOT), header.x(),
                header.y() + 6, header.width() / 2, HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, 0.3)));
        String where = section.group().map(group -> Component.translatable(group.key()).getString() + "  ›  ")
                .orElse("") + Component.translatable(section.key()).getString();
        int x = header.x() + title.width() + 10;
        text.draw(graphics, "›  " + where, x, header.y() + 6, header.right() - x, 0xFF9FC6D6);
    }

    private void page(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Box column = layout.content();
        int offset = column.y() - scroll;
        boolean inside = column.contains(mouseX, mouseY) && dropdowns.stream().noneMatch(HoloDropdown::isOpen);
        int pointerX = inside ? mouseX : -1;
        int pointerY = inside ? mouseY : -1;
        graphics.enableScissor(column.x() - 4, column.y(), column.right() + 4, column.bottom());
        for (MenuForm.Element element : form.elements()) {
            if (element instanceof MenuForm.Card card) {
                int top = offset + card.top();
                if (top < column.bottom() && top + card.bottom() - card.top() > column.y()) {
                    HoloChrome.card(graphics, font, card.x(), top, card.width(), card.bottom() - card.top(),
                            card.label(), card.accent());
                    if (top - 4 >= column.y() && top + 6 <= column.bottom()) {
                        String label = card.label().getString();
                        text.record(UiText.fit(font, label, card.width() - 14), label, card.x() + 9, top - 3,
                                card.width() - 14);
                    }
                }
            }
        }
        for (MenuForm.Element element : form.elements()) {
            drawElement(graphics, element, offset, column);
        }
        for (MenuForm.Placed placed : content) {
            AbstractWidget widget = placed.widget();
            if (widget.getY() < column.bottom() && widget.getY() + widget.getHeight() > column.y()) {
                widget.render(graphics, pointerX, pointerY, partialTick);
            }
        }
        graphics.disableScissor();
        int max = layout.maxScroll(form.height());
        Box bar = layout.scrollbar();
        if (max > 0) {
            int thumb = Math.max(12, bar.height() * bar.height() / form.height());
            int y = bar.y() + (bar.height() - thumb) * scroll / max;
            graphics.fill(bar.x(), bar.y(), bar.right(), bar.bottom(), HoloChrome.argb(0x30, HoloChrome.CYAN));
            graphics.fill(bar.x(), y, bar.right(), y + thumb, HoloChrome.argb(0xD0, HoloChrome.CYAN));
        }
    }

    private void drawElement(GuiGraphics graphics, MenuForm.Element element, int offset, Box column) {
        if (element instanceof MenuForm.Line line) {
            int y = offset + line.y();
            if (y + font.lineHeight <= column.y() || y >= column.bottom()) {
                return;
            }
            boolean whole = y >= column.y() && y + font.lineHeight <= column.bottom();
            if (!whole) {
                graphics.drawString(font, UiText.fit(font, line.text(), line.maxWidth()), line.x(), y, line.argb(),
                        false);
            } else if (line.glow()) {
                text.glow(graphics, line.text(), line.x(), y, line.maxWidth(), line.argb());
            } else {
                text.draw(graphics, line.text(), line.x(), y, line.maxWidth(), line.argb());
            }
        } else if (element instanceof MenuForm.Live live) {
            int y = offset + live.y();
            List<String> lines = UiText.wrap(font, live.text().get().getString(), live.maxWidth());
            int argb = live.argb().getAsInt();
            for (int index = 0; index < Math.min(live.lines(), lines.size()); index++) {
                int lineY = y + index * VoidcraftMenuLayout.LINE_HEIGHT;
                String shown = index == live.lines() - 1 && lines.size() > live.lines()
                        ? String.join(" ", lines.subList(index, lines.size())) : lines.get(index);
                if (lineY >= column.y() && lineY + font.lineHeight <= column.bottom()) {
                    text.draw(graphics, shown, live.x(), lineY, live.maxWidth(), argb);
                }
            }
        } else if (element instanceof MenuForm.Cap cap) {
            int y = offset + cap.y();
            if (y < column.y() || y + 12 > column.bottom()) {
                return;
            }
            String said = UiText.fit(font, cap.text().get().getString(), cap.maxWidth() - 10);
            int argb = cap.argb().getAsInt();
            int width = Math.max(18, font.width(said) + 10);
            graphics.fill(cap.x(), y, cap.x() + width, y + 12, HoloChrome.argb(0xC8, 0x041420));
            HoloChrome.outline(graphics, cap.x(), y, width, 12, 2, HoloChrome.argb(0xB0, argb & 0xFFFFFF));
            graphics.fill(cap.x() + 2, y + 10, cap.x() + width - 2, y + 11, HoloChrome.argb(0x60, argb & 0xFFFFFF));
            text.draw(graphics, said, cap.x() + (width - font.width(said)) / 2, y + 2, width - 4, argb);
        } else if (element instanceof MenuForm.Bar bar) {
            int y = offset + bar.y();
            if (y >= column.y() && y + 4 <= column.bottom()) {
                double fraction = Math.max(0.0, Math.min(1.0, bar.fraction().getAsDouble()));
                HoloChrome.bar(graphics, bar.x(), y, bar.width(), 4, (int) Math.round(bar.width() * fraction),
                        bar.argb().getAsInt());
            }
        } else if (element instanceof MenuForm.Rule rule) {
            int y = offset + rule.y();
            if (y >= column.y() && y < column.bottom()) {
                HoloChrome.rule(graphics, rule.x(), y, rule.width(), rule.accent());
            }
        }
    }

    private void footer(GuiGraphics graphics) {
        Box footer = layout.footer();
        int width = layout.done().x() - 8 - footer.x();
        if (!message.getString().isEmpty() && Util.getMillis() - messageAt < 12_000) {
            text.draw(graphics, message.getString(), footer.x(), footer.y() + 6, width, messageArgb);
        } else {
            String savedKey = section == MenuSection.GRAPHICS
                    && dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.saveFailed()
                    ? "screen.voidcraft.menu.graphics.save.failed"
                    : section == MenuSection.GRAPHICS
                            && dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.isSaving()
                            ? "screen.voidcraft.menu.graphics.save.pending" : "screen.voidcraft.menu.saved";
            text.draw(graphics, Component.translatable(savedKey).getString(), footer.x(),
                    footer.y() + 6, width, 0xFF6F8796);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        for (HoloDropdown dropdown : dropdowns) {
            if (dropdown.listClicked(mouseX, mouseY, height)) {
                return true;
            }
        }
        boolean inColumn = layout.content().contains(mouseX, mouseY);
        for (GuiEventListener child : children()) {
            boolean isContent = content.stream().anyMatch(placed -> placed.widget() == child);
            if ((isContent && !inColumn)
                    || (navigation.contains(child) && !layout.nav().contains(mouseX, mouseY))) {
                continue;
            }
            int contentIndex = -1;
            for (int index = 0; index < content.size(); index++) {
                if (content.get(index).widget() == child) {
                    contentIndex = index;
                    break;
                }
            }
            if (child.mouseClicked(mouseX, mouseY, button)) {
                if (children().contains(child)) {
                    setFocused(child);
                } else if (contentIndex >= 0 && contentIndex < content.size()) {
                    setFocused(content.get(contentIndex).widget());
                }
                if (button == 0) {
                    setDragging(true);
                }
                return true;
            }
        }
        if (getFocused() instanceof EditBox box && !box.isMouseOver(mouseX, mouseY)) {
            setFocused(null);
        }
        return false;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        // Vanilla tells only the control under the pointer: a slider dragged off its own track is let go of here.
        boolean handled = super.mouseReleased(mouseX, mouseY, button);
        if (getFocused() instanceof HoloSlider slider) {
            slider.commit();
        }
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (layout.nav().contains(mouseX, mouseY) && dropdowns.stream().noneMatch(HoloDropdown::isOpen)) {
            scrollNav((int) Math.round(-delta * 24));
            return true;
        }
        if (layout.content().contains(mouseX, mouseY) && dropdowns.stream().noneMatch(HoloDropdown::isOpen)) {
            scrollBy((int) Math.round(-delta * 24));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        for (HoloDropdown dropdown : dropdowns) {
            if (dropdown.isOpen() && keyCode == GLFW.GLFW_KEY_ESCAPE) {
                dropdown.close();
                return true;
            }
        }
        boolean typing = getFocused() instanceof EditBox;
        switch (keyCode) {
            case GLFW.GLFW_KEY_PAGE_UP -> {
                scrollBy(-layout.content().height() + 20);
                return true;
            }
            case GLFW.GLFW_KEY_PAGE_DOWN -> {
                scrollBy(layout.content().height() - 20);
                return true;
            }
            case GLFW.GLFW_KEY_HOME -> {
                if (!typing) {
                    scrollBy(-scroll);
                    return true;
                }
            }
            case GLFW.GLFW_KEY_END -> {
                if (!typing) {
                    scrollBy(form.height());
                    return true;
                }
            }
            default -> { }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    /**
     * Scrolls the page by a number of pixels, for the evidence harness's walk through every row.
     *
     * @param pixels how far, down when positive
     * @return whether the page moved
     */
    public boolean scrollPage(int pixels) {
        int before = scroll;
        scrollBy(pixels);
        return scroll != before;
    }

    @Override
    public void removed() {
        settle();
    }

    @Override
    public void onClose() {
        settle();
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    @Override
    public List<UiText.Run> drawnText() {
        return text == null ? List.of() : text.runs();
    }

    @Override
    public Box auditBounds() {
        return layout.panel();
    }

    /** @return the navigation viewport, for the evidence harness */
    public Box navigationColumn() { return layout.nav(); }

    /** @return the page's scrolling column, for the evidence harness */
    public Box column() {
        return layout.content();
    }
}
