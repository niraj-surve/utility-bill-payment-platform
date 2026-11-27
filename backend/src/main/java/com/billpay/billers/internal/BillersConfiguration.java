package com.billpay.billers.internal;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BillerConnectionProperties.class)
class BillersConfiguration {

    @Bean
    BillerCallExecutor billerCallExecutor(BillerConnectionProperties properties) {
        return new BillerCallExecutor(properties.resilience());
    }

    @Bean
    ElectricityAdapter electricityAdapter(BillerConnectionProperties properties) {
        BillerConnectionProperties.Connection connection = properties.connections().get(ElectricityAdapter.CODE);
        if (connection == null || connection.baseUrl() == null) {
            throw new IllegalStateException("Set billpay.billers.connections.MOCK_ELECTRICITY.base-url");
        }
        return new ElectricityAdapter(connection);
    }

    @Bean
    WaterAdapter waterAdapter(BillerConnectionProperties properties) {
        return new WaterAdapter(required(properties, WaterAdapter.CODE));
    }

    @Bean
    BroadbandAdapter broadbandAdapter(BillerConnectionProperties properties) {
        return new BroadbandAdapter(required(properties, BroadbandAdapter.CODE));
    }

    private static BillerConnectionProperties.Connection required(BillerConnectionProperties properties, String code) {
        BillerConnectionProperties.Connection connection = properties.connections().get(code);
        if (connection == null || connection.baseUrl() == null) {
            throw new IllegalStateException("Set billpay.billers.connections." + code + ".base-url");
        }
        return connection;
    }
}
