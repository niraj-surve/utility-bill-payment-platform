package com.billpay.shared;

import java.security.SecureRandom;
import java.util.UUID;

/**
 * Generates primary keys. The Database Design asks for UUIDv7: the first 48 bits are the
 * current time in milliseconds, so new ids sort after older ones and B-tree indexes stay
 * compact. The remaining 74 bits are random, so ids cannot be guessed.
 */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    public static UUID newId() {
        byte[] random = new byte[10];
        RANDOM.nextBytes(random);
        long millis = System.currentTimeMillis();

        long randA = ((random[0] & 0x0FL) << 8) | (random[1] & 0xFFL);    // 12 random bits
        long msb = (millis << 16) | (0x7L << 12) | randA;                  // time | version 7 | rand_a

        long randB = 0;
        for (int i = 2; i < 10; i++) {
            randB = (randB << 8) | (random[i] & 0xFFL);
        }
        long lsb = (randB & 0x3FFF_FFFF_FFFF_FFFFL) | 0x8000_0000_0000_0000L; // variant 10 | rand_b

        return new UUID(msb, lsb);
    }
}
