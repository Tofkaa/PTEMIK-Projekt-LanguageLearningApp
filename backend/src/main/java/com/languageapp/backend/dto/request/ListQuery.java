package com.languageapp.backend.dto.request;

import com.languageapp.backend.exception.BadRequestException;

/**
 * Explicit bounds and allowlisted ordering; no client SQL/property paths.
 */
public record ListQuery(String cursor, int limit, String q, String state, String direction) {
    public static ListQuery of(java.util.Map<String, String> params, String defaultDirection) {
        try {
            return new ListQuery(params.get("cursor"), Integer.parseInt(params.getOrDefault("limit", "25")),
                    params.get("q"), params.get("state"), params.getOrDefault("direction", defaultDirection));
        } catch (NumberFormatException invalid) {
            throw new BadRequestException("Érvénytelen oldalméret.");
        }
    }

    public ListQuery {
        q = q == null ? "" : q.strip();
        state = state == null ? "ALL" : state;
        direction = direction == null ? "ASC" : direction;
        if (limit < 1 || limit > 100 || q.length() > 100 || cursor != null && cursor.length() > 2048
                || !java.util.Set.of("ASC", "DESC").contains(direction))
            throw new BadRequestException(
                    "Érvénytelen lapozás: 1–100 elem, legfeljebb 100 karakteres keresés és ASC/DESC sorrend szükséges" +
                            ".");
    }

    public void states(String... allowed) {
        if (!java.util.Set.of(allowed).contains(state)) throw new BadRequestException("Érvénytelen listaszűrő.");
    }

    public String pattern() {
        return "%" + q.toLowerCase(java.util.Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") +
                "%";
    }
}
