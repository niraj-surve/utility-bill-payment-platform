package com.billpay.mockbillers;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Stand-in for real billers, which need regulated onboarding. One small app serves three
 * route groups (electricity, water, broadband) that deliberately differ in format and
 * behaviour, plus an admin route for failure injection. It is reachable only on the
 * internal Docker network and is never part of the platform itself.
 */
@SpringBootApplication
public class MockBillersApplication {

    public static void main(String[] args) {
        SpringApplication.run(MockBillersApplication.class, args);
    }
}
