package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.client.profile.ProfileDisplay;
import dev.voidcraft.contract.profile.ProfilePage;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.WorkDetail;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** All interactivity lives here. The gameplay HUD never captures keyboard or mouse input. */
final class ProfileScreen extends Screen {
    private final ProfileHud owner;
    private final boolean edit;
    private ProfileDisplay preview;
    private WorkDetail displayed;
    private boolean dragging, failed, restoreOff;
    private int dx, dy, start;

    ProfileScreen(ProfileHud owner, boolean edit) {
        super(tr(edit ? "edit" : "details"));
        this.owner = owner;
        this.edit = edit;
        preview = owner.settings;
        restoreOff = edit && owner.request.view() == ProfilePage.OFF;
        if (restoreOff) {
            owner.select(ProfileRequest.of(ProfilePage.SUMMARY));
        }
    }

    @Override
    public void removed() {
        if (restoreOff) {
            owner.select(ProfileRequest.of(ProfilePage.OFF));
        }
    }

    private static Component tr(String key) {
        return Component.translatable("voidcraft.tps." + key);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void action(int index, int count, int y, String key, String suffix, Runnable run) {
        int unit = Math.min(width - 4, 570) / count;
        int x = (width - unit * count) / 2 + unit * index;
        var message = tr(key).copy().append(suffix);
        var button = Button.builder(message, ignored -> run.run()).bounds(x, y, unit - 1, 17).build();
        button.setTooltip(Tooltip.create(message));
        addRenderableWidget(button);
    }

    private void update(ProfileDisplay next) {
        preview = next;
        rebuildWidgets();
    }

    private void select(ProfilePage page, int id, int number) {
        start = 0;
        owner.select(new ProfileRequest(page, id, number));
        rebuildWidgets();
    }

    @Override
    protected void init() {
        if (edit) {
            editor();
        } else {
            dashboard();
        }
    }

    private void editor() {
        var box = preview.layout(width, height, owner.availableRows());
        int y = box.y() + box.height() / 2 < height / 2 ? height - 38 : 2;
        int anchor = (preview.x() > .5 ? 1 : 0) + (preview.y() > .5 ? 2 : 0);
        action(0, 4, y, "scale", " " + Math.round(100 * preview.scale()) + "%",
                () -> update(preview.nextScale()));
        action(1, 4, y, "alpha", " " + preview.alpha(),
                () -> update(preview.nextAlpha()));
        action(2, 4, y, "rows", " " + preview.rows(),
                () -> update(preview.rows(preview.rows() % 12 + 1)));
        action(3, 4, y, "span", " " + preview.span() + "s",
                () -> update(preview.span(preview.span() == 10 ? 60 : preview.span() == 60 ? 300 : 10)));
        action(0, 5, y + 18, "anchor", "", () -> update(preview.anchor((anchor + 1) % 4)));
        action(1, 5, y + 18, preview.compact() ? "graph" : "compact", "",
                () -> update(preview.compact(!preview.compact())));
        action(2, 5, y + 18, "reset", "", () -> update(ProfileDisplay.DEFAULT));
        action(3, 5, y + 18, "cancel", "", this::onClose);
        action(4, 5, y + 18, "apply", "", () -> {
            if (owner.save(preview)) {
                restoreOff = false;
                onClose();
            } else {
                failed = true;
            }
        });
    }

    WorkDetail detail() {
        var sample = owner.history.latest();
        return sample == null ? null : sample.detail().orElse(null);
    }

    private void dashboard() {
        var views = new ProfilePage[] {ProfilePage.SUMMARY, ProfilePage.SYSTEMS, ProfilePage.SHIPS, ProfilePage.PHASES};
        for (int i = 0; i < views.length; i++) {
            ProfilePage page = views[i];
            action(i, 5, 2, page.name().toLowerCase(java.util.Locale.ROOT), "", () -> select(page, 0, 0));
        }
        action(4, 5, 2, "edit", "", () -> minecraft.setScreen(new ProfileScreen(owner, true)));
        displayed = detail();
        int count = Math.max(1, (height - 172) / 15);
        if (displayed != null) {
            if (start >= displayed.rows().size()) {
                start = 0;
            }
            for (int i = 0; i < count && i + start < displayed.rows().size(); i++) {
                var row = displayed.rows().get(i + start);
                var d = displayed;
                var button = Button.builder(Component.literal(ProfileChart.row(d, row)), b -> inspect(d, row))
                        .bounds(6, 151 + i * 15, width - 12, 14).build();
                button.setTooltip(Tooltip.create(Component.literal(ProfileChart.explain(d, row))));
                addRenderableWidget(button);
            }
        }
        int y = height - 19;
        action(0, 4, y, "previous", "", () -> turn(-1, count));
        action(1, 4, y, "next", "", () -> turn(1, count));
        action(2, 4, y, "freeze", "", () -> {
            owner.history.freeze();
            rebuildWidgets();
        });
        action(3, 4, y, "done", "", this::onClose);
    }

    private void turn(int direction, int count) {
        if (displayed == null) {
            return;
        }
        int next = start + count * direction;
        if (next >= 0 && next < displayed.rows().size()) {
            start = next;
            rebuildWidgets();
            return;
        }
        int page = displayed.page() + direction;
        if (page >= 0 && page < displayed.pages()) {
            select(displayed.view(), displayed.selector(), page);
        }
    }

    private void inspect(WorkDetail d, WorkDetail.Row row) {
        switch (d.view()) {
            case SHIPS, SYSTEM -> select(ProfilePage.SHIP, row.id(), 0);
            case SYSTEMS, SHIP -> select(ProfilePage.SYSTEM, row.id(), 0);
            default -> { }
        }
    }

    @Override
    public void tick() {
        if (!edit && displayed != detail()) {
            rebuildWidgets();
        }
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float delta) {
        g.fill(0, 0, width, height, edit ? 0x4008111c : 0xf507141e);
        if (edit) {
            ProfileChart.hud(g, owner, preview);
            if (dragging) {
                return;
            }
            int y = preview.layout(width, height, owner.availableRows()).y() > 45 ? 40 : height - 48;
            g.drawCenteredString(font, tr(failed ? "failed" : "hint"), width / 2, y, 0xffffff);
        } else {
            g.pose().pushPose();
            g.pose().translate(0, 18, 0);
            ProfileChart.summary(g, owner, preview.compact(false), width);
            g.pose().popPose();
            if (displayed != null) {
                String paging = (displayed.page() + 1) + "/" + displayed.pages() + "  ";
                g.drawString(font, paging + tr("header").getString(), 6, 141, 0xb6e7ee);
            } else {
                g.drawCenteredString(font, tr("help"), width / 2, 145, 0xb6e7ee);
            }
        }
        super.render(g, mx, my, delta);
    }

    @Override
    public boolean mouseClicked(double x, double y, int key) {
        if (super.mouseClicked(x, y, key)) {
            return true;
        }
        var b = preview.layout(width, height, owner.availableRows());
        if (edit && key == 0 && x >= b.x() && x < b.x() + b.width() && y >= b.y() && y < b.y() + b.height()) {
            dragging = true;
            dx = (int) x - b.x();
            dy = (int) y - b.y();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double moveX, double moveY) {
        if (dragging) {
            preview = preview.move((int) x - dx, (int) y - dy, width, height, owner.availableRows());
            return true;
        }
        return super.mouseDragged(x, y, button, moveX, moveY);
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (dragging) {
            dragging = false;
            rebuildWidgets();
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (edit && key >= GLFW.GLFW_KEY_RIGHT && key <= GLFW.GLFW_KEY_UP) {
            int across = key == GLFW.GLFW_KEY_RIGHT ? 1 : key == GLFW.GLFW_KEY_LEFT ? -1 : 0;
            int down = key == GLFW.GLFW_KEY_DOWN ? 1 : key == GLFW.GLFW_KEY_UP ? -1 : 0;
            update(preview.nudge(across, down, width, height, owner.availableRows()));
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
