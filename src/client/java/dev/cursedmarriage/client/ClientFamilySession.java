package dev.cursedmarriage.client;

import dev.cursedmarriage.client.backend.BackendSettings;
import dev.cursedmarriage.client.backend.BackendSettingsStore;
import dev.cursedmarriage.client.backend.FamilyApiClient;
import dev.cursedmarriage.client.persistence.FamilyStore;
import dev.cursedmarriage.model.FamilyData;
import dev.cursedmarriage.model.FamilyGraph;
import dev.cursedmarriage.model.Proposal;
import dev.cursedmarriage.model.ProposalDirection;
import dev.cursedmarriage.model.Relationship;
import dev.cursedmarriage.model.RelationshipTerms;
import dev.cursedmarriage.model.RelationshipType;
import dev.cursedmarriage.protocol.ProtocolAction;
import dev.cursedmarriage.protocol.ProtocolCodec;
import dev.cursedmarriage.protocol.ProtocolMessage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.ProfileKeyPair;

import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.nio.file.Path;
import java.security.Signature;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;
import java.util.function.Function;

public final class ClientFamilySession {
    private final UUID ownerUuid;
    private final String ownerName;
    private final FamilyStore store;
    private final FamilyGraph graph;
    private final BackendSettingsStore backendSettingsStore;
    private final BackendSettings backendSettings;
    private final Set<String> announcedIncoming = new HashSet<>();
    private FamilyApiClient api;
    private CompletableFuture<String> authentication;
    private boolean syncInFlight;
    private boolean backendOnline;
    private long nextSyncAt;
    private long lastErrorAt;
    private UUID cycleWarningTarget;
    private long cycleWarningExpiresAt;
    private boolean versionWarningShown;

    public ClientFamilySession(UUID ownerUuid, String ownerName) {
        this.ownerUuid = ownerUuid;
        this.ownerName = ownerName;
        this.store = FamilyStore.forPlayer(ownerUuid);
        this.graph = store.load(ownerUuid, ownerName);
        this.backendSettingsStore = BackendSettingsStore.forPlayer(ownerUuid);
        this.backendSettings = backendSettingsStore.load();
        if (backendSettings.configured()) {
            try {
                this.api = new FamilyApiClient(backendSettings.backendUrl);
            } catch (IllegalArgumentException exception) {
                backendSettings.backendUrl = "";
                backendSettings.clearToken();
                backendSettingsStore.save(backendSettings);
            }
        }
        if (graph.pruneExpiredProposals(System.currentTimeMillis()) > 0) save();
    }

    public UUID ownerUuid() {
        return ownerUuid;
    }

    public FamilyGraph graph() {
        return graph;
    }

    public boolean backendConfigured() {
        return backendSettings.configured() && api != null;
    }

    public void configureBackend(Minecraft client, String backendUrl) {
        final String normalized;
        try {
            normalized = FamilyApiClient.normalizeBackendUrl(backendUrl);
        } catch (IllegalArgumentException exception) {
            feedback(client, exception.getMessage(), ChatFormatting.RED);
            return;
        }

        backendSettings.backendUrl = normalized;
        backendSettings.clearToken();
        backendSettingsStore.save(backendSettings);
        api = new FamilyApiClient(normalized);
        authentication = null;
        backendOnline = false;
        nextSyncAt = 0L;
        feedback(client, "Cloud sync configured. Verifying your Minecraft account...", ChatFormatting.YELLOW);
        syncBackend(client, true);
    }

    public void disableBackend(Minecraft client) {
        backendSettings.backendUrl = "";
        backendSettings.clearToken();
        backendSettingsStore.save(backendSettings);
        api = null;
        authentication = null;
        backendOnline = false;
        feedback(client, "Cloud sync disabled. Local chat relay mode is active.", ChatFormatting.YELLOW);
    }

    public void showBackendStatus(Minecraft client) {
        if (!backendConfigured()) {
            feedback(client, "Cloud sync is off; relationships use local JSON and /msg relay.", ChatFormatting.GRAY);
            return;
        }
        String state = backendOnline ? "connected" : "configured, awaiting a successful sync";
        feedback(client, "Cloud sync is " + state + ": " + backendSettings.backendUrl, backendOnline
            ? ChatFormatting.GREEN
            : ChatFormatting.YELLOW);
    }

    public void showHelp(Minecraft client) {
        feedback(client, "Family commands:", ChatFormatting.GOLD);
        feedback(client, "/family [player] — open the tree and pending proposals", ChatFormatting.YELLOW);
        feedback(client, "/marry <player> · /adopt <player> · /divorce <player> · /disown <player>",
            ChatFormatting.YELLOW);
        feedback(client, "/familyaccept [player/code] · /familydeny [player/code] · /familypending",
            ChatFormatting.YELLOW);
        feedback(client, "/familylabel <player> <label|clear> · /familyprivacy <direct|extended>",
            ChatFormatting.YELLOW);
        feedback(client, "/familyprofile [terms <mode>|custom <role> <term>] — choose how relatives describe you",
            ChatFormatting.YELLOW);
        feedback(client, "/familyblock <player> · /familyunblock <player> · /familydata <export|reset confirm>",
            ChatFormatting.YELLOW);
        feedback(client, "/familyserver [url|off] · /familyversion", ChatFormatting.YELLOW);
    }

