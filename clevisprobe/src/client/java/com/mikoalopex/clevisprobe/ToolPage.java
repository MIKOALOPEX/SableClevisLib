package com.mikoalopex.clevisprobe;

/** One destination per task. Commands open the same sheet as the navigation tree. */
enum ToolPage {
    CONNECT(Group.CREATE, "sableclevistest.tool_page.connect_weld_attract"),
    TRACK(Group.CREATE, "sableclevistest.route_editor.path"),
    ROPE(Group.CREATE, "sableclevistest.connection_menu.rope"),
    SPRING(Group.CREATE, "sableclevistest.joint_tree.spring"),
    LIST(Group.EDIT, "sableclevistest.tool_page.find_constraint"),
    RECORD(Group.EDIT, "sableclevistest.tool_page.constraint_settings"),
    BATCH(Group.BATCH, "sableclevistest.tool_page.selection_actions"),
    SNAP(Group.TOOLS, "sableclevistest.tool_page.pick_precision"),
    DISPLAY(Group.TOOLS, "sableclevistest.tool_page.display_debug");

    enum Group {
        CREATE("sableclevistest.tool_page.new"),
        EDIT("sableclevistest.tool_page.single_management"),
        BATCH("sableclevistest.tool_page.batch_management"),
        TOOLS("sableclevistest.tool_page.tool_settings");
        private final String label;

        String label() {
            return Text.get(label);
        }

        Group(String label) {
            this.label = label;
        }
    }

    final Group group;
    private final String title;

    String title() {
        return Text.get(title);
    }

    ToolPage(Group group, String title) {
        this.group = group;
        this.title = title;
    }

    static ToolPage open(int requested, ProbeLink.View view) {
        var page =
                switch (requested) {
                    case 3 -> DISPLAY;
                    case 4, 5, 7, 8 -> RECORD;
                    default ->
                            view.area().mode() != AreaSession.Mode.IDLE
                                    ? BATCH
                                    : view.current() != null
                                            ? RECORD
                                            : view.total() > 0 ? LIST : CONNECT;
                };
        return page.available(view) ? page : LIST;
    }

    boolean available(ProbeLink.View view) {
        return this != RECORD || view.current() != null;
    }
}
