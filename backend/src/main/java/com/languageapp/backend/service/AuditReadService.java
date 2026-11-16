package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.response.CursorPage;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class AuditReadService {
    private static final int MAX_EXPORT_ROWS = 500;
    private static final int MAX_EXPORT_BYTES = 8 * 1024 * 1024;
    private static final String SUMMARY = """
            'eventId', e.event_id, 'occurredAt', e.occurred_at, 'actorId', e.actor_id, 'actorSystem', e.actor_system,
            'action', e.action, 'objectType', e.object_type, 'objectId', e.object_id, 'subjectId', e.subject_id, 'outcome', e.outcome
            """;
    private static final String DETAIL = "jsonb_build_object(" + SUMMARY
            + ", 'before', e.before_state, 'after', e.after_state, 'reason', e.reason)::text";

    private final CursorLists lists;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;
    private final UserRepository users;
    private final AuditTrail audit;
    private final Set<UUID> exporters;

    public AuditReadService(CursorLists lists, NamedParameterJdbcTemplate jdbc, ObjectMapper json,
                            UserRepository users, AuditTrail audit,
                            @Value("${app.audit.export-user-ids:}") String exporterIds) {
        this.lists = lists;
        this.jdbc = jdbc;
        this.json = json;
        this.users = users;
        this.audit = audit;
        exporters = Arrays.stream(exporterIds.split(",")).map(String::strip).filter(value -> !value.isEmpty())
                .map(UUID::fromString).collect(Collectors.toUnmodifiableSet());
    }

    @Transactional(readOnly = true, timeout = 10)
    public CursorPage<JsonNode> events(Map<String, String> params) {
        var filters = Filters.from(params);
        var query = ListQuery.of(params, "DESC");
        query.states("ALL");
        return lists.page("public.audit_events e", filters.where(), "e.event_id", "e.occurred_at", "timestamptz",
                "jsonb_build_object(" + SUMMARY + ")::text", filters.arguments(), query,
                row -> json.readTree(row.payload()));
    }

    @Transactional(readOnly = true, timeout = 10)
    public JsonNode detail(UUID eventId) {
        return jdbc.query("select " + DETAIL + " from public.audit_events e where e.event_id = :id", Map.of("id", eventId),
                        (row, index) -> json.readTree(row.getString(1))).stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Az auditesemény nem található."));
    }

    public record FilterOptions(List<String> actorSystem, List<String> action, List<String> objectType) {}

    @Transactional(readOnly = true, timeout = 10)
    public FilterOptions filterOptions() {
        return new FilterOptions(distinctCodes("actor_system"), distinctCodes("action"), distinctCodes("object_type"));
    }

    private List<String> distinctCodes(String column) {
        // Each column is a fixed identifier with a leading audit_events B-tree index.
        String sql = "select distinct " + column + " from public.audit_events where " + column
                + " is not null and " + column + " <> '' order by " + column + " limit 100";
        return jdbc.getJdbcTemplate().queryForList(sql, String.class);
    }

    public boolean canExport(String email) {
        return users.findByEmail(email).filter(this::hasExportAccess).isPresent();
    }

    private boolean hasExportAccess(User user) {
        return user.isActive() && user.isVerified() && user.getRole() == Role.ADMIN && exporters.contains(user.getUserId());
    }

    @Transactional(timeout = 15)
    public Export export(String email, Map<String, String> params) {
        var actor = users.findByEmail(email).filter(this::hasExportAccess)
                .orElseThrow(() -> new ForbiddenException("Az auditexporthoz külön jogosultság szükséges."));
        var filters = Filters.from(params);
        if (!filters.arguments().containsKey("from") || !filters.arguments().containsKey("until")) {
            throw new BadRequestException("Az exportáláshoz add meg az időszak elejét és végét.");
        }

        String sql = """
                with selected as materialized (
                    select e.occurred_at, e.event_id, %s as payload from public.audit_events e where %s
                    order by e.occurred_at, e.event_id limit %d
                ), size as (
                    select count(*) as row_count, coalesce(sum(octet_length(payload)), 0) as byte_count
                    from selected
                )
                select row_count, byte_count,
                       case when row_count <= %d and byte_count <= %d then (
                           select '[' || string_agg(payload, ',' order by occurred_at, event_id) || ']'
                           from selected
                       ) end
                from size
                """.formatted(DETAIL, filters.where(), MAX_EXPORT_ROWS + 1, MAX_EXPORT_ROWS, MAX_EXPORT_BYTES);
        List<JsonNode> events = jdbc.query(sql, filters.arguments(), rows -> {
            rows.next();
            if (rows.getInt(1) > MAX_EXPORT_ROWS || rows.getLong(2) > MAX_EXPORT_BYTES) {
                throw new BadRequestException("Túl nagy az auditexport. Szűkítsd az időszakot vagy a többi szűrőt.");
            }
            if (rows.getInt(1) == 0) return List.of();
            var exported = json.readTree(rows.getString(3));
            var result = new java.util.ArrayList<JsonNode>(rows.getInt(1));
            exported.forEach(result::add);
            return result;
        });
        var scope = new HashMap<String, Object>(filters.arguments());
        scope.put("count", events.size());
        audit.success(actor.getUserId(), "AUDIT_EXPORTED", "AUDIT_EXPORT", null, null, scope, null);
        return new Export(1, filters.arguments(), events);
    }

    public record Export(int formatVersion, Map<String, Object> filters, List<JsonNode> events) {}

    private record Filters(String where, Map<String, Object> arguments) {
        static Filters from(Map<String, String> params) {
            var conditions = new java.util.ArrayList<String>();
            var args = new HashMap<String, Object>();
            try {
                Instant from = date(params, "from");
                Instant until = date(params, "until");
                if (from != null && until != null && !from.isBefore(until)) {
                    throw new BadRequestException("Az időszak vége legyen később a kezdeténél.");
                }
                add(conditions, args, "from", from == null ? null : from.toString(), "e.occurred_at >= cast(:from as timestamptz)");
                add(conditions, args, "until", until == null ? null : until.toString(), "e.occurred_at < cast(:until as timestamptz)");
                add(conditions, args, "actorId", id(params, "actorId"), "e.actor_id = :actorId");
                add(conditions, args, "actorSystem", code(params, "actorSystem"), "strpos(lower(e.actor_system), lower(:actorSystem)) > 0");
                add(conditions, args, "action", code(params, "action"), "strpos(lower(e.action), lower(:action)) > 0");
                add(conditions, args, "objectType", code(params, "objectType"), "strpos(lower(e.object_type), lower(:objectType)) > 0");
                add(conditions, args, "objectId", id(params, "objectId"), "e.object_id = :objectId");
            } catch (IllegalArgumentException | DateTimeParseException invalid) {
                throw new BadRequestException("Érvénytelen dátum, azonosító vagy műveletkód az auditszűrőben.");
            }
            return new Filters(conditions.isEmpty() ? "true" : String.join(" and ", conditions), Map.copyOf(args));
        }

        private static void add(List<String> conditions, Map<String, Object> args, String name, Object value, String sql) {
            if (value != null) {
                conditions.add(sql);
                args.put(name, value);
            }
        }

        private static String value(Map<String, String> params, String name) {
            String value = params.getOrDefault(name, "").strip();
            return value.isEmpty() ? null : value;
        }

        private static Instant date(Map<String, String> params, String name) {
            String value = value(params, name);
            return value == null ? null : Instant.parse(value);
        }

        private static UUID id(Map<String, String> params, String name) {
            String value = value(params, name);
            if (value == null) return null;
            UUID id = UUID.fromString(value);
            if (!id.toString().equalsIgnoreCase(value)) throw new IllegalArgumentException();
            return id;
        }

        private static String code(Map<String, String> params, String name) {
            String value = value(params, name);
            if (value != null && !value.matches("[A-Za-z0-9_-]{1,100}")) throw new IllegalArgumentException();
            return value;
        }
    }
}