    public void setCustomLabel(Minecraft client, String playerName, String label) {
        Optional<UUID> target = resolvePlayer(client, playerName);
        if (target.isEmpty()) {
            feedback(client, "No online or stored player named " + playerName + ".", ChatFormatting.RED);
            return;
        }
        try {
            graph.setCustomLabel(target.get(), label);
            save();
            String result = label.equalsIgnoreCase("clear")
                ? "Cleared the custom label for " + graph.displayName(target.get()) + "."
                : "Set " + graph.displayName(target.get()) + "'s family label to " + label.trim() + ".";
            feedback(client, result, ChatFormatting.GREEN);
        } catch (IllegalArgumentException exception) {
            feedback(client, exception.getMessage(), ChatFormatting.RED);
        }
    }

    public RelationshipTerms relationshipTerms() {
        return graph.relationshipTerms(ownerUuid);
    }

    public Map<String, String> customRelationshipTerms() {
        return graph.customRelationshipTerms(ownerUuid);
    }

    public void setRelationshipTerms(Minecraft client, String mode) {
        final RelationshipTerms terms;
        try {
            terms = RelationshipTerms.parse(mode);
        } catch (IllegalArgumentException exception) {
            feedback(client, exception.getMessage(), ChatFormatting.RED);
            return;
        }
        setRelationshipTerms(client, terms, customRelationshipTerms());
    }

    public void setRelationshipTerms(
        Minecraft client,
        RelationshipTerms terms,
        Map<String, String> customTerms
    ) {
        try {
            graph.setRelationshipTerms(ownerUuid, terms, customTerms);
            save();
        } catch (IllegalArgumentException exception) {
            feedback(client, exception.getMessage(), ChatFormatting.RED);
            return;
        }

        FamilyApiClient active = api;
        if (active == null) {
            feedback(client, "Relationship terms set to " + terms.displayName().toLowerCase(Locale.ROOT)
                + " for local family data.", ChatFormatting.GREEN);
            return;
        }
        finish(client, authorized(client, token -> active.updateRelationshipTerms(
            token,
            terms.name(),
            graph.customRelationshipTerms(ownerUuid)
        )), preferences -> {
            applyRelationshipTermPreferences(preferences);
            save();
            feedback(client, "Relationship terms set to " + terms.displayName().toLowerCase(Locale.ROOT)
                + " and synced with your family.", ChatFormatting.GREEN);
            nextSyncAt = 0L;
        });
    }

    public void setCustomRelationshipTerm(Minecraft client, String role, String term) {
        String key = normalizeRelationshipRole(role);
        if (key == null) {
            feedback(client, "Unknown role. Use spouse, parent, child, sibling, grandparent, grandchild, "
                + "aunt_uncle, niece_nephew, or cousin.", ChatFormatting.RED);
            return;
        }
        Map<String, String> custom = new HashMap<>(customRelationshipTerms());
        if (term == null || term.isBlank() || term.equalsIgnoreCase("clear")) {
            custom.remove(key);
        } else {
            custom.put(key, term.trim());
        }
        setRelationshipTerms(client, RelationshipTerms.CUSTOM, custom);
    }

    public void setPrivacy(Minecraft client, String mode) {
        String visibility = switch (mode.toLowerCase(Locale.ROOT)) {
            case "direct", "private" -> "DIRECT";
            case "extended", "family" -> "EXTENDED";
            default -> "";
        };
        if (visibility.isEmpty()) {
            feedback(client, "Use /familyprivacy direct or /familyprivacy extended.", ChatFormatting.RED);
            return;
        }
        FamilyApiClient active = api;
        if (active == null) {
            feedback(client, "Privacy visibility requires cloud sync.", ChatFormatting.RED);
            return;
        }
        finish(client, authorized(client, token -> active.updateVisibility(token, visibility)), preferences -> {
            graph.data().graphVisibility = preferences.graphVisibility;
            save();
            feedback(client, visibility.equals("DIRECT")
                ? "Only direct relatives can now see you through the extended graph."
                : "Extended relatives can now see you in their connected family graph.", ChatFormatting.GREEN);
        });
    }

