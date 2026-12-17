package com.insightflow.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.insightflow.auth.JwtService;
import com.insightflow.user.User;
import com.insightflow.user.UserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import com.insightflow.common.GlobalExceptionHandler;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local-h2")
class SecurityChecksTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Value("${insightflow.jwt.secret}")
    private String jwtSecret;

    private User user;
    private String validToken;

    @BeforeEach
    void setUp() {
        userRepository.deleteAll();
        user = userRepository.save(
                new User("sec-checks@example.com", passwordEncoder.encode("SecretPass123!"), "Security User"));
        validToken = jwtService.generateToken(user);
    }

    @Test
    void expiredAndTamperedJwtTokensAreRejectedWith401() throws Exception {
        SecretKey key = Keys.hmacShaKeyFor(jwtSecret.getBytes(StandardCharsets.UTF_8));
        String expiredToken = Jwts.builder()
                .subject(user.getId().toString())
                .claim("email", user.getEmail())
                .issuedAt(new Date(System.currentTimeMillis() - 120_000))
                .expiration(new Date(System.currentTimeMillis() - 60_000))
                .signWith(key)
                .compact();

        mockMvc.perform(get("/api/v1/datasets")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        // Tamper with payload/signature segment
        String tamperedToken = validToken.substring(0, validToken.length() - 6) + "XXXXXX";
        mockMvc.perform(get("/api/v1/datasets")
                        .header("Authorization", "Bearer " + tamperedToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    @Test
    void corsAllowsConfiguredOriginAndNeverAllowsDisallowedOrigin() throws Exception {
        // Allowed origin receives explicit ACAO header on preflight and API request
        mockMvc.perform(options("/api/v1/datasets")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));

        // Disallowed origin never receives Access-Control-Allow-Origin
        mockMvc.perform(get("/api/v1/health")
                        .header("Origin", "https://evil.example"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void mvcExceptionHandlersReturnConsistent400_404_405EnvelopesAndRejectPathTraversalIds() throws Exception {
        // Missing multipart part ("file") -> 400 VALIDATION_ERROR (not 500)
        MockMultipartFile wrongPart = new MockMultipartFile(
                "wrongName", "data.csv", "text/csv", "a,b\n1,2\n".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/datasets")
                        .file(wrongPart)
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Wrong HTTP method -> 405 METHOD_NOT_ALLOWED (not 500)
        mockMvc.perform(delete("/api/v1/auth/login")
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));

        // Unknown route -> 404 NOT_FOUND (not 500)
        mockMvc.perform(get("/api/v1/does-not-exist")
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // Non-existent valid UUID -> 404 NOT_FOUND
        mockMvc.perform(get("/api/v1/datasets/" + UUID.randomUUID())
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));

        // Malformed non-UUID ID segment -> cleanly rejected with 400 VALIDATION_ERROR
        mockMvc.perform(get("/api/v1/datasets/not-a-uuid")
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Encoded path-traversal URI -> rejected by Spring Security StrictHttpFirewall before MVC routing (400)
        // or by MVC/validation (400/404), never 500 and never disclosing filesystem contents
        var traversalResult = mockMvc.perform(
                        get(URI.create("/api/v1/datasets/%2e%2e%2f%2e%2e%2fetc%2fpasswd"))
                                .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isBadRequest())
                .andReturn();
        org.junit.jupiter.api.Assertions.assertNull(
                traversalResult.getResolvedException(),
                "Spring Security HttpFirewall rejects encoded traversal sequences before MVC routing");
        org.junit.jupiter.api.Assertions.assertFalse(
                traversalResult.getResponse().getContentAsString().contains("root:"),
                "Encoded traversal path must never disclose filesystem contents");
    }

    @RestController
    static class RequiredParamProbeController {
        @GetMapping("/api/v1/test-probe/required-param")
        String requireParam(@RequestParam String datasetKey) {
            return datasetKey;
        }
    }

    @Test
    void missingRequiredRequestParameterReturns400ApiErrorEnvelope() throws Exception {
        // Production endpoints currently declare optional/defaulted @RequestParam values, so we verify
        // GlobalExceptionHandler's MissingServletRequestParameterException handler against a test-scoped controller.
        MockMvc standaloneMvc = MockMvcBuilders.standaloneSetup(new RequiredParamProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        standaloneMvc.perform(get("/api/v1/test-probe/required-param"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.message").value("Missing required request parameter 'datasetKey'."))
                .andExpect(jsonPath("$.details").isArray())
                .andExpect(jsonPath("$.details").isEmpty());
    }

    @Test
    void rejectsWrongExtensionEmptyCsvAndPermitsSwaggerEndpoints() throws Exception {
        MockMultipartFile exeFile = new MockMultipartFile(
                "file", "payload.exe", "application/octet-stream", "MZ".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/datasets")
                        .file(exeFile)
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CSV"));

        MockMultipartFile emptyFile = new MockMultipartFile(
                "file", "empty.csv", "text/csv", new byte[0]);
        mockMvc.perform(multipart("/api/v1/datasets")
                        .file(emptyFile)
                        .header("Authorization", "Bearer " + validToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_CSV"));

        // Swagger / OpenAPI docs stay reachable cleanly
        mockMvc.perform(get("/v3/api-docs")
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists());
    }
}
