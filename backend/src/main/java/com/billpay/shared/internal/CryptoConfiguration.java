package com.billpay.shared.internal;

import com.billpay.shared.FieldEncryption;
import com.billpay.shared.SecretFiles;
import java.util.Base64;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Loads the data-encryption key and the blind-index key from secret files (Security Design:
 * Keys), each 32 random bytes in base64. Two separate keys: knowing one never helps with the other.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CryptoConfiguration.CryptoProperties.class)
class CryptoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(CryptoConfiguration.class);

    /**
     * @param dataKeyId          short name of the current data key, stored with every ciphertext
     * @param dataKeyFile        file with the AES-256 data-encryption key
     * @param blindIndexKeyFile  file with the HMAC key for blind indexes
     * @param ephemeralKeys      tests only: random keys at start-up instead of files
     */
    @ConfigurationProperties("billpay.crypto")
    record CryptoProperties(String dataKeyId, String dataKeyFile, String blindIndexKeyFile, boolean ephemeralKeys) {
    }

    record LoadedKeys(String dataKeyId, SecretKey dataKey, SecretKey blindIndexKey)
            implements FieldEncryption.KeyProvider {
    }

    @Bean
    FieldEncryption fieldEncryption(CryptoProperties properties) {
        return new FieldEncryption(load(properties));
    }

    private static LoadedKeys load(CryptoProperties properties) {
        if (SecretFiles.isSet(properties.dataKeyFile()) && SecretFiles.isSet(properties.blindIndexKeyFile())) {
            return new LoadedKeys(properties.dataKeyId(),
                    key(SecretFiles.read(properties.dataKeyFile()), "AES"),
                    key(SecretFiles.read(properties.blindIndexKeyFile()), "HmacSHA256"));
        }
        if (properties.ephemeralKeys()) {
            log.warn("Using throwaway encryption keys: encrypted data is unreadable after a restart. Tests only.");
            return new LoadedKeys("test", random("AES"), random("HmacSHA256"));
        }
        throw new IllegalStateException("""
                No encryption keys configured. Set DATA_KEY_FILE and BLIND_INDEX_KEY_FILE (for local runs: \
                run infra/scripts/generate-data-keys.sh and copy the lines from .env.example into .env).""");
    }

    private static SecretKey key(String base64, String algorithm) {
        byte[] bytes = Base64.getDecoder().decode(base64);
        if (bytes.length != 32) {
            throw new IllegalStateException("Encryption keys must be 32 bytes (256 bits), got " + bytes.length);
        }
        return new SecretKeySpec(bytes, algorithm);
    }

    private static SecretKey random(String algorithm) {
        try {
            KeyGenerator generator = KeyGenerator.getInstance(algorithm);
            generator.init(256);
            return generator.generateKey();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