    public void showPrivacy(Minecraft client) {
        FamilyApiClient active = api;
        if (active == null) {
            feedback(client, "Locally blocked players: " + graph.data().blockedPlayers.size(), ChatFormatting.GRAY);
            return;
        }
        finish(client, authorized(client, active::preferences), preferences -> {
            graph.data().graphVisibility = preferences.graphVisibility;
            applyRelationshipTermPreferences(preferences);
            feedback(client, "Cloud visibility: " + preferences.graphVisibility.toLowerCase(Locale.ROOT)
                + "; blocked players: " + (preferences.blockedPlayers == null ? 0 : preferences.blockedPlayers.size()) + ".",
                ChatFormatting.YELLOW);
        });
    }

    private void applyRelationshipTermPreferences(FamilyApiClient.Preferences preferences) {
        RelationshipTerms terms;
        try {
            terms = RelationshipTerms.parse(preferences.relationshipTerms);
        } catch (IllegalArgumentException ignored) {
            terms = RelationshipTerms.UNSPECIFIED;
        }
        graph.setRelationshipTerms(ownerUuid, terms, preferences.customRelationshipTerms);
    }

    private static String normalizeRelationshipRole(String value) {
        if (value == null) return null;
        return switch (value.trim().toLowerCase(Locale.ROOT).replace('-', '_')) {
            case "spouse" -> "spouse";
            case "parent" -> "parent";
            case "child" -> "child";
            case "sibling" -> "sibling";
            case "grandparent" -> "grandparent";
            case "grandchild" -> "grandchild";
            case "aunt", "uncle", "aunt_uncle" -> "aunt_uncle";
            case "niece", "nephew", "niece_nephew" -> "niece_nephew";
            case "cousin" -> "cousin";
            default -> null;
        };
    }

    public void blockPlayer(Minecraft client, String playerName, boolean block) {
        FamilyApiClient active = api;
        if (active == null) {
            Optional<UUID> target = resolvePlayer(client, playerName);
            if (target.isEmpty()) {
                feedback(client, "No online or stored player named " + playerName + ".", ChatFormatting.RED);
                return;
            }
            if (block) graph.block(target.get()); else graph.unblock(target.get());
            save();
            feedback(client, graph.displayName(target.get()) + (block ? " blocked." : " unblocked."), ChatFormatting.GREEN);
            return;
        }

        CompletableFuture<FamilyApiClient.BlockResult> request = authorized(client, token ->
            active.resolvePlayer(token, playerName).thenCompose(player -> block
                ? active.block(token, player.uuid)
                : active.unblock(token, player.uuid))
        );
        finish(client, request, result -> {
            if (block) graph.block(result.uuid); else graph.unblock(result.uuid);
            save();
            feedback(client, (result.name == null ? playerName : result.name) + (block ? " blocked." : " unblocked."),
                ChatFormatting.GREEN);
            nextSyncAt = 0L;
        });
    }

    public void exportData(Minecraft client) {
        FamilyApiClient active = api;
        if (active == null) {
            writeExport(client, graph.data());
            return;
        }
        finish(client, authorized(client, active::exportData), export -> writeExport(client, export));
    }

    private void writeExport(Minecraft client, Object export) {
        try {
            Path exported = store.exportData(export);
            feedback(client, "Family data exported to " + exported.toAbsolutePath() + ".", ChatFormatting.GREEN);
        } catch (IOException exception) {
            feedback(client, "Could not export family data: " + exception.getMessage(), ChatFormatting.RED);
        }
    }

    public void resetData(Minecraft client, boolean confirmed) {
        if (!confirmed) {
            feedback(client, "This ends all your relationships and clears proposals, blocks, and labels.",
                ChatFormatting.RED);
            feedback(client, "Run /familydata reset confirm to continue.", ChatFormatting.YELLOW);
            return;
        }
        FamilyApiClient active = api;
        if (active == null) {
            graph.reset();
            save();
            feedback(client, "Local family data reset.", ChatFormatting.GREEN);
            return;
        }
        finish(client, authorized(client, active::resetData), result -> {
            graph.reset();
            save();
            feedback(client, "Cloud family data reset; " + result.endedRelationships + " relationship(s) ended.",
                ChatFormatting.GREEN);
            nextSyncAt = 0L;
        });
    }

    public void showVersionStatus(Minecraft client) {
        String service = graph.data().serviceVersion == null || graph.data().serviceVersion.isBlank()
            ? "unknown"
            : graph.data().serviceVersion;
        feedback(client, "Client " + FamilyApiClient.MOD_VERSION + "; cloud " + service + ".", ChatFormatting.GOLD);
        long incompatible = graph.data().people.stream()
            .filter(person -> !ownerUuid.equals(person.uuid))
            .filter(person -> person.clientVersion != null && !person.clientVersion.isBlank())
            .filter(person -> compareVersions(person.clientVersion, FamilyApiClient.MOD_VERSION) < 0)
            .count();
        if (incompatible > 0) {
            feedback(client, incompatible + " known relative(s) use an older mod version.", ChatFormatting.YELLOW);
        } else {
            feedback(client, "No known version incompatibilities.", ChatFormatting.GREEN);
        }
    }

