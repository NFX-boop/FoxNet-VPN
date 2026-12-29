package com.foxnet.app.utils.token;

/** Single format table for paste, QR preflight and import. */
public enum TokenPrefix {
    NFXB("nfxb:", true),
    FPTNB("fptnb:", true),
    LEGACY_URI("fptn://", false), // Match before the shorter plain prefix.
    PLAIN("fptn:", false),
    RAW("", false);

    private final String prefix;
    private final boolean compressed;

    TokenPrefix(String prefix, boolean compressed) {
        this.prefix = prefix;
        this.compressed = compressed;
    }

    /** Only the original parser allows unprefixed Base64. */
    public static TokenPrefix detect(String token) {
        for (TokenPrefix format : values()) {
            if (token.startsWith(format.prefix)) return format;
        }
        return RAW;
    }

    public boolean isCompressed() {
        return compressed;
    }

    public String payload(String token) {
        return token.substring(prefix.length());
    }
}
