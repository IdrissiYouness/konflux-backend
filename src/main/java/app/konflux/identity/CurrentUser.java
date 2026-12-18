package app.konflux.identity;

import java.util.UUID;

public record CurrentUser(UUID id, String clerkUserId, String displayName, String avatarUrl, String timeZone) {}
