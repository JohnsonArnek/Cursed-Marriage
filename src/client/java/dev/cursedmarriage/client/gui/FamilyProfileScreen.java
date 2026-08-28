package dev.cursedmarriage.client.gui;

import dev.cursedmarriage.client.CursedMarriageClient;
import dev.cursedmarriage.model.RelationshipTerms;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

public final class FamilyProfileScreen extends Screen {
    private static final List<RelationshipTerms> PRESETS = List.of(
        RelationshipTerms.UNSPECIFIED,
        RelationshipTerms.NEUTRAL,
        RelationshipTerms.MASCULINE,
        RelationshipTerms.FEMININE,
        RelationshipTerms.CUSTOM
    );

    private final CursedMarriageClient mod;
    private final Screen previous;

    public FamilyProfileScreen(CursedMarriageClient mod, Screen previous) {
        super(Component.literal("Family Profile"));
        this.mod = mod;
        this.previous = previous;
    }

    @Override
    protected void init() {
        int panelWidth = Math.min(360, width - 24);
        int left = (width - panelWidth) / 2;
        int buttonWidth = (panelWidth - 16) / 3;
        RelationshipTerms selected = mod.session(minecraft).relationshipTerms();

        for (int index = 0; index < PRESETS.size(); index++) {
            RelationshipTerms terms = PRESETS.get(index);
            int column = index % 3;
            int row = index / 3;
            String name = terms.displayName();
            if (terms == selected) name = "[" + name + "]";
            addRenderableWidget(Button.builder(Component.literal(name), button -> {
                if (terms == RelationshipTerms.CUSTOM) {
                    minecraft.setScreenAndShow(new CustomTermsScreen(mod, this));
                } else {
                    mod.session(minecraft).setRelationshipTerms(minecraft, terms,
                        mod.session(minecraft).customRelationshipTerms());
                    rebuildWidgets();
                }
            }).bounds(left + column * (buttonWidth + 8), 66 + row * 26, buttonWidth, 20).build());
        }

        addRenderableWidget(Button.builder(Component.literal("Edit Custom Terms"), button ->
            minecraft.setScreenAndShow(new CustomTermsScreen(mod, this)))
            .bounds((width - 180) / 2, 126, 180, 20).build());
        addRenderableWidget(Button.builder(Component.literal(previous == null ? "Close" : "Back"), button -> onClose())
            .bounds((width - 120) / 2, height - 28, 120, 20).build());
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xB0101010);
        graphics.centeredText(font, Component.literal("Relationship Terms").withStyle(ChatFormatting.GOLD),
            width / 2, 20, 0xFFFFFF);
        graphics.centeredText(font, Component.literal("Choose how your family sees your role.")
            .withStyle(ChatFormatting.GRAY), width / 2, 39, 0xAAAAAA);
        RelationshipTerms selected = mod.session(minecraft).relationshipTerms();
        graphics.centeredText(font, Component.literal("Current: " + selected.displayName())
            .withStyle(ChatFormatting.YELLOW), width / 2, 52, 0xFFFF55);
        graphics.centeredText(font, Component.literal("Personal /familylabel overrides still take priority.")
            .withStyle(ChatFormatting.GRAY), width / 2, 154, 0xAAAAAA);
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
}
