package de.themoep.resourcepacksplugin.core;

/*
 * ResourcepacksPlugins - core
 *
 * Licensed under the GNU GPL v3 (matches the parent project).
 */

/**
 * Parses user-friendly version-pattern strings into protocol-number ranges (inclusive).
 *
 * <p>Supported syntaxes:</p>
 * <ul>
 *   <li>Exact protocol number — {@code "770"} → range [770, 770]</li>
 *   <li>Protocol range — {@code "767-770"} → range [767, 770]</li>
 *   <li>Exact Minecraft version — {@code "1.21.10"} → range [pv, pv] where {@code pv = MinecraftVersion.parseVersion(...).getProtocolNumber()}</li>
 *   <li>Family wildcard — {@code "1.21.*"} → min/max protocol across all known versions in that family (incl. bare {@code "1.21"})</li>
 *   <li>Version range — {@code "1.20-1.21"}, {@code "1.21.4-1.21.10"} — each endpoint resolved exactly</li>
 *   <li>Wildcard endpoints — {@code "1.20.*-1.21.*"} — left uses min, right uses max</li>
 * </ul>
 *
 * <p>Returns {@link #EMPTY} when the pattern is syntactically valid but matched no entries known
 * to {@link MinecraftVersion} (e.g. a wildcard for a Minecraft major that hasn't been released).
 * Returns {@code null} when the pattern is malformed.</p>
 */
public final class VersionPatternParser {

    private VersionPatternParser() {}

    /** Sentinel returned by {@link #parse(String)} when the pattern was valid but matched no known versions. */
    public static final ProtocolRange EMPTY = new ProtocolRange(-1, -1);

    /**
     * An inclusive protocol-number range produced by a pattern parse.
     */
    public static final class ProtocolRange {
        private final int min;
        private final int max;

        public ProtocolRange(int min, int max) {
            this.min = min;
            this.max = max;
        }

        public int getMin() { return min; }
        public int getMax() { return max; }

        /** True when the range matched no known versions (sentinel {@link #EMPTY}). */
        public boolean isEmpty() { return min == -1 && max == -1; }

        @Override
        public String toString() {
            if (isEmpty()) return "ProtocolRange{empty}";
            return "ProtocolRange{" + min + "-" + max + "}";
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ProtocolRange)) return false;
            ProtocolRange other = (ProtocolRange) o;
            return min == other.min && max == other.max;
        }

        @Override
        public int hashCode() {
            return min * 31 + max;
        }
    }

    /**
     * Parse a version-pattern string into a protocol range.
     *
     * @param pattern The pattern; see class Javadoc for supported syntaxes.
     * @return The resolved range; {@link #EMPTY} if the pattern matched no known versions;
     *         {@code null} on malformed input.
     */
    public static ProtocolRange parse(String pattern) {
        if (pattern == null) return null;
        String p = pattern.trim();
        if (p.isEmpty()) return null;

        // Range FIRST so wildcards work as endpoints ("1.20.*-1.21.*").
        // Boundary dashes ("-770" / "770-") don't qualify as ranges and fall through.
        int dashIdx = p.indexOf('-');
        if (dashIdx > 0 && dashIdx < p.length() - 1) {
            String left = p.substring(0, dashIdx).trim();
            String right = p.substring(dashIdx + 1).trim();
            Integer lo = resolveRangeEndpoint(left, true);
            Integer hi = resolveRangeEndpoint(right, false);
            if (lo == null || hi == null) return null;
            return lo <= hi ? new ProtocolRange(lo, hi) : new ProtocolRange(hi, lo);
        }

        // Pure wildcard family: "X.*" or "X.Y.*"
        if (p.endsWith(".*")) {
            String prefix = p.substring(0, p.length() - 2);
            return matchFamily(prefix);
        }

        // Single value: exact version-string or raw protocol int.
        Integer proto = resolveSingle(p);
        if (proto == null) return null;
        return new ProtocolRange(proto, proto);
    }

    /**
     * Resolve a single token (raw protocol int OR Minecraft version string) to a protocol number.
     * @return the protocol number, or {@code null} if unresolvable.
     */
    private static Integer resolveSingle(String token) {
        // Raw integer (protocol number)
        try {
            return Integer.parseInt(token);
        } catch (NumberFormatException ignored) {}

        // Minecraft version string ("1.21.10")
        try {
            MinecraftVersion v = MinecraftVersion.parseVersion(token);
            if (v == MinecraftVersion.UNKNOWN) return null;
            return v.getProtocolNumber();
        } catch (IllegalArgumentException ignored) {}
        return null;
    }

    /**
     * Resolve one endpoint of a range. Wildcards expand to family ranges; left endpoint uses min,
     * right endpoint uses max. Non-wildcard endpoints resolve exactly.
     */
    private static Integer resolveRangeEndpoint(String token, boolean useMin) {
        if (token.endsWith(".*")) {
            ProtocolRange r = matchFamily(token.substring(0, token.length() - 2));
            if (r == null || r.isEmpty()) return null;
            return useMin ? r.getMin() : r.getMax();
        }
        return resolveSingle(token);
    }

    /**
     * Match all known Minecraft versions whose config string equals {@code prefix} or starts with
     * {@code prefix + "."}; return the min/max protocol numbers across those entries.
     * @return a {@link ProtocolRange}, or {@link #EMPTY} if nothing matched, or {@code null} if the prefix is empty.
     */
    private static ProtocolRange matchFamily(String prefix) {
        if (prefix == null || prefix.isEmpty()) return null;
        String prefixDot = prefix + ".";
        Integer min = null;
        Integer max = null;
        for (MinecraftVersion v : MinecraftVersion.values()) {
            if (v == MinecraftVersion.UNKNOWN) continue;
            String cfg = v.toConfigString();
            if (cfg.equals(prefix) || cfg.startsWith(prefixDot)) {
                int proto = v.getProtocolNumber();
                if (min == null || proto < min) min = proto;
                if (max == null || proto > max) max = proto;
            }
        }
        if (min == null) return EMPTY;
        return new ProtocolRange(min, max);
    }
}
