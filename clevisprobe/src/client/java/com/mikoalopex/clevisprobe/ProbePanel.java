package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.ToolPage.BATCH;
import static com.mikoalopex.clevisprobe.ToolPage.CONNECT;
import static com.mikoalopex.clevisprobe.ToolPage.DISPLAY;
import static com.mikoalopex.clevisprobe.ToolPage.LIST;
import static com.mikoalopex.clevisprobe.ToolPage.RECORD;
import static com.mikoalopex.clevisprobe.ToolPage.ROPE;
import static com.mikoalopex.clevisprobe.ToolPage.SNAP;
import static com.mikoalopex.clevisprobe.ToolPage.TRACK;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointActions;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import org.lwjgl.glfw.GLFW;

import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Hosts the wand navigation tree, active editor and selection feedback. */
final class ProbePanel extends Screen {
    private ProbeLink.View view;
    private ToolPage page;
    private ToolPage.Group expanded;
    private int left, top, navHeight;
    private float scale;
    private final JointTree inspector = new JointTree(this);
    private final ConstraintList slots = new ConstraintList();
    private final BatchControls batch = new BatchControls(this);
    private final NavigationTree navigation = new NavigationTree(this);
    private final DropdownMenu dropdownMenu = new DropdownMenu(this);
    private final DisplayPage display = new DisplayPage(this);
    private final PathPage paths = new PathPage(this);
    private String note = "";

    interface Sheet {
        void build();

        void draw(GuiGraphics graphics);

        default int extraHeight() {
            return 0;
        }

        default String hint() {
            return Text.get("sableclevistest.probe_panel.follow_the_prompts_after_setup");
        }
    }

    private Sheet placement;
    private AngleEditor angles;

    void angles(JointActions current, Joint.Axis preferred, Consumer<AngleChange> apply) {
        var live = page == RECORD ? inspector.joint() : null;
        angles =
                new AngleEditor(
                        this, current, preferred, live, live != null && live.path() != null, apply);
        refreshEditor();
    }

    void closeAngles() {
        angles = null;
        refreshEditor();
    }

    AngleEditor angleEditor() {
        return expanded != null && !dropdownMenu.isOpen() ? angles : null;
    }

    ProbePanel(ProbeLink.View view, int requested) {
        super(Component.literal(Text.get("sableclevistest.probe_panel.constraint_tools")));
        this.view = view;
        inspector.bind(view, requested);
        choose(ToolPage.open(requested, view));
    }

    private void choose(ToolPage target) {
        angles = null;
        requestedSlot = 0;
        expanded = target.group;
        page = target;
        dropdownMenu.close();
        note = "";
        placement =
                switch (target) {
                    case CONNECT -> new ConnectionMenu(this, Bench.Mode.CUSTOM);
                    case ROPE -> new ConnectionMenu(this, Bench.Mode.ROPE);
                    case SPRING -> new SpringMenu(this);
                    case SNAP -> new PickingMenu(this, view.snap());
                    default -> null;
                };
    }

    private void go(ToolPage target) {
        if (page == RECORD && target != page && !inspector.leave()) {
            expanded = page.group;
            rebuildWidgets();
            return;
        }
        choose(target);
        rebuildWidgets();
    }

    void done() {
        if (page == TRACK) go(page);
        else {
            expanded = null;
            refreshEditor();
        }
    }

    void dropdown(String title, String[] choices, IntConsumer choose) {
        dropdownMenu.open(title, choices, choose);
        refreshEditor();
    }

    void placement(String command, String title) {
        placement = new PlacementMenu(this, command, title);
        refreshEditor();
    }

    void pickingButtons(int y, Runnable start) {
        button(8, y, 92, Text.get("sableclevistest.connection_menu.collapse"), true, this::done);
        button(104, y, 192, Text.get("sableclevistest.connection_menu.start_picking"), true, start);
    }

    void place(String command) {
        if (FrameChange.usesTextPacket(command))
            PacketDistributor.sendToServer(new LayerMessage(0, command));
        else send(command);
        choose(LIST);
        onClose();
    }

