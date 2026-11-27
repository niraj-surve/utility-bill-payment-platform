package com.billpay.identity.internal;

import com.billpay.shared.ApiException;
import com.billpay.shared.ErrorCode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Who may call what. Default is deny: every endpoint needs a signed-in user unless listed here
 * as public. There are no server-side sessions; each request proves who it is with a token.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver errors) throws Exception {
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/api/v1/auth/register").permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // CSRF attacks ride on cookies the browser sends automatically. The API is called
                // with a bearer token instead, which a malicious site cannot attach.
                .csrf(csrf -> csrf.disable())
                .httpBasic(basic -> basic.disable())
                .formLogin(form -> form.disable())
                // Send security errors through the shared error handler, so a 401 or 403 has the
                // same problem format (code, trace_id) as every other error.
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, cause) -> errors.resolveException(
                                request, response, null,
                                new ApiException(ErrorCode.UNAUTHENTICATED, "Sign in to continue.")))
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
}
