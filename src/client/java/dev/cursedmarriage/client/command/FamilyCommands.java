package dev.cursedmarriage.client.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import dev.cursedmarriage.client.CursedMarriageClient;
import dev.cursedmarriage.model.Proposal;
import dev.cursedmarriage.model.RelationshipType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.Optional;
import java.util.UUID;

public final class FamilyCommands {
    private FamilyCommands() {
    }

    public static void register(CursedMarriageClient mod) {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommands.literal("family")
                .executes(context -> openSelf(mod, context.getSource()))
                .then(ClientCommands.argument("player", StringArgumentType.word())
                    .suggests((context, builder) -> {
                        Minecraft client = context.getSource().getClient();
                        if (client.getConnection() != null) {
                            for (PlayerInfo player : client.getConnection().getOnlinePlayers()) {
                                builder.suggest(player.getProfile().name());
                            }
                        }
                        return builder.buildFuture();
                    })
                    .executes(context -> openPlayer(
                        mod,
                        context.getSource(),
                        StringArgumentType.getString(context, "player")
                    ))));

            dispatcher.register(ClientCommands.literal("marry")
                .then(playerArgument().executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).propose(
                        client,
                        StringArgumentType.getString(context, "player"),
                        RelationshipType.MARRIAGE
                    );
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("adopt")
                .then(playerArgument().executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).propose(
                        client,
                        StringArgumentType.getString(context, "player"),
                        RelationshipType.ADOPTION
                    );
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("divorce")
                .then(playerArgument().executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).endRelationship(
                        client,
                        StringArgumentType.getString(context, "player"),
                        RelationshipType.MARRIAGE
                    );
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("disown")
                .then(playerArgument().executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).endRelationship(
                        client,
                        StringArgumentType.getString(context, "player"),
                        RelationshipType.ADOPTION
                    );
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("familyaccept")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).accept(client, null);
                    return 1;
                })
                .then(ClientCommands.argument("player-or-code", StringArgumentType.word())
                    .suggests((context, builder) -> suggestIncoming(mod, context.getSource(), builder))
                    .executes(context -> {
                        Minecraft client = context.getSource().getClient();
                        mod.session(client).accept(
                            client,
                            StringArgumentType.getString(context, "player-or-code")
                        );
                        return 1;
                    })));

            dispatcher.register(ClientCommands.literal("familydeny")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).reject(client, null);
                    return 1;
                })
                .then(ClientCommands.argument("player-or-code", StringArgumentType.word())
                    .suggests((context, builder) -> suggestIncoming(mod, context.getSource(), builder))
                    .executes(context -> {
                        Minecraft client = context.getSource().getClient();
                        mod.session(client).reject(
                            client,
                            StringArgumentType.getString(context, "player-or-code")
                        );
                        return 1;
                    })));

            dispatcher.register(ClientCommands.literal("familypending")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.openPending(client);
                    return 1;
                }));

            dispatcher.register(ClientCommands.literal("familyhelp")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).showHelp(client);
                    return 1;
                }));

            dispatcher.register(ClientCommands.literal("familylabel")
                .then(playerArgument()
                    .then(ClientCommands.argument("label", StringArgumentType.greedyString())
                        .executes(context -> {
                            Minecraft client = context.getSource().getClient();
                            mod.session(client).setCustomLabel(
                                client,
                                StringArgumentType.getString(context, "player"),
                                StringArgumentType.getString(context, "label")
                            );
                            return 1;
                        }))));

            dispatcher.register(ClientCommands.literal("familyprofile")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.openProfile(client, null);
                    return 1;
                })
                .then(ClientCommands.literal("terms")
                    .then(ClientCommands.argument("mode", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            builder.suggest("unspecified");
                            builder.suggest("neutral");
                            builder.suggest("masculine");
                            builder.suggest("feminine");
                            builder.suggest("custom");
                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            Minecraft client = context.getSource().getClient();
                            mod.session(client).setRelationshipTerms(
                                client,
                                StringArgumentType.getString(context, "mode")
                            );
                            return 1;
                        })))
                .then(ClientCommands.literal("custom")
                    .then(ClientCommands.argument("role", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            builder.suggest("spouse");
                            builder.suggest("parent");
                            builder.suggest("child");
                            builder.suggest("sibling");
                            builder.suggest("grandparent");
                            builder.suggest("grandchild");
                            builder.suggest("aunt_uncle");
                            builder.suggest("niece_nephew");
                            builder.suggest("cousin");
                            return builder.buildFuture();
                        })
                        .then(ClientCommands.argument("term", StringArgumentType.greedyString())
                            .executes(context -> {
                                Minecraft client = context.getSource().getClient();
                                mod.session(client).setCustomRelationshipTerm(
                                    client,
                                    StringArgumentType.getString(context, "role"),
                                    StringArgumentType.getString(context, "term")
                                );
                                return 1;
                            })))));

            dispatcher.register(ClientCommands.literal("familyprivacy")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).showPrivacy(client);
                    return 1;
                })
                .then(ClientCommands.literal("direct").executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).setPrivacy(client, "direct");
                    return 1;
                }))
                .then(ClientCommands.literal("extended").executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).setPrivacy(client, "extended");
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("familyblock")
                .then(playerArgument().executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).blockPlayer(client, StringArgumentType.getString(context, "player"), true);
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("familyunblock")
                .then(playerArgument().executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).blockPlayer(client, StringArgumentType.getString(context, "player"), false);
                    return 1;
                })));

            dispatcher.register(ClientCommands.literal("familydata")
                .then(ClientCommands.literal("export").executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).exportData(client);
                    return 1;
                }))
                .then(ClientCommands.literal("reset")
                    .executes(context -> {
                        Minecraft client = context.getSource().getClient();
                        mod.session(client).resetData(client, false);
                        return 1;
                    })
                    .then(ClientCommands.literal("confirm").executes(context -> {
                        Minecraft client = context.getSource().getClient();
                        mod.session(client).resetData(client, true);
                        return 1;
                    }))));

            dispatcher.register(ClientCommands.literal("familyversion")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).showVersionStatus(client);
                    return 1;
                }));

            dispatcher.register(ClientCommands.literal("familyserver")
                .executes(context -> {
                    Minecraft client = context.getSource().getClient();
                    mod.session(client).showBackendStatus(client);
                    return 1;
                })
                .then(ClientCommands.literal("off")
                    .executes(context -> {
                        Minecraft client = context.getSource().getClient();
                        mod.session(client).disableBackend(client);
                        return 1;
                    }))
                .then(ClientCommands.argument("url", StringArgumentType.greedyString())
                    .executes(context -> {
                        Minecraft client = context.getSource().getClient();
                        mod.session(client).configureBackend(
                            client,
                            StringArgumentType.getString(context, "url")
                        );
                        return 1;
                    })));
        });
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<FabricClientCommandSource, String>
    playerArgument() {
        return ClientCommands.argument("player", StringArgumentType.word())
            .suggests((context, builder) -> {
                Minecraft client = context.getSource().getClient();
                if (client.getConnection() != null) {
                    for (PlayerInfo player : client.getConnection().getOnlinePlayers()) {
                        if (client.player == null || !player.getProfile().id().equals(client.player.getUUID())) {
                            builder.suggest(player.getProfile().name());
                        }
                    }
                }
                return builder.buildFuture();
            });
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestIncoming(
        CursedMarriageClient mod,
        FabricClientCommandSource source,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        Minecraft client = source.getClient();
        for (Proposal proposal : mod.session(client).graph().incomingPending()) {
            builder.suggest(proposal.initiatorName);
            builder.suggest(proposal.id.substring(0, 8));
        }
        return builder.buildFuture();
    }

    private static int openSelf(CursedMarriageClient mod, FabricClientCommandSource source) {
        Minecraft client = source.getClient();
        ClientFamilyGuard.ensurePlayer(client);
        mod.openFamily(client, client.player.getUUID());
        return 1;
    }

    private static int openPlayer(
        CursedMarriageClient mod,
        FabricClientCommandSource source,
        String name
    ) {
        Minecraft client = source.getClient();
        Optional<UUID> player = mod.session(client).resolvePlayer(client, name);
        if (player.isEmpty()) {
            source.sendError(Component.literal("No online or stored player named " + name + "."));
            return 0;
        }
        mod.openFamily(client, player.get());
        return 1;
    }

    private static final class ClientFamilyGuard {
        private static void ensurePlayer(Minecraft client) {
            if (client.player == null) {
                throw new IllegalStateException("The family commands require an active world");
            }
        }
    }
}
