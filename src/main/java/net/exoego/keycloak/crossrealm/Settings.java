package net.exoego.keycloak.crossrealm;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

record Settings(Set<String> excludedRealmIds, int maxCandidates) {

    static final int DEFAULT_MAX_CANDIDATES = 10;

    static Settings of(String excludedRealmIds, String maxCandidates) {
        Set<String> excluded = Arrays.stream((excludedRealmIds == null ? "" : excludedRealmIds).split(","))
                .map(String::strip)
                .filter(id -> !id.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
        return new Settings(excluded, parseMaxCandidates(maxCandidates));
    }

    private static int parseMaxCandidates(String value) {
        if (value == null) {
            return DEFAULT_MAX_CANDIDATES;
        }
        int max;
        try {
            max = Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            max = 0;
        }
        if (max >= 1) {
            return max;
        }
        throw new IllegalArgumentException("The setting " + DefaultCandidateLookupFactory.MAX_CANDIDATES
                + " must be a whole number of 1 or more, but it is \"" + DefaultCandidateLookupFactory.visible(value) + "\".");
    }
}
