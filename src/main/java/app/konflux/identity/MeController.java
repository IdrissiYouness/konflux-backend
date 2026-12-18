package app.konflux.identity;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/me")
public class MeController {
    private final UserService userService;
    public MeController(UserService userService) { this.userService = userService; }

    @GetMapping
    public CurrentUser me(@AuthenticationPrincipal Jwt jwt) { return userService.resolve(jwt); }
}
