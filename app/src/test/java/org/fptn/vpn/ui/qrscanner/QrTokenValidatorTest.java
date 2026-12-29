package com.foxnet.app.ui.qrscanner;

import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import static org.junit.Assert.assertEquals;
import static com.foxnet.app.ui.qrscanner.QrTokenValidator.Status.*;

public class QrTokenValidatorTest {
    private static final String SERVER = "{\"name\":\"Test\",\"host\":\"example.invalid\",\"port\":443}";
    // Base64(Brotli(JSON)), generated from synthetic normal and censored server entries.
    private static final String COMPRESSED =
            "G+IAYJwFdjsy7bz5wfqToxiNgWwu9dGfDE/9HMO1KvgodhJTmqh0goNOlhkdnVvIREKLsL0QCQYcbs5M"
            + "KCZnRU99eN0oSrJz3gApSDAcLQCdzMITvGPFp4nHbQYY5pG5CibFw2WVSKh79KVlb5hrl8fPclNiOq0y/rc/KNr8W7uVaAM=";

    private static String token(String prefix, String json) {
        return prefix + Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }
    private static String json(String servers) {
        return "{\"username\":\"test\",\"password\":\"not-a-real-password\",\"servers\":" + servers + "}";
    }
    @Test public void acceptsPlainAndLegacy() {
        assertEquals(VALID, QrTokenValidator.validate(token("fptn:", json("[" + SERVER + "]"))));
        assertEquals(VALID, QrTokenValidator.validate(token("fptn://", json("[" + SERVER + "]"))));
    }
    @Test public void acceptsEitherCompressedPrefixWithIdenticalPayload() {
        for (String prefix : new String[]{"nfxb:", "fptnb:"}) {
            assertEquals(VALID, QrTokenValidator.validate(prefix + COMPRESSED));
            assertEquals(VALID, QrTokenValidator.validate("  " + prefix + "\n" + COMPRESSED + "  "));
        }
    }

    @Test public void rejectsPlainJsonAndDamagedCompressedTokens() {
        for (String prefix : new String[]{"nfxb:", "fptnb:"}) {
            assertEquals(DAMAGED, QrTokenValidator.validate(token(prefix, json("[" + SERVER + "]"))));
            assertEquals(DAMAGED, QrTokenValidator.validate(prefix));
            assertEquals(DAMAGED, QrTokenValidator.validate(prefix + "%%%"));
            assertEquals(DAMAGED, QrTokenValidator.validate(prefix + COMPRESSED.substring(0, 40)));
            assertEquals(DAMAGED, QrTokenValidator.validate(prefix + "fptnb:" + COMPRESSED));
            assertEquals(DAMAGED, QrTokenValidator.validate(prefix + "A".repeat(4096)));
        }
        assertEquals(WRONG_FORMAT, QrTokenValidator.validate("xnfxb:" + COMPRESSED));
        assertEquals(WRONG_FORMAT, QrTokenValidator.validate(COMPRESSED));
    }

    @Test public void reportsEmptyServersAfterDecompression() {
        String empty = "G08A4IzTFfMjhHUPym2pX60iC/p1g70WTRadPtiAA/eAW2QQ2Pn8bEj1uVYDgzjyAWyI2QL3axoTS+lq7XiVis4=";
        assertEquals(EMPTY_SERVERS, QrTokenValidator.validate("nfxb:" + empty));
        assertEquals(EMPTY_SERVERS, QrTokenValidator.validate("fptnb:" + empty));
    }

    @Test public void enforcesDecodedQrLimitForBothSchemes() {
        // Valid synthetic JSON with an extra field of 262145 repeated characters.
        String large = "W+8ABMBx4Jzd4kODoJXEtsnxhJxyKom0Bdo8CeTL5Dy8u8jfPAoSituCL6XVuh0diFzqzLBY7gSeHgz/"
                + "tiQ8CGrf1vxBol/6RJDOLREgMArj1+tmlAcLOBMybUF3nLnLUxb0z0i7nubYT4qVUjGtqWffyDjUPbgBcGjOa65"
                + "n3zlCmyqIxv8f/iXDSt9ZFpMqvpXo694PoBUa";
        assertEquals(DAMAGED, QrTokenValidator.validate("nfxb:" + large));
        assertEquals(DAMAGED, QrTokenValidator.validate("fptnb:" + large));
    }

    @Test public void acceptsCensoredOnly() {
        assertEquals(VALID, QrTokenValidator.validate(token("fptn:", "{\"username\":\"u\",\"password\":\"p\",\"censored_zone_servers\":[" + SERVER + "]}")));
    }
    @Test public void rejectsForeignQr() {
        assertEquals(WRONG_FORMAT, QrTokenValidator.validate("https://example.invalid"));
        assertEquals(WRONG_FORMAT, QrTokenValidator.validate("hello"));
    }
    @Test public void rejectsBrokenPayload() {
        assertEquals(DAMAGED, QrTokenValidator.validate("fptn:"));
        assertEquals(DAMAGED, QrTokenValidator.validate("fptnb:12345"));
        assertEquals(DAMAGED, QrTokenValidator.validate("fptn:%%%"));
        assertEquals(DAMAGED, QrTokenValidator.validate(token("fptn:", "not json")));
    }
    @Test public void rejectsEmptyServers() {
        assertEquals(EMPTY_SERVERS, QrTokenValidator.validate(token("fptn:", json("[]"))));
    }
    @Test public void rejectsBadCredentialsAndPorts() {
        assertEquals(DAMAGED, QrTokenValidator.validate(token("fptn:", "{\"username\":\"\",\"password\":\"p\",\"servers\":[" + SERVER + "]}")));
        assertEquals(DAMAGED, QrTokenValidator.validate(token("fptn:", json("[" + SERVER.replace("443", "65536") + "]"))));
    }
    @Test public void boundsInput() {
        assertEquals(DAMAGED, QrTokenValidator.validate("fptn:" + "A".repeat(4096)));
    }
}