    public void onJoin(Minecraft client) {
        if (backendConfigured()) syncBackend(client, false);
    }

    public void tick(Minecraft client) {
        if (backendConfigured() && System.currentTimeMillis() >= nextSyncAt) {
            syncBackend(client, false);
        }
    }

    public Optional<UUID> resolvePlayer(Minecraft client, String name) {
        Optional<PlayerInfo> online = onlinePlayer(client, name);
        if (online.isPresent()) {
            PlayerInfo info = online.get();
            UUID uuid = info.getProfile().id();
            graph.recordPerson(uuid, info.getProfile().name(), System.currentTimeMillis());
            save();
            return Optional.of(uuid);
        }
        return graph.person(name).map(person -> person.uuid);
    }

    public void propose(Minecraft client, String targetName, RelationshipType type) {
        if (backendConfigured()) {
            proposeThroughBackend(client, targetName, type);
            return;
        }

        Optional<PlayerInfo> targetResult = onlinePlayer(client, targetName);
        if (targetResult.isEmpty()) {
            feedback(client, "That player is not online.", ChatFormatting.RED);
            return;
        }

        PlayerInfo target = targetResult.get();
        UUID targetUuid = target.getProfile().id();
        String exactName = target.getProfile().name();
        if (ownerUuid.equals(targetUuid)) {
            feedback(client, "The family graph refuses to bend that far.", ChatFormatting.RED);
            return;
        }
        if (graph.isBlocked(targetUuid)) {
            feedback(client, exactName + " is blocked from family proposals.", ChatFormatting.RED);
            return;
        }
        if (!confirmAdoptionCycle(client, type, targetUuid, exactName)) return;

        long now = System.currentTimeMillis();
        Proposal proposal = new Proposal(
            ProtocolCodec.randomId(),
            type,
            ownerUuid,
            ownerName,
            targetUuid,
            exactName,
            now,
            ProposalDirection.OUTGOING
        );
        graph.addPending(proposal);
        save();
        send(client, exactName, message(ProtocolAction.PROPOSE, proposal));

        String verb = type == RelationshipType.MARRIAGE ? "Marriage" : "Adoption";
        feedback(client, verb + " proposal sent to " + exactName + ".", ChatFormatting.GREEN);
    }

    public void accept(Minecraft client, String proposalId) {
        if ((proposalId == null || proposalId.isBlank()) && graph.incomingPending().size() > 1) {
            feedback(client, "You have multiple incoming proposals. Use /familyaccept <player or code>.",
                ChatFormatting.YELLOW);
            return;
        }
        Optional<Proposal> result = graph.incoming(proposalId);
        if (result.isEmpty()) {
            feedback(client, "No incoming proposal matches that player or code.", ChatFormatting.RED);
            return;
        }

        Proposal proposal = result.get();
        if (proposal.serverManaged) {
            resolveBackendProposal(client, proposal, true);
            return;
        }
        graph.accept(proposal);
        save();
        send(client, proposal.initiatorName, message(ProtocolAction.CONFIRM, proposal));
        feedback(client, acceptedText(proposal), ChatFormatting.GREEN);
    }

    public void reject(Minecraft client, String proposalId) {
        if ((proposalId == null || proposalId.isBlank()) && graph.incomingPending().size() > 1) {
            feedback(client, "You have multiple incoming proposals. Use /familydeny <player or code>.",
                ChatFormatting.YELLOW);
            return;
        }
        Optional<Proposal> result = graph.incoming(proposalId);
        if (result.isEmpty()) {
            feedback(client, "No incoming proposal matches that player or code.", ChatFormatting.RED);
            return;
        }

        Proposal proposal = result.get();
        if (proposal.serverManaged) {
            resolveBackendProposal(client, proposal, false);
            return;
        }
        graph.removePending(proposal.id);
        save();
        send(client, proposal.initiatorName, message(ProtocolAction.REJECT, proposal));
        feedback(client, "Proposal declined.", ChatFormatting.YELLOW);
    }

