package dev.cursedmarriage.client.backend;

import com.google.gson.Gson;
import dev.cursedmarriage.model.FamilyData;
import dev.cursedmarriage.model.Proposal;
import dev.cursedmarriage.model.RelationshipType;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class FamilyApiClient {
    public static final String MOD_VERSION = "0.6.0";
    private static final Gson GSON = new Gson();
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(12);
    private static final String MOJANG_PROFILE_URL =
        "https://sessionserver.mojang.com/session/minecraft/profile/";

    private final HttpClient http;
    private final String baseUrl;

    public FamilyApiClient(String backendUrl) {
        this.baseUrl = normalizeBackendUrl(backendUrl);
        this.http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    public static String normalizeBackendUrl(String value) {
        String candidate = value == null ? "" : value.trim();
        while (candidate.endsWith("/")) candidate = candidate.substring(0, candidate.length() - 1);
        URI uri;
        try {
            uri = URI.create(candidate);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("That is not a valid backend URL.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        boolean localHttp = "http".equals(scheme)
            && ("localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host) || "::1".equals(host));
        if (host == null || !("https".equals(scheme) || localHttp)) {
            throw new IllegalArgumentException("Use an https:// URL (or localhost http:// for development).");
        }
        if (uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("The backend URL cannot contain a query or fragment.");
        }
        return candidate;
    }

    public CompletableFuture<AuthChallenge> challenge(UUID uuid, String name) {
        return request("POST", "/v1/auth/challenge", new ChallengeRequest(uuid.toString(), name), null,
            AuthChallenge.class);
    }

    public CompletableFuture<AuthSession> complete(String challengeId, ProfileKeyProof proof) {
        return request("POST", "/v1/auth/complete", new CompleteRequest(challengeId, proof), null, AuthSession.class);
    }

    public CompletableFuture<SignedProfileProperty> signedProfileProperty(UUID uuid) {
        String profileId = uuid.toString().replace("-", "");
        HttpRequest request = HttpRequest.newBuilder(URI.create(MOJANG_PROFILE_URL + profileId + "?unsigned=false"))
            .timeout(REQUEST_TIMEOUT)
            .header("Accept", "application/json")
            .header("User-Agent", "CursedMarriageMod/" + MOD_VERSION)
            .GET()
            .build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            .thenApply(response -> parseSignedProfileProperty(response, profileId));
    }

    public CompletableFuture<FamilyData> state(String token) {
        return request("GET", "/v1/state", null, token, FamilyData.class);
    }

    public CompletableFuture<ResolvedPlayer> resolvePlayer(String token, String name) {
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8);
        return request("GET", "/v1/players/resolve?name=" + encoded, null, token, ResolvedPlayer.class);
    }

    public CompletableFuture<Proposal> createProposal(
        String token,
        UUID targetUuid,
        RelationshipType type
    ) {
        return request("POST", "/v1/proposals", new ProposalRequest(targetUuid.toString(), type.name()), token,
            Proposal.class);
    }

    public CompletableFuture<ActionResult> resolveProposal(String token, String id, boolean accept) {
        String action = accept ? "accept" : "reject";
        return request("POST", "/v1/proposals/" + id + "/" + action, new EmptyBody(), token,
            ActionResult.class);
    }

    public CompletableFuture<ActionResult> endRelationship(String token, String id) {
        return request("DELETE", "/v1/relationships/" + id, null, token, ActionResult.class);
    }

    public CompletableFuture<Preferences> preferences(String token) {
        return request("GET", "/v1/preferences", null, token, Preferences.class);
    }

    public CompletableFuture<Preferences> updateVisibility(String token, String visibility) {
        return request("PUT", "/v1/preferences", new PreferencesRequest(visibility, null, null), token,
            Preferences.class);
    }

    public CompletableFuture<Preferences> updateRelationshipTerms(
        String token,
        String relationshipTerms,
        Map<String, String> customRelationshipTerms
    ) {
        return request("PUT", "/v1/preferences",
            new PreferencesRequest(null, relationshipTerms, customRelationshipTerms), token, Preferences.class);
    }

    public CompletableFuture<BlockResult> block(String token, UUID targetUuid) {
        return request("POST", "/v1/blocks", new BlockRequest(targetUuid.toString()), token, BlockResult.class);
    }

    public CompletableFuture<BlockResult> unblock(String token, UUID targetUuid) {
        return request("DELETE", "/v1/blocks/" + targetUuid, null, token, BlockResult.class);
    }

    public CompletableFuture<CloudExport> exportData(String token) {
        return request("GET", "/v1/data/export", null, token, CloudExport.class);
    }

    public CompletableFuture<ResetResult> resetData(String token) {
        return request("DELETE", "/v1/data?confirm=RESET", null, token, ResetResult.class);
    }

    private <T> CompletableFuture<T> request(
        String method,
        String path,
        Object body,
        String token,
        Class<T> responseType
    ) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
            .timeout(REQUEST_TIMEOUT)
            .header("Accept", "application/json")
            .header("User-Agent", "CursedMarriageMod/" + MOD_VERSION)
            .header("X-Cursed-Marriage-Version", MOD_VERSION);
        if (token != null && !token.isBlank()) builder.header("Authorization", "Bearer " + token);

        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofString(GSON.toJson(body), StandardCharsets.UTF_8));
        }

        return http.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            .thenApply(response -> parseResponse(response, responseType));
    }

    private static <T> T parseResponse(HttpResponse<String> response, Class<T> responseType) {
        if (response.statusCode() >= 200 && response.statusCode() < 300) {
            try {
                T value = GSON.fromJson(response.body(), responseType);
                if (value == null) throw new IllegalStateException("empty response");
                return value;
            } catch (RuntimeException exception) {
                throw new ApiException(response.statusCode(), "invalid_response", "The family service returned invalid data.");
            }
        }

        try {
            ErrorEnvelope envelope = GSON.fromJson(response.body(), ErrorEnvelope.class);
            if (envelope != null && envelope.error != null && envelope.error.message != null) {
                throw new ApiException(response.statusCode(), envelope.error.code, envelope.error.message);
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (RuntimeException ignored) {
        }
        throw new ApiException(response.statusCode(), "http_error", "The family service returned HTTP " + response.statusCode() + ".");
    }

    private static SignedProfileProperty parseSignedProfileProperty(
        HttpResponse<String> response,
        String expectedProfileId
    ) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Minecraft profile verification returned HTTP " + response.statusCode() + ".");
        }
        try {
            SignedProfileResponse profile = GSON.fromJson(response.body(), SignedProfileResponse.class);
            if (profile == null || profile.id == null || !profile.id.equalsIgnoreCase(expectedProfileId)
                || profile.properties == null) {
                throw new IllegalStateException("invalid profile response");
            }
            for (SignedProfileProperty property : profile.properties) {
                if (property != null && "textures".equals(property.name)
                    && property.value != null && !property.value.isBlank()
                    && property.signature != null && !property.signature.isBlank()) {
                    return property;
                }
            }
            throw new IllegalStateException("missing signed textures property");
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Minecraft did not provide a signed profile property.", exception);
        }
    }

    private record ChallengeRequest(String uuid, String name) {
    }

    private record CompleteRequest(String challengeId, ProfileKeyProof proof) {
    }

    private record ProposalRequest(String targetUuid, String type) {
    }

    private record EmptyBody() {
    }

    private record PreferencesRequest(
        String graphVisibility,
        String relationshipTerms,
        Map<String, String> customRelationshipTerms
    ) {
    }

    private record BlockRequest(String targetUuid) {
    }

    private static final class ErrorEnvelope {
        ErrorBody error;
    }

    private static final class ErrorBody {
        String code;
        String message;
    }

    private static final class SignedProfileResponse {
        String id;
        SignedProfileProperty[] properties;
    }

    public static final class AuthChallenge {
        public String challengeId;
        public String serverId;
        public long expiresAt;
    }

    public static final class AuthSession {
        public String token;
        public long expiresAt;
    }

    public record ProfileKeyProof(
        long expiresAt,
        String publicKey,
        String keySignature,
        String challengeSignature,
        String profilePropertyValue,
        String profilePropertySignature
    ) {
    }

    public static final class SignedProfileProperty {
        private String name;
        private String value;
        private String signature;

        public String value() {
            return value;
        }

        public String signature() {
            return signature;
        }
    }

    public static final class ResolvedPlayer {
        public UUID uuid;
        public String name;
        public long lastSeenAt;
    }

    public static final class ActionResult {
        public String id;
        public String status;
        public long resolvedAt;
        public long endedAt;
    }

    public static final class Preferences {
        public String graphVisibility;
        public String relationshipTerms;
        public Map<String, String> customRelationshipTerms;
        public List<BlockedPlayer> blockedPlayers;
    }

    public static final class BlockedPlayer {
        public UUID uuid;
        public String name;
    }

    public static final class BlockResult {
        public UUID uuid;
        public String name;
        public boolean blocked;
    }

    public static final class CloudExport {
        public long exportedAt;
        public Object player;
        public List<Object> relationships;
        public List<Object> proposals;
        public List<Object> blocks;
    }

    public static final class ResetResult {
        public boolean reset;
        public int endedRelationships;
        public long resetAt;
    }

    public static final class ApiException extends RuntimeException {
        private final int status;
        private final String code;

        public ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code == null ? "api_error" : code;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }
    }
}
