package com.billpay.identity.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Who may call what. Default is deny: every endpoint needs a signed-in user unless listed here
 * as public. Each endpoint then states which roles may call it with
 * {@code @PreAuthorize("hasRole('CUSTOMER')")}, next to its own code in its own module.
 * There are no server-side sessions; each request proves who it is with a token.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
@EnableConfigurationProperties({JwtProperties.class, RefreshTokenProperties.class, LoginProtectionProperties.class})
class SecurityConfiguration {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, AccessTokens accessTokens,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors) throws Exception {
        AuthenticationEntryPoint unauthenticated = (request, response, cause) -> errors.resolveException(
                request, response, null, new ApiException(ErrorCode.UNAUTHENTICATED, "Sign in to continue."));
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh").permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        // Razorpay calls this without a token; the HMAC signature protects it instead.
                        .requestMatchers(HttpMethod.POST, "/api/v1/webhooks/gateway/razorpay").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/webhooks/billers/*").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                // Read "Authorization: Bearer <token>" on every request and check it with AccessTokens.
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.decoder(accessTokens).jwtAuthenticationConverter(roleFromToken()))
                        .authenticationEntryPoint(unauthenticated))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // CSRF attacks ride on cookies the browser sends automatically. The API is called
                // with a bearer token instead, which a malicious site cannot attach.
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                // Send security errors through the shared error handler, so a 401 or 403 has the
                // same problem format (code, trace_id) as every other error.
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler((request, response, cause) -> errors.resolveException(
                                request, response, null,
                                new ApiException(ErrorCode.FORBIDDEN, "Your role cannot do this."))));
        return http.build();
    }

    /**
     * Argon2id with the Security Design's starting parameters: 19 MiB of memory, 2 iterations,
     * 1 lane, a 16-byte random salt and a 32-byte hash. The memory cost makes guessing passwords
     * with graphics cards slow and expensive.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return new Argon2PasswordEncoder(16, 32, 1, 19 * 1024, 2);
    }

    @Bean
    AccessTokens accessTokens(JwtProperties properties, Clock clock) {
        return new AccessTokens(JwtKeys.load(properties), properties.issuer(), properties.accessTokenTtl(), clock);
    }

    /** The token's "role" claim becomes Spring's ROLE_CUSTOMER (etc.), used by hasRole(...) above. */
    private static JwtAuthenticationConverter roleFromToken() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("role");
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return converter;
    }
}
