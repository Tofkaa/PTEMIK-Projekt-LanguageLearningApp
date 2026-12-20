package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.response.CursorPage;
import com.languageapp.backend.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Function;

/**
 * Keyset traversal: inserts before an already visited boundary cannot shift later pages.
 * Cursors are query-bound positions, never authorization. Each query repeats its own scope predicate.
 * SQL fragments originate exclusively in server code; all request values are bound parameters.
 */
@Component
@RequiredArgsConstructor
public class CursorLists {
    private final NamedParameterJdbcTemplate jdbc;

    public record Row(UUID id, String key, String payload) {
    }

    public <T> CursorPage<T> page(String from, String where, String id, String key, String keyType,
            String payload, Map<String, Object> parameters, ListQuery query, Function<Row, T> mapper) {
        Map<String, Object> args = new HashMap<>(parameters);
        String scope = digest(
                from + where + key + new TreeMap<>(parameters) + query.q() + query.state() + query.direction());
        String boundary = "";
        if (query.cursor() != null && !query.cursor().isBlank()) {
            try {
                String[] parts = new String(Base64.getUrlDecoder().decode(query.cursor()),
                        StandardCharsets.UTF_8).split("\n", -1);
                if (parts.length != 3 || !parts[0].equals(scope)) throw new IllegalArgumentException();
                UUID position = UUID.fromString(parts[2]);
                String value = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
                if (keyType.equals("timestamptz")) java.time.Instant.parse(value);
                if (keyType.equals("integer")) Integer.parseInt(value);
                if (keyType.equals("uuid")) UUID.fromString(value);
                args.put("afterKey", value);
                args.put("afterId", position);
                boundary = " and (" + key + "," + id + ") " + (query.direction().equals("ASC") ? ">" : "<")
                        + " (cast(:afterKey as " + keyType + "),:afterId)";
            } catch (RuntimeException invalid) {
                throw new BadRequestException("A lapozás megváltozott vagy érvénytelen. Indítsd újra a listát.");
            }
        }
        args.put("pageLimit", query.limit() + 1);
        var rows = jdbc.query("select " + id + " as page_id, " + key + " as page_key, " + payload + " as payload from "
                        + from + " where " + where + boundary + " order by " + key + " " + query.direction() + ", " + id + " "
                        + query.direction() + " limit :pageLimit", args,
                (rs, n) -> new Row(rs.getObject("page_id", UUID.class), keyType.equals("timestamptz")
                        ? rs.getTimestamp("page_key").toInstant().toString() : rs.getString("page_key"),
                        rs.getString("payload")));
        boolean more = rows.size() > query.limit();
        var visible = rows.subList(0, Math.min(query.limit(), rows.size()));
        String next = null;
        if (more) {
            Row last = visible.getLast();
            String position = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(last.key().getBytes(StandardCharsets.UTF_8));
            next = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString((scope + "\n" + position + "\n" + last.id()).getBytes(StandardCharsets.UTF_8));
        }
        return new CursorPage<>(visible.stream().map(mapper).toList(), next, more);
    }

    private static String digest(String scope) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(scope.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
