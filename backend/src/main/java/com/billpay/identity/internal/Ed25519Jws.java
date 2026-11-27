package com.billpay.identity.internal;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.JWSVerifier;
import com.nimbusds.jose.jca.JCAContext;
import com.nimbusds.jose.util.Base64URL;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Set;

/**
 * Connects the Nimbus JWT library to Java's built-in Ed25519. Nimbus's own Ed25519 classes need
 * Google Tink as an extra dependency; Java 25 already implements the algorithm, so these two
 * small adapters are all that is needed. Nimbus still does the JWT encoding and parsing.
 */
final class Ed25519Jws {

    static final JWSAlgorithm ALGORITHM = JWSAlgorithm.EdDSA;

    private Ed25519Jws() {
    }

    static final class Signer implements JWSSigner {
        private final PrivateKey key;
        private final JCAContext jca = new JCAContext();

        Signer(PrivateKey key) {
            this.key = key;
        }

        @Override
        public Base64URL sign(JWSHeader header, byte[] signingInput) throws JOSEException {
            if (!ALGORITHM.equals(header.getAlgorithm())) {
                throw new JOSEException("Only EdDSA is supported");
            }
            try {
                Signature signature = Signature.getInstance("Ed25519");
                signature.initSign(key);
                signature.update(signingInput);
                return Base64URL.encode(signature.sign());
            } catch (GeneralSecurityException e) {
                throw new JOSEException("Signing failed", e);
            }
        }

        @Override
        public Set<JWSAlgorithm> supportedJWSAlgorithms() {
            return Set.of(ALGORITHM);
        }

        @Override
        public JCAContext getJCAContext() {
            return jca;
        }
    }

    static final class Verifier implements JWSVerifier {
        private final PublicKey key;
        private final JCAContext jca = new JCAContext();

        Verifier(PublicKey key) {
            this.key = key;
        }

        @Override
        public boolean verify(JWSHeader header, byte[] signedContent, Base64URL signature) throws JOSEException {
            if (!ALGORITHM.equals(header.getAlgorithm())) {
                return false;   // never let the token choose a weaker algorithm (or "none")
            }
            try {
                Signature verifier = Signature.getInstance("Ed25519");
                verifier.initVerify(key);
                verifier.update(signedContent);
                return verifier.verify(signature.decode());
            } catch (GeneralSecurityException e) {
                return false;
            }
        }

        @Override
        public Set<JWSAlgorithm> supportedJWSAlgorithms() {
            return Set.of(ALGORITHM);
        }

        @Override
        public JCAContext getJCAContext() {
            return jca;
        }
    }
}