    public void endRelationship(Minecraft client, String playerName, RelationshipType type) {
        Optional<UUID> targetResult = resolvePlayer(client, playerName);
        if (targetResult.isEmpty()) {
            feedback(client, "No online or stored player named " + playerName + ".", ChatFormatting.RED);
            return;
        }

        UUID targetUuid = targetResult.get();
        Optional<Relationship> relationshipResult = graph.relationshipBetween(ownerUuid, targetUuid, type);
        if (relationshipResult.isEmpty()) {
            String relationshipName = type == RelationshipType.MARRIAGE ? "marriage" : "adoption relationship";
            feedback(client, "No recorded " + relationshipName + " with " + graph.displayName(targetUuid) + ".",
                ChatFormatting.RED);
            return;
        }

        Relationship relationship = relationshipResult.get();
        String targetName = graph.displayName(targetUuid);
        if (relationship.serverManaged) {
            endBackendRelationship(client, relationship, targetName);
            return;
        }
        ProtocolAction action = type == RelationshipType.MARRIAGE
            ? ProtocolAction.DIVORCE
            : ProtocolAction.DISOWN;
        ProtocolMessage message = new ProtocolMessage(
            action,
            type,
            relationship.id,
            ownerUuid,
            ownerName,
            targetUuid,
            targetName,
            System.currentTimeMillis()
        );

        graph.removeRelationship(relationship.id, ownerUuid, targetUuid, type);
        save();

        Optional<PlayerInfo> onlineTarget = onlinePlayer(client, targetName);
        if (onlineTarget.isPresent()) {
            String currentName = onlineTarget.get().getProfile().name();
            send(client, currentName, message);
            feedback(client, endedText(type, currentName), ChatFormatting.YELLOW);
        } else {
            feedback(client, endedText(type, targetName) + " They are offline, so only your local record was updated.",
                ChatFormatting.YELLOW);
        }
    }

    private void proposeThroughBackend(Minecraft client, String targetName, RelationshipType type) {
        FamilyApiClient active = api;
        if (active == null) {
            feedback(client, "Cloud sync is not configured.", ChatFormatting.RED);
            return;
        }

        CompletableFuture<Proposal> request = authorized(client, token -> active.resolvePlayer(token, targetName)
            .thenCompose(player -> {
                if (!confirmAdoptionCycle(client, type, player.uuid, player.name)) {
                    return CompletableFuture.failedFuture(new CycleWarningShown());
                }
                return active.createProposal(token, player.uuid, type);
            }));
        finish(client, request, proposal -> {
            proposal.serverManaged = true;
            graph.addPending(proposal);
            save();
            String noun = type == RelationshipType.MARRIAGE ? "Marriage" : "Adoption";
            feedback(client, noun + " proposal stored for " + proposal.targetName + ".", ChatFormatting.GREEN);
        });
    }

    private boolean confirmAdoptionCycle(
        Minecraft client,
        RelationshipType type,
        UUID targetUuid,
        String targetName
    ) {
        if (type != RelationshipType.ADOPTION || !graph.wouldCreateAdoptionCycle(ownerUuid, targetUuid)) return true;
        long now = System.currentTimeMillis();
        if (targetUuid.equals(cycleWarningTarget) && now <= cycleWarningExpiresAt) {
            cycleWarningTarget = null;
            cycleWarningExpiresAt = 0L;
            return true;
        }
        cycleWarningTarget = targetUuid;
        cycleWarningExpiresAt = now + 30_000L;
        feedback(client, "Adopting " + targetName + " creates an ancestry cycle. Repeat the command within 30 seconds to continue.",
            ChatFormatting.YELLOW);
        return false;
    }

    private void resolveBackendProposal(Minecraft client, Proposal proposal, boolean accept) {
        FamilyApiClient active = api;
        if (active == null) {
            feedback(client, "This proposal belongs to cloud sync. Re-enable its backend first.", ChatFormatting.RED);
            return;
        }

        CompletableFuture<FamilyApiClient.ActionResult> request = authorized(
            client,
            token -> active.resolveProposal(token, proposal.id, accept)
        );
        finish(client, request, result -> {
            graph.removePending(proposal.id);
            save();
            feedback(client, accept ? acceptedText(proposal) : "Proposal declined.", accept
                ? ChatFormatting.GREEN
                : ChatFormatting.YELLOW);
            nextSyncAt = 0L;
            syncBackend(client, false);
        });
    }

    private void endBackendRelationship(Minecraft client, Relationship relationship, String targetName) {
        FamilyApiClient active = api;
        if (active == null) {
            feedback(client, "This relationship belongs to cloud sync. Re-enable its backend first.", ChatFormatting.RED);
            return;
        }

        CompletableFuture<FamilyApiClient.ActionResult> request = authorized(
            client,
            token -> active.endRelationship(token, relationship.id)
        );
        finish(client, request, result -> {
            graph.removeRelationship(relationship.id, ownerUuid, relationship.fromUuid.equals(ownerUuid)
                ? relationship.toUuid
                : relationship.fromUuid, relationship.type);
            save();
            feedback(client, endedText(relationship.type, targetName), ChatFormatting.YELLOW);
            nextSyncAt = 0L;
        });
    }

