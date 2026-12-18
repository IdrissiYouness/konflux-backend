package app.konflux.identity;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserService {
    private final JdbcTemplate jdbc;

    public UserService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public CurrentUser resolve(Jwt jwt) {
        String clerkId = jwt.getSubject();
        if (clerkId == null || clerkId.isBlank()) throw new IllegalArgumentException("Token subject is required");
        String displayName = jwt.getClaimAsString("name");
        if (displayName == null || displayName.isBlank()) {
            String first = jwt.getClaimAsString("given_name");
            String last = jwt.getClaimAsString("family_name");
            displayName = ((first == null ? "" : first) + " " + (last == null ? "" : last)).trim();
        }
        if (displayName.isBlank()) displayName = "Konflux member";
        String avatarUrl = jwt.getClaimAsString("picture");
        String finalDisplayName = displayName;
        return jdbc.queryForObject("""
                INSERT INTO users (clerk_user_id, display_name, avatar_url)
                VALUES (?, ?, ?)
                ON CONFLICT (clerk_user_id) DO UPDATE SET display_name = EXCLUDED.display_name,
                    avatar_url = COALESCE(EXCLUDED.avatar_url, users.avatar_url), updated_at = now()
                RETURNING id, clerk_user_id, display_name, avatar_url, time_zone
                """, (rs, row) -> new CurrentUser(rs.getObject("id", UUID.class), rs.getString("clerk_user_id"),
                rs.getString("display_name"), rs.getString("avatar_url"), rs.getString("time_zone")), clerkId, finalDisplayName, avatarUrl);
    }
}
