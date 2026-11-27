package com.billpay.identity.internal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Ed25519 key pair that signs and verifies access tokens. The private key lives in a secret
 * file outside Git (Security Design: Signing keys); Java 25 reads Ed25519 keys natively.
 *
 * @param keyId short fingerprint of the public key, sent as the token's {@code kid} header so a
 *              new key can be introduced later while tokens signed with the old one still verify
 */
record JwtKeys(PrivateKey privateKey, PublicKey publicKey, String keyId) {

    private static final Logger log = LoggerFactory.getLogger(JwtKeys.class);

    static JwtKeys load(JwtProperties properties) {
        if (isSet(properties.privateKeyFile()) && isSet(properties.publicKeyFile())) {
            PrivateKey privateKey = readPrivateKey(resolve(properties.privateKeyFile()));
            PublicKey publicKey = readPublicKey(resolve(properties.publicKeyFile()));
            return checked(privateKey, publicKey);
        }
        if (properties.ephemeralKeys()) {
            log.warn("Using a throwaway JWT key pair: tokens stop working when the app restarts. Tests only.");
            KeyPair pair = generate();
            return checked(pair.getPrivate(), pair.getPublic());
        }
        throw new IllegalStateException("""
                No JWT signing key configured. Set JWT_PRIVATE_KEY_FILE and JWT_PUBLIC_KEY_FILE \
                (for local runs: run infra/scripts/generate-jwt-keys.sh and copy the two lines from \
                .env.example into .env).""");
    }

    static KeyPair generate() {
        try {
            return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Fails start-up if the two files are not a matching pair, rather than failing every sign-in. */
    static JwtKeys checked(PrivateKey privateKey, PublicKey publicKey) {
        try {
            byte[] probe = "billpay-key-check".getBytes(StandardCharsets.UTF_8);
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signature = signer.sign();

            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(probe);
            if (!verifier.verify(signature)) {
                throw new IllegalStateException("The JWT private and public key files do not belong together.");
            }

            byte[] digest = MessageDigest.getInstance("SHA-256").digest(publicKey.getEncoded());
            String keyId = Base64.getUrlEncoder().withoutPadding().encodeToString(digest).substring(0, 16);
            return new JwtKeys(privateKey, publicKey, keyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The JWT keys are not usable Ed25519 keys.", e);
        }
    }

    /**
     * A relative path is tried from the current folder, then from its parent. The app starts from
     * the repo root or from backend/ (IntelliJ, mvn -pl backend), and paths in .env are relative
     * to the repo root.
     */
    private static Path resolve(String file) {
        Path path = Path.of(file);
        if (path.isAbsolute() || Files.exists(path)) {
            return path;
        }
        Path fromParent = Path.of("..").resolve(path).normalize();
        if (Files.exists(fromParent)) {
            return fromParent;
        }
        throw new IllegalStateException("JWT key file not found: " + file);
    }

    private static PrivateKey readPrivateKey(Path file) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(pemBytes(file)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Not an Ed25519 private key (PKCS#8 PEM): " + file, e);
        }
    }

    private static PublicKey readPublicKey(Path file) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(pemBytes(file)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Not an Ed25519 public key (X.509 PEM): " + file, e);
        }
    }

    private static byte[] pemBytes(Path file) {
        try {
            String base64 = Files.readString(file).lines()
                    .filter(line -> !line.startsWith("-----"))
                    .reduce("", String::concat);
            return Base64.getDecoder().decode(base64.strip());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isSet(String value) {
        return value != null && !value.isBlank();
    }
}
