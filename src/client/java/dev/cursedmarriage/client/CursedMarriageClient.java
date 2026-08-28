package dev.cursedmarriage.client;

import dev.cursedmarriage.client.command.FamilyCommands;
import dev.cursedmarriage.client.gui.FamilyScreen;
import dev.cursedmarriage.client.gui.PendingFamilyScreen;
import dev.cursedmarriage.client.gui.FamilyProfileScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.UUID;

public final class CursedMarriageClient implements ClientModInitializer {
    private ClientFamilySession session;

    @Override
    public void onInitializeClient() {
        FamilyCommands.register(this);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> session(client).onJoin(client));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> session = null);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.player != null && session != null) session.tick(client);
        });

        ClientReceiveMessageEvents.ALLOW_CHAT.register((message, signedMessage, sender, parameters, receptionTimestamp) -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) return true;
            UUID verifiedSender = sender == null ? null : sender.id();
            return !session(client).receive(client, message.getString(), verifiedSender);
        });

        ClientReceiveMessageEvents.ALLOW_GAME.register((message, overlay) -> {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) return true;
            return !session(client).receive(client, message.getString(), null);
        });
    }

    public ClientFamilySession session(Minecraft client) {
        if (client.player == null) {
            throw new IllegalStateException("Cursed Marriage requires an active player");
        }
        UUID playerUuid = client.player.getUUID();
        if (session == null || !session.ownerUuid().equals(playerUuid)) {
            session = new ClientFamilySession(playerUuid, client.player.getGameProfile().name());
        }
        return session;
    }

    public void openFamily(Minecraft client, UUID rootUuid) {
        UUID homeUuid = session(client).ownerUuid();
        client.execute(() -> client.setScreenAndShow(new FamilyScreen(this, rootUuid, homeUuid)));
    }

    public void openPending(Minecraft client) {
        client.execute(() -> client.setScreenAndShow(new PendingFamilyScreen(this, null)));
    }

    public void openProfile(Minecraft client, Screen previous) {
        client.execute(() -> client.setScreenAndShow(new FamilyProfileScreen(this, previous)));
    }
}
