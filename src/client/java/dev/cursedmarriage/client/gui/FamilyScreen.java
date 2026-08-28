package dev.cursedmarriage.client.gui;

import dev.cursedmarriage.client.CursedMarriageClient;
import dev.cursedmarriage.model.Relative;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;

public final class FamilyScreen extends Screen {
    private static final int LIST_PAGE_SIZE = 6;
    private static final int TREE_PAGE_SIZE = 8;

    private final CursedMarriageClient mod;
    private final UUID homeUuid;
    private final Deque<UUID> history = new ArrayDeque<>();
    private UUID rootUuid;
    private int page;
    private boolean treeView = true;

    public FamilyScreen(CursedMarriageClient mod, UUID rootUuid, UUID homeUuid) {
        super(Component.literal("Family"));
        this.mod = mod;
        this.rootUuid = rootUuid;
        this.homeUuid = homeUuid;
    }

    @Override
    protected void init() {
        List<Relative> relatives = mod.session(minecraft).graph().relatives(rootUuid);
        int pageSize = treeView ? TREE_PAGE_SIZE : LIST_PAGE_SIZE;
        int pageCount = Math.max(1, (relatives.size() + pageSize - 1) / pageSize);
        page = Math.max(0, Math.min(page, pageCount - 1));

        int panelWidth = Math.min(treeView ? 420 : 300, width - 32);
        int left = (width - panelWidth) / 2;
        int y = 62;
        int start = page * pageSize;
        int end = Math.min(start + pageSize, relatives.size());

        for (int index = start; index < end; index++) {
            Relative relative = relatives.get(index);
            int localIndex = index - start;
            int buttonWidth = treeView ? (panelWidth - 8) / 2 : panelWidth;
            int buttonX = treeView ? left + (localIndex % 2) * (buttonWidth + 8) : left;
            int buttonY = treeView ? y + (localIndex / 2) * 24 : y + localIndex * 24;
            String role = mod.session(minecraft).graph().displayRole(relative);
            String prefix = treeView ? generationMarker(relative.role()) + " " : "";
            addRenderableWidget(Button.builder(
                Component.literal(prefix + role + " · " + relative.name()),
                button -> navigateTo(relative.uuid())
            ).bounds(buttonX, buttonY, buttonWidth, 20).build());
        }

        int contentRows = treeView ? (int) Math.ceil((end - start) / 2.0) : end - start;
        int controlsY = Math.min(height - 76, 62 + Math.max(contentRows, 1) * 24 + 8);
        if (page > 0) {
            addRenderableWidget(Button.builder(Component.literal("< Previous"), button -> {
                page--;
                rebuildWidgets();
            }).bounds(left, controlsY, 90, 20).build());
        }
        if (page + 1 < pageCount) {
            addRenderableWidget(Button.builder(Component.literal("Next >"), button -> {
                page++;
                rebuildWidgets();
            }).bounds(left + panelWidth - 90, controlsY, 90, 20).build());
        }

        int actionY = height - 52;
        int actionWidth = (panelWidth - 24) / 4;
        if (!history.isEmpty()) {
            addRenderableWidget(Button.builder(Component.literal("Back"), button -> navigateBack())
                .bounds(left, actionY, actionWidth, 20).build());
        }
        if (!rootUuid.equals(homeUuid)) {
            addRenderableWidget(Button.builder(Component.literal("My Family"), button -> navigateHome())
                .bounds(left + actionWidth + 8, actionY, actionWidth, 20).build());
        }
        int pending = mod.session(minecraft).graph().pending().size();
        addRenderableWidget(Button.builder(Component.literal("Pending (" + pending + ")"),
            button -> minecraft.setScreenAndShow(new PendingFamilyScreen(mod, this)))
            .bounds(left + (actionWidth + 8) * 2, actionY, actionWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal(treeView ? "List View" : "Tree View"), button -> {
            treeView = !treeView;
            page = 0;
            rebuildWidgets();
        }).bounds(left + (actionWidth + 8) * 3, actionY, actionWidth, 20).build());

        int bottomY = height - 28;
        addRenderableWidget(Button.builder(Component.literal("Profile"), button -> mod.openProfile(minecraft, this))
            .bounds((width - 248) / 2, bottomY, 120, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
            .bounds((width - 248) / 2 + 128, bottomY, 120, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // Minecraft 26.2 allows only one blur request per frame. Other screen
        // integrations can already have requested it before this screen is
        // extracted, so use a plain dimming layer here instead.
        graphics.fill(0, 0, width, height, 0xB0101010);
        String name = mod.session(minecraft).graph().displayName(rootUuid);
        graphics.centeredText(font, Component.literal(name + "'s Family").withStyle(ChatFormatting.GOLD),
            width / 2, 20, 0xFFFFFF);

        int count = mod.session(minecraft).graph().relatives(rootUuid).size();
        String summary = count == 0 ? "No recorded family" : treeView
            ? "↑ ancestors  ·  — same generation  ·  ↓ descendants"
            : count + " known relative" + (count == 1 ? "" : "s");
        graphics.centeredText(font, Component.literal(summary).withStyle(ChatFormatting.GRAY),
            width / 2, 38, 0xAAAAAA);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(null);
    }

    private void navigateTo(UUID target) {
        if (target.equals(rootUuid)) return;
        history.push(rootUuid);
        rootUuid = target;
        page = 0;
        rebuildWidgets();
    }

    private void navigateBack() {
        if (history.isEmpty()) return;
        rootUuid = history.pop();
        page = 0;
        rebuildWidgets();
    }

    private void navigateHome() {
        history.clear();
        rootUuid = homeUuid;
        page = 0;
        rebuildWidgets();
    }

    private static String generationMarker(String role) {
        return switch (role) {
            case "Grandparent" -> "↑↑";
            case "Parent", "Aunt/Uncle" -> "↑";
            case "Child", "Niece/Nephew" -> "↓";
            case "Grandchild" -> "↓↓";
            default -> "—";
        };
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
