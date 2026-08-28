package dev.cursedmarriage.client.gui;

import dev.cursedmarriage.client.CursedMarriageClient;
import dev.cursedmarriage.model.Proposal;
import dev.cursedmarriage.model.ProposalDirection;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

public final class PendingFamilyScreen extends Screen {
    private static final int PAGE_SIZE = 4;

    private final CursedMarriageClient mod;
    private final Screen previous;
    private int page;
    private String lastSignature = "";

    public PendingFamilyScreen(CursedMarriageClient mod, Screen previous) {
        super(Component.literal("Pending Family Proposals"));
        this.mod = mod;
        this.previous = previous;
    }

    @Override
    protected void init() {
        List<Proposal> proposals = mod.session(minecraft).graph().pending();
        lastSignature = signature(proposals);
        int pageCount = Math.max(1, (proposals.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(0, Math.min(page, pageCount - 1));
        int panelWidth = Math.min(430, width - 32);
        int left = (width - panelWidth) / 2;
        int start = page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, proposals.size());

        for (int index = start; index < end; index++) {
            Proposal proposal = proposals.get(index);
            int y = 58 + (index - start) * 44;
            String other = proposal.direction == ProposalDirection.INCOMING
                ? proposal.initiatorName
                : proposal.targetName;
            String label = proposal.type.name().toLowerCase() + " "
                + (proposal.direction == ProposalDirection.INCOMING ? "from " : "to ") + other;
            addRenderableWidget(Button.builder(Component.literal(label), button -> {
            }).bounds(left, y, panelWidth - 146, 20).build());

            if (proposal.direction == ProposalDirection.INCOMING) {
                addRenderableWidget(Button.builder(Component.literal("Accept"), button -> {
                    button.active = false;
                    mod.session(minecraft).accept(minecraft, proposal.id);
                }).bounds(left + panelWidth - 138, y, 65, 20).build());
                addRenderableWidget(Button.builder(Component.literal("Decline"), button -> {
                    button.active = false;
                    mod.session(minecraft).reject(minecraft, proposal.id);
                }).bounds(left + panelWidth - 69, y, 69, 20).build());
            }
        }

        int controlsY = Math.min(height - 52, 58 + PAGE_SIZE * 44 + 4);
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
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> minecraft.setScreenAndShow(previous))
            .bounds((width - 188) / 2, height - 28, 90, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
            .bounds((width - 188) / 2 + 98, height - 28, 90, 20).build());
    }

    @Override
    public void tick() {
        String current = signature(mod.session(minecraft).graph().pending());
        if (!current.equals(lastSignature)) rebuildWidgets();
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xB0101010);
        graphics.centeredText(font, Component.literal("Pending Proposals").withStyle(ChatFormatting.GOLD),
            width / 2, 20, 0xFFFFFF);
        int count = mod.session(minecraft).graph().pending().size();
        graphics.centeredText(font, Component.literal(count == 0 ? "Nothing waiting" : count + " proposal(s) waiting")
            .withStyle(ChatFormatting.GRAY), width / 2, 38, 0xAAAAAA);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(null);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String signature(List<Proposal> proposals) {
        return proposals.stream().map(proposal -> proposal.id).sorted().reduce("", (left, right) -> left + right);
    }
}
