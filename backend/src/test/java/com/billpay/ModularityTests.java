package com.billpay;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/**
 * Fails the build when one module reaches into another module's internals or
 * creates a dependency cycle (ADR-002).
 */
class ModularityTests {

    private final ApplicationModules modules = ApplicationModules.of(BillPayApplication.class);

    @Test
    void moduleBoundariesAreRespected() {
        modules.verify();
    }
}
