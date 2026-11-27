package com.billpay.mockbillers.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The failure-injection admin route. It exists only when mock.admin.enabled=true (the demo
 * profile) and needs the shared secret in X-Mock-Admin-Secret (Security Design: mock billers).
 */
@RestController
@ConditionalOnProperty(name = "mock.admin.enabled", havingValue = "true")
class AdminController {

    record SetBehaviour(Behaviours.Mode mode, Integer seconds) {
    }

    private final Behaviours behaviours;
    private final String secret;

    AdminController(Behaviours behaviours, org.springframework.core.env.Environment env) {
        this.behaviours = behaviours;
        this.secret = env.getRequiredProperty("mock.admin.secret");
    }

    @PostMapping("/admin/billers/{biller}/behaviour")
    ResponseEntity<?> set(@RequestHeader(name = "X-Mock-Admin-Secret", required = false) String given,
            @PathVariable String biller, @RequestBody SetBehaviour request) {
        if (!allowed(given)) {
            return ResponseEntity.status(401).body(Map.of("errorCode", "INVALID_ADMIN_SECRET"));
        }
        behaviours.set(biller, request.mode(), Duration.ofSeconds(request.seconds() == null ? 300 : request.seconds()));
        return ResponseEntity.ok(behaviours.all());
    }

    @DeleteMapping("/admin/billers/{biller}/behaviour")
    ResponseEntity<?> reset(@RequestHeader(name = "X-Mock-Admin-Secret", required = false) String given,
            @PathVariable String biller) {
        if (!allowed(given)) {
            return ResponseEntity.status(401).body(Map.of("errorCode", "INVALID_ADMIN_SECRET"));
        }
        behaviours.reset(biller);
        return ResponseEntity.ok(behaviours.all());
    }

    @GetMapping("/admin/billers/behaviour")
    ResponseEntity<?> list(@RequestHeader(name = "X-Mock-Admin-Secret", required = false) String given) {
        return allowed(given) ? ResponseEntity.ok(behaviours.all())
                : ResponseEntity.status(401).body(Map.of("errorCode", "INVALID_ADMIN_SECRET"));
    }

    private boolean allowed(String given) {
        return given != null && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8));
    }
}
