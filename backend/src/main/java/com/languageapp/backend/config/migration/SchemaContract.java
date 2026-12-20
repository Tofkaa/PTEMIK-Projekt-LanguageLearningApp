package com.languageapp.backend.config.migration;

import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.util.*;

/**
 * Immutable, metadata-only R24 adoption contract. Never infers ownership or edits application rows.
 */
public final class SchemaContract {
    private final ObjectMapper json;
    private final JsonNode expected;
    private final JsonNode current;
    private final JsonNode deparseVariants;
    private final JsonNode currentDeparseVariants;
    private final String catalogSql;
    private final String baselineDescription;
    private static final Map<String, String> LEGACY_DEFAULTS = Map.of(
            "achievements.is_active", "true", "classroom_assignments.allow_dictionary", "true",
            "classroom_assignments.allow_latesubmission", "true", "courses.course_id", "gen_random_uuid()",
            "courses.is_active", "true", "email_change_tokens.id", "gen_random_uuid()",
            "assignment_accommodations.extra_minutes", "0", "assignment_accommodations.unlimited", "false",
            "users.auth_provider", "'LOCAL'::character varying");

    public SchemaContract(ObjectMapper json) {
        this.json = json;
        try {
            byte[] contract = new ClassPathResource("db/baseline/r24-v1-contract.json").getContentAsByteArray();
            byte[] schema = new ClassPathResource("db/migration/V1__application_schema.sql").getContentAsByteArray();
            byte[] variants = new ClassPathResource("db/baseline/r24-v1-deparse-variants.json").getContentAsByteArray();
            expected = json.readTree(contract);
            current = json.readTree(new ClassPathResource("db/schema/current-contract.json").getContentAsByteArray());
            deparseVariants = json.readTree(variants);
            currentDeparseVariants = json.readTree(
                    new ClassPathResource("db/schema/current-deparse-variants.json").getContentAsByteArray());
            catalogSql = new ClassPathResource("db/baseline/catalog-query.sql").getContentAsString(
                    StandardCharsets.UTF_8);
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(lines(contract));
            digest.update(lines(schema));
            digest.update(lines(variants));
            baselineDescription = "Verified R24 v1 " + HexFormat.of().formatHex(digest.digest());
        } catch (Exception invalid) {
            throw new IllegalStateException("Packaged migration contract is unavailable", invalid);
        }
    }

    public String baselineDescription() {
        return baselineDescription;
    }

    public void verify(Connection connection, boolean adopting) throws java.sql.SQLException {
        JsonNode actual;
        String oldZone, oldPath;
        try (var statement = connection.createStatement(); var result = statement.executeQuery(
                "select current_setting('TimeZone'),current_setting('search_path')")) {
            result.next();
            oldZone = result.getString(1);
            oldPath = result.getString(2);
        }
        try {
            setting(connection, "TimeZone", "UTC");
            setting(connection, "search_path", "public");
            try (var statement = connection.createStatement()) {
                statement.setQueryTimeout(10);
                try (var result = statement.executeQuery(catalogSql)) {
                    result.next();
                    actual = json.readTree(result.getString(1));
                }
            }
        } finally {
            setting(connection, "TimeZone", oldZone);
            setting(connection, "search_path", oldPath);
        }
        JsonNode required = adopting ? expected : current;
        Map<String, JsonNode> columns = index(actual.path("columns"), "column");
        for (var column : required.path("columns")) {
            String key = key(column, "column");
            var current = columns.get(key);
            require(current != null && current.path("type").equals(column.path("type")) &&
                    current.path("nullable").equals(column.path("nullable")), "column " + key);
            String wanted = nullable(column, "default"), found = nullable(current, "default");
            require(Objects.equals(wanted, found) ||
                    adopting && wanted == null && Objects.equals(LEGACY_DEFAULTS.get(key), found), "default " + key);
        }
        var constraints = nodes(actual.path("constraints"));
        require(actual.path("role_checks").asInt() == 1 && constraints.stream().anyMatch(
                row -> row.path("table").asText().equals("users") &&
                        row.path("name").asText().equals("users_role_check")), "user-role checks");
        for (var constraint : required.path("constraints")) {
            String table = constraint.path("table").asText(), name = constraint.path("name").asText();
            boolean found = constraints.stream().anyMatch(row -> table.equals(row.path("table").asText()) &&
                    matches("constraints", constraint, row, adopting) && row.path("valid").asBoolean());
            if (!found && table.equals("email_change_tokens") && constraint.path("type").asText().equals("f")) {
                String cascading = normalize(constraint.path("definition").asText() + " ON DELETE CASCADE");
                found = constraints.stream().anyMatch(
                        row -> table.equals(row.path("table").asText()) && sql(row).equals(cascading) &&
                                row.path("valid").asBoolean());
            }
            if (!found && adopting && name.equals("users_auth_provider_check"))
                found = constraints.stream().noneMatch(
                        row -> table.equals(row.path("table").asText()) && name.equals(row.path("name").asText()));
            require(found, "constraint " + table + "." + name);
        }
        // These optional historical constraints are owned by V2; never silently accept another predicate.
        for (var row : constraints) {
            String name = row.path("name").asText();
            if (name.equals("assignment_accommodations_extra_minutes_check"))
                require(sql(row).equals(normalize("CHECK ((extra_minutes >= 0))")) && row.path("valid").asBoolean(),
                        "accommodation bounds");
            if (name.equals("fk_email_change_user")) require(sql(row).equals(
                    normalize("FOREIGN KEY (user_id) REFERENCES users(user_id) ON DELETE CASCADE")) &&
                    row.path("valid").asBoolean(), "email-change ownership");
        }
        var indexes = nodes(actual.path("indexes"));
        for (var wanted : required.path("indexes")) {
            String name = wanted.path("name").asText();
            boolean managed = name.startsWith("idx_") || name.startsWith("uk_r");
            require(indexes.stream().anyMatch(row -> row.path("table").equals(wanted.path("table"))
                    && (!managed || name.equals(row.path("name").asText())) &&
                    matches("indexes", wanted, row, adopting) && row.path("valid").asBoolean()), "index " + name);
        }
        for (String kind : List.of("functions", "triggers")) {
            var current = index(actual.path(kind), "name");
            for (var wanted : required.path(kind)) {
                var found = current.get(key(wanted, "name"));
                require(found != null && matches(kind, wanted, found, adopting), kind + " " + key(wanted, "name"));
            }
        }
    }

