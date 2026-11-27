package com.billpay;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.modulith.Modulithic;

/**
 * Entry point of the platform. Every direct sub-package of {@code com.billpay} is one
 * application module (see the architecture document, section 3). The same jar runs as
 * {@code api} or {@code worker}, chosen by Spring profile.
 */
@Modulithic(sharedModules = "shared")
@SpringBootApplication
public class BillPayApplication {

    public static void main(String[] args) {
        SpringApplication.run(BillPayApplication.class, args);
    }
}