    private int requestedSlot;

    void selectRow(int number) {
        if (slot() == number) go(RECORD);
        else {
            requestedSlot = number;
            send("select " + number);
        }
    }

    void results(String action) {
        send("area " + action);
        go(LIST);
    }

    int slot() {
        return view.slot();
    }

    boolean sameSlot(ProbeLink.View next) {
        return next.slot() == view.slot() && next.dimension().equals(view.dimension());
    }

    void resume(ProbeLink.View next, int requested) {
        boolean changed = view.revision() != next.revision();
        boolean discarded = changed && inspector.modified();
        if (view.area().token() != next.area().token()) note = "";
        view = next;
        inspector.bind(next, requested);
        if (requested != 9) choose(ToolPage.open(requested, next));
        else if (!page.available(view)) choose(LIST);
        else if (changed) choose(page);
        if (discarded)
            note = Text.get("sableclevistest.probe_panel.constraint_changed_the_old_draft_is");
    }

    @Override
    public void onClose() {
        if (angles != null) angles.release(true);
        inspector.cancelDelete();
        ProbeClient.remember(this);
        super.onClose();
    }

    private boolean inspecting() {
        return page == RECORD
                && expanded != null
                && placement == null
                && angles == null
                && !dropdownMenu.isOpen();
    }

    boolean flexible() {
        return inspecting() && inspector.flexible();
    }

    boolean collisionInfo() {
        return inspecting() && inspector.collisionInfo();
    }

    boolean loading() {
        return inspecting() && inspector.loading();
    }

    void measured(ProbeLink.LoadView load) {
        if (loading() && view.revision() == load.revision()) inspector.measured(load);
    }

    void change(DraftMessage.Switch step) {
        inspector.change(step);
    }

    void capture(DraftMessage.Capture mode) {
        inspector.capture(mode);
    }

    void pickedSegment(int i) {
        inspector.pickedSegment(i);
    }

    Joint preview(Joint original) {
        return page == RECORD && expanded != null && view.current() != null
                ? inspector.joint()
                : original;
    }