    private void syncBackend(Minecraft client, boolean announce) {
        FamilyApiClient active = api;
        if (active == null || syncInFlight) return;
        syncInFlight = true;
        nextSyncAt = System.currentTimeMillis() + 15_000L;

        authorized(client, active::state).whenComplete((state, error) -> client.execute(() -> {
            syncInFlight = false;
            if (api != active) return;
            if (error != null) {
                backendOnline = false;
                long now = System.currentTimeMillis();
                nextSyncAt = now + 60_000L;
                if (announce || now - lastErrorAt >= 60_000L) {
                    lastErrorAt = now;
                    feedback(client, "Cloud sync failed: " + errorMessage(error), ChatFormatting.RED);
                }
                return;
            }

            try {
                applyServerState(client, state);
                backendOnline = true;
                if (announce) feedback(client, "Cloud sync connected.", ChatFormatting.GREEN);
            } catch (RuntimeException exception) {
                backendOnline = false;
                feedback(client, "Cloud sync returned invalid family data.", ChatFormatting.RED);
            }
        }));
    }

    private void applyServerState(Minecraft client, FamilyData state) {
        graph.replaceServerState(state);
        save();
        int newlyAnnounced = 0;
        for (Proposal proposal : graph.pending()) {
            if (!proposal.serverManaged || proposal.direction != ProposalDirection.INCOMING
                || !announcedIncoming.add(proposal.id)) {
                continue;
            }
            newlyAnnounced++;
            String action = proposal.type == RelationshipType.MARRIAGE
                ? "wants to marry you"
                : "wants to adopt you";
            feedback(client, proposal.initiatorName + " " + action + ".", ChatFormatting.LIGHT_PURPLE);
            feedback(client, proposalActionHint(proposal), ChatFormatting.YELLOW);
        }
        if (newlyAnnounced > 0) {
            feedback(client, "Open /family and choose Pending to respond with buttons.", ChatFormatting.GREEN);
        }
        if (!versionWarningShown && state.minimumClientVersion != null && !state.minimumClientVersion.isBlank()
            && compareVersions(FamilyApiClient.MOD_VERSION, state.minimumClientVersion) < 0) {
            versionWarningShown = true;
            feedback(client, "This cloud service requires Cursed Marriage " + state.minimumClientVersion + " or newer.",
                ChatFormatting.RED);
        }
    }

    private synchronized CompletableFuture<String> ensureToken(Minecraft client) {
        if (!backendConfigured()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Cloud sync is not configured."));
        }
        if (backendSettings.hasUsableToken(System.currentTimeMillis())) {
            return CompletableFuture.completedFuture(backendSettings.token);
        }
        if (authentication != null) return authentication;

        FamilyApiClient active = api;
        CompletableFuture<String> started = active.challenge(ownerUuid, ownerName)
            .thenCompose(challenge -> client.getProfileKeyPairManager().prepareKeyPair()
                .thenCombine(active.signedProfileProperty(ownerUuid), (keyPair, profileProperty) -> keyPair
                    .map(pair -> createKeyProof(challenge, pair, profileProperty))
                    .orElseThrow(() -> new CompletionException(
                        new IllegalStateException("Minecraft did not provide a signed profile key."))))
                .thenCompose(proof -> active.complete(challenge.challengeId, proof)))
            .thenApply(session -> {
                synchronized (this) {
                    if (api != active) {
                        throw new CompletionException(new IllegalStateException("The cloud backend changed during login."));
                    }
                    backendSettings.token = session.token;
                    backendSettings.tokenExpiresAt = session.expiresAt;
                    backendSettingsStore.save(backendSettings);
                }
                return session.token;
            });
        authentication = started;
        started.whenComplete((token, error) -> {
            synchronized (this) {
                if (authentication == started) authentication = null;
            }
        });
        return started;
    }

    private static FamilyApiClient.ProfileKeyProof createKeyProof(
        FamilyApiClient.AuthChallenge challenge,
        ProfileKeyPair keyPair,
        FamilyApiClient.SignedProfileProperty profileProperty
    ) {
        try {
            byte[] payload = ("CMF-AUTH-1\n" + challenge.challengeId + "\n" + challenge.serverId)
                .getBytes(StandardCharsets.UTF_8);
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(keyPair.privateKey());
            signature.update(payload);

            var certificate = keyPair.publicKey().data();
            Base64.Encoder encoder = Base64.getEncoder();
            return new FamilyApiClient.ProfileKeyProof(
                certificate.expiresAt().toEpochMilli(),
                encoder.encodeToString(certificate.key().getEncoded()),
                encoder.encodeToString(certificate.keySignature()),
                encoder.encodeToString(signature.sign()),
                profileProperty.value(),
                profileProperty.signature()
            );
        } catch (Exception exception) {
            throw new CompletionException("Could not sign the cloud authentication challenge.", exception);
        }
    }

