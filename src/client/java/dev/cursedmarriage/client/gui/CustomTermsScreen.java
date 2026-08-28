package dev.cursedmarriage.client.gui;

import dev.cursedmarriage.client.CursedMarriageClient;
import dev.cursedmarriage.model.FamilyGraph;
import dev.cursedmarriage.model.RelationshipTerms;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class CustomTermsScreen extends Screen {
    private static final int PAGE_SIZE = 5;

    private final CursedMarriageClient mod;
    private final Screen previous;
    private final Map<String, String> draft = new LinkedHashMap<>();
    private final Map<String, EditBox> fields = new HashMap<>();
    private int page;

    public CustomTermsScreen(CursedMarriageClient mod, Screen previous) {
        super(Component.literal("Custom Relationship Terms"));
        this.mod = mod;
        this.previous = previous;
        Map<String, String> stored = mod.session(net.minecraft.client.Minecraft.getInstance())
            .customRelationshipTerms();
        for (String key : FamilyGraph.RELATIONSHIP_TERM_KEYS) {
            draft.put(key, stored.getOrDefault(key, FamilyGraph.neutralRole(key)));
        }
    }

    @Override
    protected void init() {
        fields.clear();
        int panelWidth = Math.min(330, width - 24);
        int left = (width - panelWidth) / 2;
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, FamilyGraph.RELATIONSHIP_TERM_KEYS.size());
        for (int index = start; index < end; index++) {
            String key = FamilyGraph.RELATIONSHIP_TERM_KEYS.get(index);
            int y = 58 + (index - start) * 28;
            EditBox field = new EditBox(font, left + 130, y, panelWidth - 130, 20,
                Component.literal(titleFor(key)));
            field.setMaxLength(24);
            field.setValue(draft.getOrDefault(key, FamilyGraph.neutralRole(key)));
            fields.put(key, field);
            addRenderableWidget(field);
        }

        int pageCount = (FamilyGraph.RELATIONSHIP_TERM_KEYS.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int controlsY = Math.min(height - 54, 58 + PAGE_SIZE * 28 + 4);
        if (page > 0) {
            addRenderableWidget(Button.builder(Component.literal("< Previous"), button -> changePage(-1))
                .bounds(left, controlsY, 90, 20).build());
        }
        if (page + 1 < pageCount) {
            addRenderableWidget(Button.builder(Component.literal("Next >"), button -> changePage(1))
                .bounds(left + panelWidth - 90, controlsY, 90, 20).build());
        }

        int bottomY = height - 28;
        addRenderableWidget(Button.builder(Component.literal("Cancel"), button -> onClose())
            .bounds((width - 188) / 2, bottomY, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Save"), button -> saveTerms())
            .bounds((width - 188) / 2 + 98, bottomY, 90, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xB0101010);
        graphics.centeredText(font, Component.literal("Custom Relationship Terms").withStyle(ChatFormatting.GOLD),
            width / 2, 20, 0xFFFFFF);
        graphics.centeredText(font, Component.literal("These are the words relatives will see for you.")
            .withStyle(ChatFormatting.GRAY), width / 2, 39, 0xAAAAAA);

        int panelWidth = Math.min(330, width - 24);
        int left = (width - panelWidth) / 2;
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, FamilyGraph.RELATIONSHIP_TERM_KEYS.size());
        for (int index = start; index < end; index++) {
            String key = FamilyGraph.RELATIONSHIP_TERM_KEYS.get(index);
            graphics.text(font, Component.literal(titleFor(key) + ":"), left, 64 + (index - start) * 28,
                0xFFFFFF);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(previous);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private void changePage(int direction) {
        collectFields();
        page += direction;
        rebuildWidgets();
    }

    private void saveTerms() {
        collectFields();
        mod.session(minecraft).setRelationshipTerms(minecraft, RelationshipTerms.CUSTOM, draft);
        minecraft.setScreenAndShow(previous);
    }

    private void collectFields() {
        for (Map.Entry<String, EditBox> entry : fields.entrySet()) {
            String value = entry.getValue().getValue().trim();
            if (value.isEmpty()) draft.remove(entry.getKey()); else draft.put(entry.getKey(), value);
        }
    }

    private static String titleFor(String key) {
        return switch (key) {
            case "spouse" -> "Spouse";
            case "parent" -> "Parent";
            case "child" -> "Child";
            case "sibling" -> "Sibling";
            case "grandparent" -> "Grandparent";
            case "grandchild" -> "Grandchild";
            case "aunt_uncle" -> "Aunt / Uncle";
            case "niece_nephew" -> "Niece / Nephew";
            case "cousin" -> "Cousin";
            default -> key;
        };
    }
}
