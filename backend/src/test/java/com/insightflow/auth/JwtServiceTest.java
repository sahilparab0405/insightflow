package com.insightflow.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.insightflow.user.User;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class JwtServiceTest {

    private static final String SECRET =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    void generatesAndValidatesToken() {
        JwtService jwtService = new JwtService(SECRET, 3600000);
        User user = new User("alice@example.com", "hashed", "Alice");
        ReflectionTestUtils.setField(user, "id", 42L);

        String token = jwtService.generateToken(user);
        assertTrue(jwtService.isTokenValid(token));
        assertEquals(42L, jwtService.extractUserId(token));
    }

    @Test
    void rejectsTamperedOrExpiredToken() {
        JwtService jwtService = new JwtService(SECRET, 3600000);
        User user = new User("alice@example.com", "hashed", "Alice");
        ReflectionTestUtils.setField(user, "id", 7L);

        String token = jwtService.generateToken(user);
        String tampered = token.substring(0, token.length() - 2) + "xx";
        assertFalse(jwtService.isTokenValid(tampered));

        JwtService expiredJwtService = new JwtService(SECRET, -1000);
        String expiredToken = expiredJwtService.generateToken(user);
        assertFalse(jwtService.isTokenValid(expiredToken));
    }

    @Test
    void rejectsShortSecret() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short", 3600000));
    }
}