    private <T> CompletableFuture<T> authorized(
        Minecraft client,
        Function<String, CompletableFuture<T>> request
    ) {
        CompletableFuture<CompletableFuture<T>> attempted = ensureToken(client)
            .thenCompose(request)
            .handle((value, error) -> {
                if (error == null) return CompletableFuture.completedFuture(value);
                Throwable cause = unwrap(error);
                if (cause instanceof FamilyApiClient.ApiException apiError && apiError.status() == 401) {
                    clearBackendToken();
                    return ensureToken(client).thenCompose(request);
                }
                return CompletableFuture.failedFuture(cause);
            });
        return attempted.thenCompose(Function.identity());
    }

    private synchronized void clearBackendToken() {
        backendSettings.clearToken();
        backendSettingsStore.save(backendSettings);
    }

    private <T> void finish(Minecraft client, CompletableFuture<T> request, Consumer<T> onSuccess) {
        request.whenComplete((value, error) -> client.execute(() -> {
            if (error != null) {
                if (unwrap(error) instanceof CycleWarningShown) return;
                feedback(client, errorMessage(error), ChatFormatting.RED);
                return;
            }
            onSuccess.accept(value);
        }));
    }

    private static String errorMessage(Throwable error) {
        Throwable cause = unwrap(error);
        String message = cause.getMessage();
        return message == null || message.isBlank() ? cause.getClass().getSimpleName() : message;
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof java.util.concurrent.ExecutionException)
            && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    public boolean receive(Minecraft client, String renderedMessage, UUID verifiedSender) {
        Optional<ProtocolMessage> decoded = ProtocolCodec.decodeFrom(renderedMessage);
        if (decoded.isEmpty()) return false;

        ProtocolMessage message = decoded.get();
        UUID expectedSender = switch (message.action()) {
            case PROPOSE, DIVORCE, DISOWN -> message.initiatorUuid();
            case CONFIRM, REJECT -> message.targetUuid();
        };
        if (verifiedSender != null && !verifiedSender.equals(expectedSender)) {
            return false;
        }
        if (graph.isBlocked(expectedSender)) return true;

        return switch (message.action()) {
            case PROPOSE -> receiveProposal(client, message);
            case CONFIRM -> receiveConfirmation(client, message);
            case REJECT -> receiveRejection(client, message);
            case DIVORCE, DISOWN -> receiveTermination(client, message);
        };
    }

    public void showPending(Minecraft client) {
        if (graph.pending().isEmpty()) {
            feedback(client, "No pending family proposals.", ChatFormatting.GRAY);
            return;
        }
        feedback(client, "Pending family proposals:", ChatFormatting.GOLD);
        for (Proposal proposal : graph.pending()) {
            String direction = proposal.direction == ProposalDirection.INCOMING ? "from" : "to";
            String other = proposal.direction == ProposalDirection.INCOMING
                ? proposal.initiatorName
                : proposal.targetName;
            String type = proposal.type.name().toLowerCase(Locale.ROOT);
            feedback(client, proposal.id.substring(0, 8) + " · " + type + " " + direction + " " + other,
                ChatFormatting.YELLOW);
        }
        int incomingCount = graph.incomingPending().size();
        if (incomingCount == 1) {
            feedback(client, "Quick actions: /familyaccept or /familydeny", ChatFormatting.GREEN);
        } else if (incomingCount > 1) {
            feedback(client, "Use /familyaccept <player or code> or /familydeny <player or code>.",
                ChatFormatting.GRAY);
        }
    }

    private boolean receiveProposal(Minecraft client, ProtocolMessage message) {
        if (ownerUuid.equals(message.initiatorUuid())) {
            return graph.outgoing(message.id())
                .filter(proposal -> sameProposal(proposal, message))
                .isPresent();
        }
        if (!ownerUuid.equals(message.targetUuid())) return false;
        if (tooOld(message.createdAt())) return true;

        Proposal proposal = proposal(message, ProposalDirection.INCOMING);
        if (!graph.addPending(proposal)) return true;
        save();

        String action = message.type() == RelationshipType.MARRIAGE
            ? "wants to marry you"
            : "wants to adopt you";
        feedback(client, message.initiatorName() + " " + action + ".", ChatFormatting.LIGHT_PURPLE);
        feedback(client, proposalActionHint(proposal), ChatFormatting.YELLOW);
        return true;
    }

    private String proposalActionHint(Proposal proposal) {
        String selector = graph.incomingPending().size() == 1 ? "" : " " + shortId(proposal.id);
        return "Accept: /familyaccept" + selector + "  Decline: /familydeny" + selector;
    }

    private boolean receiveConfirmation(Minecraft client, ProtocolMessage message) {
        if (ownerUuid.equals(message.targetUuid())) return true;
        if (!ownerUuid.equals(message.initiatorUuid())) return false;
        Optional<Proposal> result = graph.outgoing(message.id());
        if (result.isEmpty()) return true;

        Proposal proposal = result.get();
        if (!sameProposal(proposal, message)) return true;
        graph.accept(proposal);
        save();
        feedback(client, acceptedText(proposal), ChatFormatting.GREEN);
        return true;
    }

