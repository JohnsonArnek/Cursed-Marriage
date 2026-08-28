package dev.cursedmarriage.client.backend;

public final class BackendSettings {
    public String backendUrl = "";
    public String token = "";
    public long tokenExpiresAt;

    public boolean configured() {
        return backendUrl != null && !backendUrl.isBlank();
    }

    public boolean hasUsableToken(long now) {
        return token != null && !token.isBlank() && tokenExpiresAt > now + 60_000L;
    }

    public void clearToken() {
        token = "";
        tokenExpiresAt = 0L;
    }
}
