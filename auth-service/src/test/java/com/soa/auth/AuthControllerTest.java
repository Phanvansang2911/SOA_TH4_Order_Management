package com.soa.auth;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.time.Instant;
import java.util.Optional;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthControllerTest {
    private final UserRepository users = mock(UserRepository.class);
    private final TokenRepository tokens = mock(TokenRepository.class);
    private final AuthController auth = new AuthController(users, tokens);

    @Test
    void loginCreatesOpaqueBearerToken() {
        String password = UUID.randomUUID().toString();
        var account = new UserAccount("test@example.com", new BCryptPasswordEncoder().encode(password));
        when(users.findByEmail(account.email)).thenReturn(Optional.of(account));

        var response = auth.login(new AuthController.Credentials(account.email, password));
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        var body = (Map<?, ?>) response.getBody();
        assertThat(body.get("token_type")).isEqualTo("Bearer");
        assertThat((String) body.get("access_token")).isNotBlank();
        verify(tokens).save(argThat(token -> token.expiresAt.isAfter(Instant.now())
                && !token.tokenHash.equals(body.get("access_token"))));
    }

    @Test
    void missingUnknownAndExpiredTokensAreRejected() {
        assertThat(auth.verify(null).getStatusCode().value()).isEqualTo(401);
        assertThat(auth.verify("Bearer " + UUID.randomUUID()).getStatusCode().value()).isEqualTo(401);
        var expired = new LoginToken("hash", new UserAccount(), Instant.now().minusSeconds(60));
        when(tokens.findByTokenHash(anyString())).thenReturn(Optional.of(expired));
        assertThat(auth.verify("Bearer " + UUID.randomUUID()).getStatusCode().value()).isEqualTo(401);
    }
}