    RouteEditor route() {
        return expanded != null && page == RECORD ? inspector.route() : null;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    void update(ProbeLink.View next, String message) {
        boolean previewChanged = view.area().token() != next.area().token();
        if (!view.equals(next)) {
            boolean changed = view.slot() != next.slot() || view.revision() != next.revision();
            boolean picked = page == LIST && next.current() != null && next.slot() == requestedSlot;
            if (picked || changed) requestedSlot = 0;
            if (previewChanged) note = "";
            if (changed && inspector.modified() && message.isBlank())
                note = Text.get("sableclevistest.probe_panel.constraint_changed_the_old_draft_is");
            view = next;
            inspector.bind(next, 0);
            if (picked) choose(RECORD);
            else if (!page.available(view)) choose(LIST);
            else if (changed && page.group == ToolPage.Group.EDIT) {
                angles = null;
                placement = null;
                dropdownMenu.close();
            }
            rebuildWidgets();
        }
        // The action and counts already have a dedicated row in the confirmation sheet.
        if (!message.isBlank() && (!previewChanged || next.area().token() == 0)) note = message;
    }

    void toggleGroup(ToolPage.Group group) {
        if (expanded == group) collapseBranch();
        else if (group == page.group) {
            expanded = group;
            rebuildWidgets();
        } else {
            for (var first : ToolPage.values()) {
                if (first.group == group && first.available(view)) {
                    go(first);
                    break;
                }
            }
        }
    }

    void openPage(ToolPage target) {
        if (target != page || placement != null || angles != null || dropdownMenu.isOpen())
            go(target);
    }

    boolean pageAvailable(ToolPage target) {
        return target.available(view);
    }

    private void collapseBranch() {
        inspector.cancelDelete();
        expanded = null;
        dropdownMenu.close();
        rebuildWidgets();
    }

    private int inset, indent, panelWidth, panelHeight;

    void form(int y) {
        inset = y == 0 ? 0 : y - 55;
        indent = y == 0 ? 0 : 26;
    }

    @Override
    protected void init() {
        form(0);
        var sheet = angles != null ? angles : placement;
        updateLayout(sheet);
        navigation.build(left, top, page, expanded);
        navHeight = navigation.height();
        if (expanded == null) return;
        button(panelWidth - 30, 6, 22, "−", true, this::collapseBranch);
        if (!inspecting()) indent = 12;
        if (dropdownMenu.isOpen()) {
            dropdownMenu.build();
            return;
        }
        if (sheet != null) {
            sheet.build();
            return;
        }
        buildPage();
    }

    private void updateLayout(Sheet sheet) {
        int extra =
                expanded == null || dropdownMenu.isOpen()
                        ? 0
                        : sheet != null
                                ? sheet.extraHeight()
                                : page == BATCH ? batch.extraHeight() : 0;
        boolean tree = inspecting();
        scale = Math.min(1f, Math.min(width / 680f, height / (tree ? 380f : 240f + extra)));
        if (angles != null && !dropdownMenu.isOpen() && expanded != null)
            extra += angles.resize(Math.round(height / scale) - 8);
        panelWidth = tree ? 356 : 328;
        panelHeight = tree ? Math.round(height / scale) - 8 : 224 + extra;
        left = Math.round(width / scale) - panelWidth - 4;
        top = 4;
    }

    private void buildPage() {
        switch (page) {
            case RECORD -> inspector.build(panelHeight);
            case LIST -> slots.build(this, view);
            case DISPLAY -> display.build();
            case TRACK -> paths.build();
            case BATCH -> batch.build(view.area(), admin());
        }
    }

    private boolean admin() {
        return minecraft.player != null && minecraft.player.hasPermissions(2);
    }

    void chat(String command) {
        onClose();
        minecraft.player.connection.sendCommand("clevis " + command);
    }

    void feedback(String message) {
        note = message;
    }

    void refreshEditor() {
        note = "";
        rebuildWidgets();
    }

    void rebuild() {
        rebuildWidgets();
    }

    EditBox input(
            int x,
            int y,
            int w,
            String label,
            String value,
            boolean enabled,
            Consumer<String> change) {
        var box =
                new EditBox(
                        font, left + indent + x, top + y + inset, w, 17, Component.literal(label));
        box.setMaxLength(DecimalField.MAX_LENGTH);
        box.setFilter(DecimalField::accepts);
        box.setValue(value);
        box.setEditable(enabled);
        box.active = enabled;
        box.setTextColorUneditable(0x808080);
        box.setResponder(
                text -> {
                    note = "";
                    change.accept(text);
                });
        return addRenderableWidget(box);
    }

    void branch(int x, int y, int w, String title, boolean open, Runnable click) {
        if (x >= -2 && indent != 0) {
            w += x + 6;
            x = -6;
        }
        tree(x, y, w, TreeGuides.ROOT, title, false, open, click, click);
    }

    void tree(
            int x,
            int y,
            int w,
            TreeGuides guides,
            String title,
            boolean selected,
            boolean open,
            Runnable expand,
            Runnable click) {
        addRenderableWidget(
                new TreeRow(
                        left + indent + x,
                        top + inset + y,
                        w,
                        guides,
                        title,
                        selected,
                        open,
                        expand,
                        click));
    }

    void button(int x, int y, int w, String text, boolean active, Runnable action) {
        String title =
                font.width(text) > w - 4
                        ? font.plainSubstrByWidth(text, Math.max(1, w - 10)) + "…"
                        : text;
        var widget =
                Button.builder(Component.literal(title), b -> action.run())
                        .bounds(left + indent + x, top + y + inset, w, 19)
                        .build();
        widget.active = active;
        if (!title.equals(text)) widget.setTooltip(Tooltip.create(Component.literal(text)));
        addRenderableWidget(widget);
    }

    void send(String command) {
        if (minecraft.player != null)
            minecraft.player.connection.sendCommand("clevis quick " + command);
    }

    void contacts(ProbeLink.View view, Joint j) {
        var entry = view.current();
        if (!entry.temporary() && j.rope() == null) {
            if (entry.managed()) {
                var area = view.area();
                if (area.previewTarget() == AreaSession.Target.SINGLE && area.token() != 0) {
                    button(
                            8,
                            108,
                            142,
                            Text.get("sableclevistest.probe_panel.cancel"),
                            true,
                            () -> send("area discard"));
                    button(
                            154,
                            108,
                            142,
                            Text.get("sableclevistest.probe_panel.confirm_removal"),
                            admin(),
                            () -> send("area confirm " + area.token()));
                } else
                    button(
                            8,
                            82,
                            288,
                            Text.get(
                                    "sableclevistest.probe_panel.remove_all_independent_collision_disables_for"),
                            admin(),
                            () -> send("area release " + slot()));
            } else
                button(
                        8,
                        82,
                        288,
                        j.contacts()
                                ? Text.get(
                                        "sableclevistest.probe_panel.collision_allowed_click_to_disable")
                                : Text.get(
                                        "sableclevistest.probe_panel.collision_disabled_click_to_remove"),
                        true,
                        () -> change(DraftMessage.Switch.CONTACTS));
        }
    }

    void drawContacts(ProbeLink.View view, GuiGraphics g) {
        var entry = view.current();
        if (entry.managed() && view.area().previewTarget() == AreaSession.Target.SINGLE)
            caption(g, view.area().preview(), 10, 87, 0xFFFFDD77);
        caption(
                g,
                entry.joint().rope() != null
                        ? Text.get("sableclevistest.probe_panel.rope_collision_is_managed_by_sable")
                        : entry.exclusions().isBlank()
                                ? Text.get(
                                        "sableclevistest.probe_panel.reading_collision_settings_for_both_ends")
                                : Text.get("sableclevistest.probe_panel.active")
                                        + entry.exclusions(),
                10,
                146,
                0xFFFFFFFF);
        if (entry.managed())
            caption(
                    g,
                    admin()
                            ? Text.get(
                                    "sableclevistest.probe_panel.removing_an_independent_collision_disable_keeps")
                            : Text.get(
                                    "sableclevistest.probe_panel.removing_an_independent_collision_disable_requires"),
                    10,
                    164,
                    0xFFDDDDDD);
    }

    void fill(GuiGraphics g, int x1, int y1, int x2, int y2, int color) {
        g.fill(left + x1, top + y1, left + x2, top + y2, color);
    }

    void label(GuiGraphics g, String text, int x, int y, int w, int color) {
        String shown = font.width(text) <= w ? text : font.plainSubstrByWidth(text, w - 9) + "…";
        g.drawString(font, shown, left + x, top + y, color, false);
    }

    void line(GuiGraphics g, String text, int y, int color) {
        label(g, text, 10, y, panelWidth - 20, color);
    }

    int screenX(int x) {
        return left + indent + x;
    }

    int screenY(int y) {
        return top + inset + y;
    }

    void caption(GuiGraphics g, String text, int x, int y, int color) {
        label(g, text, indent + x, y + inset, Math.max(10, 298 - x), color);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        if (angles != null) angles.hover(mx / scale - left - indent, my / scale - top);
        g.pose().pushPose();
        g.pose().scale(scale, scale, 1);
        super.render(g, (int) (mx / scale), (int) (my / scale), dt);
        g.pose().popPose();
    }

    @Override
    public boolean mouseClicked(double x, double y, int b) {
        if (angles != null
                && expanded != null
                && !dropdownMenu.isOpen()
                && b == 0
                && angles.click(x / scale - left - indent, y / scale - top)) return true;
        return super.mouseClicked(x / scale, y / scale, b);
    }

    @Override
    public boolean mouseReleased(double x, double y, int b) {
        if (angles != null && b == 0 && angles.release(false)) return true;
        return super.mouseReleased(x / scale, y / scale, b);
    }

    @Override
    public boolean mouseDragged(double x, double y, int b, double dx, double dy) {
        if (angles != null && b == 0 && angles.drag(x / scale - left - indent, y / scale - top))
            return true;
        return super.mouseDragged(x / scale, y / scale, b, dx / scale, dy / scale);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        double scaledX = x / scale;
        if (angles != null
                && !dropdownMenu.isOpen()
                && expanded != null
                && scaledX >= left
                && dy != 0) return angles.scroll(dy < 0 ? 1 : -1);
        if (expanded == null
                || scaledX < left
                || dropdownMenu.isOpen()
                || placement != null
                || dy == 0) return false;
        int step = dy < 0 ? 1 : -1;
        if (page == RECORD) return inspector.scroll(step);
        if (page == LIST) {
            slots.scroll(this, step);
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_TAB) {
            ProbeClient.returnToGame();
            onClose();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && dropdownMenu.isOpen()) {
            dropdownMenu.close();
            refreshEditor();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && angles != null) {
            if (!angles.release(true)) closeAngles();
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }

    private static void frame(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFF101010);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFF555555);
        g.fill(x + 1, y + 1, x + w - 3, y + h - 3, 0xFFFFFFFF);
        g.fill(x + 3, y + 3, x + w - 3, y + h - 3, 0xFFC6C6C6);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
        frame(g, 5, 28, 146, navHeight);
        if (expanded == null) return;
        frame(g, left, top, panelWidth, panelHeight);
        String title = panelTitle();
        label(g, page.group.label() + " / " + title, 10, 12, panelWidth - 46, 0xFF303030);
        line(g, panelContext(), 34, 0xFF383838);
        fill(g, 5, 50, panelWidth - 5, panelHeight - 5, 0xFFFFFFFF);
        fill(g, 5, 50, panelWidth - 6, panelHeight - 6, 0xFF252525);
        fill(g, 6, 51, panelWidth - 6, panelHeight - 23, inspecting() ? 0xFF303030 : 0xFF404040);
        if (dropdownMenu.isOpen()) {
            dropdownMenu.draw(g);
            return;
        }
        if (angles != null) {
            angles.draw(g);
            hint(g, angles.hint());
            return;
        }
        if (placement != null) {
            placement.draw(g);
            hint(g, placement.hint());
            return;
        }
        drawPage(g);
    }