    private boolean receiveRejection(Minecraft client, ProtocolMessage message) {
        if (ownerUuid.equals(message.targetUuid())) return true;
        if (!ownerUuid.equals(message.initiatorUuid())) return false;
        Optional<Proposal> result = graph.outgoing(message.id());
        if (result.isEmpty()) return true;
        if (!sameProposal(result.get(), message)) return true;

        graph.removePending(message.id());
        save();
        feedback(client, message.targetName() + " declined your proposal.", ChatFormatting.YELLOW);
        return true;
    }

    private boolean receiveTermination(Minecraft client, ProtocolMessage message) {
        if (ownerUuid.equals(message.initiatorUuid())) return true;
        if (!ownerUuid.equals(message.targetUuid())) return false;
        if (tooOld(message.createdAt())) return true;

        RelationshipType expectedType = message.action() == ProtocolAction.DIVORCE
            ? RelationshipType.MARRIAGE
            : RelationshipType.ADOPTION;
        if (message.type() != expectedType) return true;

        boolean removed = graph.removeRelationship(
            message.id(),
            message.initiatorUuid(),
            message.targetUuid(),
            message.type()
        );
        if (removed) {
            save();
            feedback(client, endedByOtherText(message), ChatFormatting.YELLOW);
        }
        return true;
    }

    private Optional<PlayerInfo> onlinePlayer(Minecraft client, String name) {
        if (client.getConnection() == null) return Optional.empty();
        return client.getConnection().getOnlinePlayers().stream()
            .filter(info -> info.getProfile().name().equalsIgnoreCase(name))
            .findFirst();
    }

    private static ProtocolMessage message(ProtocolAction action, Proposal proposal) {
        return new ProtocolMessage(
            action,
            proposal.type,
            proposal.id,
            proposal.initiatorUuid,
            proposal.initiatorName,
            proposal.targetUuid,
            proposal.targetName,
            proposal.createdAt
        );
    }

    private static Proposal proposal(ProtocolMessage message, ProposalDirection direction) {
        return new Proposal(
            message.id(),
            message.type(),
            message.initiatorUuid(),
            message.initiatorName(),
            message.targetUuid(),
            message.targetName(),
            message.createdAt(),
            direction
        );
    }

    private static boolean sameProposal(Proposal proposal, ProtocolMessage message) {
        return proposal.type == message.type()
            && proposal.initiatorUuid.equals(message.initiatorUuid())
            && proposal.targetUuid.equals(message.targetUuid());
    }

    private static boolean tooOld(long createdAt) {
        long age = System.currentTimeMillis() - createdAt;
        return age < -60_000L || age > FamilyGraph.PROPOSAL_TTL_MILLIS;
    }

    private static String acceptedText(Proposal proposal) {
        if (proposal.type == RelationshipType.MARRIAGE) {
            String spouse = proposal.direction == ProposalDirection.INCOMING
                ? proposal.initiatorName
                : proposal.targetName;
            return "You and " + spouse + " are now spouses.";
        }
        return proposal.initiatorName + " is now a parent of " + proposal.targetName + ".";
    }

    private static String endedText(RelationshipType type, String otherName) {
        return type == RelationshipType.MARRIAGE
            ? "You divorced " + otherName + "."
            : "You ended your adoption relationship with " + otherName + ".";
    }

    private static String endedByOtherText(ProtocolMessage message) {
        return message.type() == RelationshipType.MARRIAGE
            ? message.initiatorName() + " divorced you."
            : message.initiatorName() + " ended your adoption relationship.";
    }

    private static String shortId(String id) {
        return id.substring(0, 8);
    }

    private static int compareVersions(String first, String second) {
        String[] left = first.split("\\.");
        String[] right = second.split("\\.");
        for (int index = 0; index < Math.max(left.length, right.length); index++) {
            int leftPart = index < left.length ? parseVersionPart(left[index]) : 0;
            int rightPart = index < right.length ? parseVersionPart(right[index]) : 0;
            int comparison = Integer.compare(leftPart, rightPart);
            if (comparison != 0) return comparison;
        }
        return 0;
    }

    private static int parseVersionPart(String value) {
        try {
            return Integer.parseInt(value.replaceAll("[^0-9].*$", ""));
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static final class CycleWarningShown extends RuntimeException {
    }

    private static void send(Minecraft client, String playerName, ProtocolMessage message) {
        if (client.getConnection() != null) {
            client.getConnection().sendCommand("msg " + playerName + " " + ProtocolCodec.encode(message));
        }
    }

    private static void feedback(Minecraft client, String message, ChatFormatting color) {
        if (client.player != null) {
            client.player.sendSystemMessage(Component.literal("[Family] " + message).withStyle(color));
        }
    }

    private void save() {
        store.save(graph);
    }
}