    private static void setting(Connection connection, String key, String value) throws java.sql.SQLException {
        try (var statement = connection.prepareStatement("select set_config(?,?,false)")) {
            statement.setString(1, key);
            statement.setString(2, value);
            statement.execute();
        }
    }

    private boolean matches(String kind, JsonNode wanted, JsonNode actual, boolean adopting) {
        String found = definition(kind, actual.path("definition").asText());
        String required = definition(kind, wanted.path("definition").asText());
        if (found.equals(required)) return true;
        // pg_dump/restore can move the varchar-to-text cast from an array to its elements.
        // Current-schema variants must never broaden the immutable R24 adoption contract.
        if (!adopting) {
            var variants = currentDeparseVariants.path(kind).path(key(wanted, "name"));
            var currentDefinition = index(current.path(kind), "name").get(key(wanted, "name"));
            if (currentDefinition != null &&
                    required.equals(definition(kind, currentDefinition.path("definition").asText())))
                for (var variant : variants) if (found.equals(definition(kind, variant.asText()))) return true;
        }
        JsonNode initial = index(expected.path(kind), "name").get(key(wanted, "name"));
        JsonNode alternative = deparseVariants.path(kind).path(key(wanted, "name"));
        Set<String> reviewed = new HashSet<>();
        if (initial != null) reviewed.add(definition(kind, initial.path("definition").asText()));
        if (alternative.isString()) reviewed.add(definition(kind, alternative.asText()));
        return reviewed.contains(required) && reviewed.contains(found);
    }

    private static String definition(String kind, String sql) {
        if (kind.equals("indexes")) return normalize(sql.replaceFirst("^CREATE (UNIQUE )?INDEX \\S+ ", "$1"));
        if (kind.equals("functions")) return sql.replace("\r\n", "\n").trim();
        return normalize(sql);
    }

    private static byte[] lines(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static String nullable(JsonNode node, String field) {
        return node.path(field).isNull() ? null : node.path(field).asText();
    }

    private static List<JsonNode> nodes(JsonNode array) {
        var result = new ArrayList<JsonNode>();
        if (array.isArray()) array.forEach(result::add);
        return result;
    }

    private static Map<String, JsonNode> index(JsonNode array, String field) {
        var result = new HashMap<String, JsonNode>();
        for (var row : nodes(array)) result.put(key(row, field), row);
        return result;
    }

    private static String key(JsonNode row, String field) {
        return row.path("table").asText("") + "." + row.path(field).asText();
    }

    private static String sql(JsonNode node) {
        return normalize(node.path("definition").asText());
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    private static void require(boolean valid, String object) {
        if (!valid) throw new IllegalStateException(
                "Database schema differs from the reviewed R24 contract: " + object +
                        ". Keep the backup and review the schema; automatic baseline/repair is refused.");
    }
}
