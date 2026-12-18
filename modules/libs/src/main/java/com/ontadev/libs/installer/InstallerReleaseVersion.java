package com.ontadev.libs.installer;

import java.math.BigInteger;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class InstallerReleaseVersion {
    private static final String NUMBER = "(0|[1-9][0-9]*)";
    private static final String IDENTIFIERS = "[0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*";
    private static final Pattern VERSION = Pattern.compile(
            "[vV]?" + NUMBER + "(?:\\." + NUMBER + ")?(?:\\." + NUMBER + ")?"
                    + "(?:-(" + IDENTIFIERS + "))?(?:\\+" + IDENTIFIERS + ")?");
    private static final Pattern EDITION = Pattern.compile("(^|[-.])(free|pro)(?=$|[-.])", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMERIC = Pattern.compile("[0-9]+");

    private InstallerReleaseVersion() {
    }

    static boolean isNewer(String installed, String offered) {
        var current = parse(installed);
        var candidate = parse(offered);
        return current != null && candidate != null && current.edition.equals(candidate.edition)
                && compare(candidate, current) > 0;
    }

    private static Version parse(String input) {
        if (input == null || input.length() > 80) return null;
        var match = VERSION.matcher(input);
        if (!match.matches()) return null;

        var major = number(match.group(1));
        var minor = number(match.group(2));
        var patch = number(match.group(3));
        String pre = match.group(4);
        String edition = "";
        if (pre != null) {
            var qualifier = EDITION.matcher(pre);
            if (qualifier.find()) {
                edition = qualifier.group(2).toLowerCase(Locale.ROOT);
                int start = qualifier.start();
                int end = qualifier.end();
                pre = start == 0 ? (end == pre.length() ? "" : pre.substring(end + 1))
                        : pre.substring(0, start) + pre.substring(end);
                if (qualifier.find() || EDITION.matcher(pre).find()) return null;
            }
        }
        List<String> prerelease = pre == null || pre.isEmpty() ? List.of() : List.of(pre.split("\\.", -1));
        for (String id : prerelease) {
            if (id.isEmpty() || (numeric(id) && id.length() > 1 && id.charAt(0) == '0')) return null;
        }
        return new Version(List.of(major, minor, patch), prerelease, edition);
    }

    private static BigInteger number(String value) {
        return value == null ? BigInteger.ZERO : new BigInteger(value);
    }

    private static boolean numeric(String value) {
        return NUMERIC.matcher(value).matches();
    }

    private static int compare(Version left, Version right) {
        for (int i = 0; i < left.core.size(); i++) {
            int order = left.core.get(i).compareTo(right.core.get(i));
            if (order != 0) return order;
        }
        if (left.pre.isEmpty() || right.pre.isEmpty()) {
            return Boolean.compare(left.pre.isEmpty(), right.pre.isEmpty());
        }
        for (int i = 0; i < Math.min(left.pre.size(), right.pre.size()); i++) {
            String a = left.pre.get(i);
            String b = right.pre.get(i);
            boolean an = numeric(a);
            boolean bn = numeric(b);
            int order = an && bn ? number(a).compareTo(number(b)) : an != bn ? Boolean.compare(bn, an) : a.compareTo(b);
            if (order != 0) return order;
        }
        return Integer.compare(left.pre.size(), right.pre.size());
    }

    private static final class Version {
        final List<BigInteger> core;
        final List<String> pre;
        final String edition;

        Version(List<BigInteger> core, List<String> pre, String edition) {
            this.core = core;
            this.pre = pre;
            this.edition = edition;
        }
    }
}