    private String panelTitle() {
        if (angles != null)
            return page == RECORD
                    ? Text.get("sableclevistest.probe_panel.independent_rotation_angles_segments")
                    : Text.get("sableclevistest.probe_panel.rotation_angle");
        return page.title();
    }

    private String panelContext() {
        return switch (page.group) {
            case BATCH ->
                    view.area().bodies()
                            + Text.get("sableclevistest.probe_panel.bodies")
                            + view.area().scope();
            case CREATE ->
                    Text.get("sableclevistest.probe_panel.pick_points")
                            + PlacementOptions.label(view.snap());
            case EDIT ->
                    page == LIST
                            ? view.scope()
                                    + " · "
                                    + view.total()
                                    + Text.get("sableclevistest.probe_panel.items")
                            : ProbeClient.summary(view);
            case TOOLS ->
                    page == DISPLAY && display.sampling()
                            ? ProbeClient.summary(view)
                            : Text.get("sableclevistest.probe_panel.current_player_settings");
        };
    }

    private void drawPage(GuiGraphics g) {
        switch (page) {
            case LIST -> slots.draw(this, g, view, note);
            case BATCH -> {
                var area = view.area();
                batch.draw(g, area, admin());
                hint(g, area.kind() + " · " + area.state());
            }
            case RECORD -> {
                inspector.draw(g);
                hint(g, inspector.hint());
            }
            case DISPLAY ->
                    hint(
                            g,
                            display.sampling()
                                    ? Text.get(
                                            "sableclevistest.probe_panel.warm_up_for_20_ticks_then")
                                    : Text.get(
                                            "sableclevistest.probe_panel.show_only_the_current_list_page"));
            case TRACK ->
                    hint(g, Text.get("sableclevistest.probe_panel.select_a_curve_first_then_set"));
        }
    }

    private void hint(GuiGraphics g, String message) {
        line(
                g,
                note.isBlank() ? message : note,
                panelHeight - 19,
                note.isBlank() ? 0xFFDADADA : 0xFFFFDD77);
    }
}
