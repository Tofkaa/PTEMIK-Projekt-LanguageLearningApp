package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ListQuery;
import com.languageapp.backend.dto.response.CursorPage;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class UserReportService {
    private static final Set<String> CATEGORIES = Set.of("BUG", "CONTENT", "ACCOUNT", "SUGGESTION", "OTHER");
    private static final Set<String> STATUSES = Set.of("DUE", "IN_PROGRESS", "DONE", "REJECTED");
    private final JdbcTemplate jdbc;
    private final CursorLists lists;
    private final ObjectMapper json;
    private final UserRepository users;
    private final AuditTrail audit;
    private final Clock clock;
    @Value("${app.support.contact-email:}")
    private String contactEmail;

    public record Create(String category, String title, String description, boolean emailExpected) {
    }

    public record Update(long version, String status, boolean emailReceived) {
    }

    public record Contact(String email) {
    }

    public record Report(UUID reportId, String reference, String emailSubject, String category, String title,
                         String description,
                         String status, boolean emailExpected, Instant emailReceivedAt, Instant createdAt,
                         Instant updatedAt,
                         long version, UUID reporterId, String reporterName, String reporterTag, String reporterEmail) {
    }

    public Contact contact() {
        String value = contactEmail == null ? "" : contactEmail.strip();
        return new Contact(value.matches("[A-Za-z0-9._%+\u002d]+@[A-Za-z0-9.\u002d]+\\.[A-Za-z]{2,}") ? value : null);
    }

    public static String reference(UUID id) {
        return "LA-" + id;
    }

    public static String subject(UUID id) {
        return "LanguageApp bejelentés [" + reference(id) + "]";
    }

    private User account(String email) {
        return users.findByEmail(email).filter(u -> u.isActive() && u.getRole() != Role.DELETED)
                .orElseThrow(() -> new ForbiddenException("A fiók nem érhető el."));
    }

    private User admin(String email) {
        return users.findByEmail(email).filter(u -> u.isActive() && u.getRole() == Role.ADMIN)
                .orElseThrow(() -> new ForbiddenException("Adminisztrátori jogosultság szükséges."));
    }

    private String title(String value) {
        if (value == null || value.isBlank() || value.length() > 120 ||
                value.codePoints().anyMatch(Character::isISOControl))
            throw new BadRequestException("A cím 1–120 karakteres egyszerű szöveg legyen.");
        return value.strip();
    }

    private String description(String value) {
        if (value == null || value.isBlank() || value.length() > 4000 ||
                value.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
            throw new BadRequestException("A leírás 1–4000 karakteres szöveg legyen.");
        return value.strip();
    }

    private String category(String value) {
        if (value == null || !CATEGORIES.contains(value))
            throw new BadRequestException("Válassz érvényes bejelentéskategóriát.");
        return value;
    }

    @Transactional(timeout = 10)
    public Report create(String email, Create request) {
        if (request == null) throw new BadRequestException("Hiányzó bejelentés.");
        String category = category(request.category()), title = title(request.title()), description = description(
                request.description());
        if (request.emailExpected() && contact().email() == null)
            throw new BadRequestException("E-mailes kiegészítés jelenleg nem választható.");
        var caller = account(email);
        var owner = users.findForLearningUpdate(caller.getUserId())
                .orElseThrow(() -> new ForbiddenException("A fiók nem érhető el."));
        if (!owner.isActive() || !Set.of(Role.STUDENT, Role.TEACHER).contains(owner.getRole()))
            throw new ForbiddenException("A fiók nem küldhet bejelentést.");
        Instant now = clock.instant();
        Timestamp last = jdbc.queryForObject("select max(created_at) from user_reports where reporter_id=?",
                Timestamp.class, owner.getUserId());
        if (last != null && last.toInstant().plusSeconds(30).isAfter(now))
            throw new TooManyRequestsException(Duration.between(now, last.toInstant().plusSeconds(30)).toSeconds() + 1);
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into user_reports(report_id,reporter_id,category,title,description,email_expected,created_at," +
                        "updated_at) values (?,?,?,?,?,?,?,?)",
                id, owner.getUserId(), category, title, description, request.emailExpected(), Timestamp.from(now),
                Timestamp.from(now));
        audit.success(owner.getUserId(), "USER_REPORT_CREATED", "USER_REPORT", id, null,
                Map.of("category", category, "status", "DUE", "emailExpected", request.emailExpected()),
                "USER_SUBMISSION");
        return get(owner.getUserId(), id, false);
    }

    @Transactional(readOnly = true, timeout = 10)
    public CursorPage<Report> mine(String email, ListQuery query) {
        query.states("ALL");
        var user = account(email);
        return lists.page("user_reports r", "r.reporter_id=:owner", "r.report_id", "r.created_at", "timestamptz",
                payload(false), Map.of("owner", user.getUserId()), query,
                row -> json.readValue(row.payload(), Report.class));
    }

    @Transactional(readOnly = true, timeout = 10)
    public Report mine(String email, UUID id) {
        return get(account(email).getUserId(), id, false);
    }

    @Transactional(readOnly = true, timeout = 10)
    public CursorPage<Report> adminList(String email, ListQuery query, String category) {
        admin(email);
        query.states("ALL", "DUE", "IN_PROGRESS", "DONE", "REJECTED");
        if (category == null || !"ALL".equals(category) && !CATEGORIES.contains(category))
            throw new BadRequestException("Érvénytelen kategória.");
        var args = new HashMap<String, Object>();
        args.put("state", query.state());
        args.put("category", category);
        args.put("search", query.pattern());
        UUID id = null;
        String q = query.q();
        try {
            id = UUID.fromString(q.toUpperCase(Locale.ROOT).startsWith("LA-") ? q.substring(3) : q);
        } catch (IllegalArgumentException ignored) {
        }
        args.put("idSearch", id != null);
        args.put("reportId", id == null ? new UUID(0, 0) : id);
        return lists.page("user_reports r join users u on u.user_id=r.reporter_id",
                "(:state='ALL' or r.status=:state) and (:category='ALL' or r.category=:category) and ((:idSearch=true" +
                        " and r.report_id=:reportId) or (:idSearch=false and (lower(r.title) like :search escape '!' " +
                        "or lower(u.name) like :search escape '!' or lower(u.email) like :search escape '!' or lower" +
                        "(u.name||'#'||coalesce(u.user_tag,'')) like :search escape '!')))",
                "r.report_id", "r.created_at", "timestamptz", payload(true), args, query,
                row -> json.readValue(row.payload(), Report.class));
    }

    @Transactional(readOnly = true, timeout = 10)
    public Report adminGet(String email, UUID id) {
        admin(email);
        return get(null, id, true);
    }

    @Transactional(readOnly = true, timeout = 10)
    public long openCount(String email) {
        admin(email);
        return jdbc.queryForObject("select count(*) from user_reports where status in ('DUE','IN_PROGRESS')",
                Long.class);
    }

    @Transactional(timeout = 10)
    public Report update(String email, UUID id, Update request) {
        var actor = admin(email);
        if (request == null || request.version() < 0 || request.status() == null ||
                !STATUSES.contains(request.status())) throw new BadRequestException("Érvénytelen állapotmódosítás.");
        var before = jdbc.query(
                        "select status,email_expected,email_received_at,version from user_reports where report_id=? " +
                                "for update",
                        (row, n) -> new State(row.getString(1), row.getBoolean(2),
                                row.getTimestamp(3) == null ? null : row.getTimestamp(3).toInstant(), row.getLong(4))
                        , id)
                .stream().findFirst().orElseThrow(() -> new ResourceNotFoundException("A bejelentés nem található."));
        if (before.version() != request.version())
            throw new ConflictException("A bejelentés közben megváltozott. Töltsd újra.");
        if (request.emailReceived() && !before.emailExpected())
            throw new BadRequestException("Ehhez a bejelentéshez nem jeleztek e-mailt.");
        Instant received = request.emailReceived() ?
                (before.emailReceivedAt() == null ? clock.instant() : before.emailReceivedAt()) : null;
        Instant now = clock.instant();
        jdbc.update(
                "update user_reports set status=?,email_received_at=?,updated_at=?,updated_by=?,version=version+1 " +
                        "where report_id=?",
                request.status(), received == null ? null : Timestamp.from(received), Timestamp.from(now),
                actor.getUserId(), id);
        audit.success(actor.getUserId(), "USER_REPORT_UPDATED", "USER_REPORT", id,
                state(before.status(), before.emailReceivedAt() != null), state(request.status(), received != null),
                "ADMIN_REVIEW");
        return get(null, id, true);
    }

    private Map<String, Object> state(String status, boolean received) {
        return Map.of("status", status, "emailReceived", received);
    }

    private record State(String status, boolean emailExpected, Instant emailReceivedAt, long version) {
    }

    private String payload(boolean admin) {
        return "jsonb_build_object('reportId',r.report_id,'reference','LA-'||r.report_id,'emailSubject','LanguageApp " +
                "bejelentés [LA-'||r.report_id||']',"
                +
                "'category',r.category,'title',r.title,'description',r.description,'status',r.status,'emailExpected'," +
                "r.email_expected,"
                +
                "'emailReceivedAt',r.email_received_at,'createdAt',r.created_at,'updatedAt',r.updated_at,'version',r" +
                ".version,"
                + "'reporterId'," + (admin ? "u.user_id" : "null") + ",'reporterName'," + (admin ? "u.name" : "null") +
                ",'reporterTag'," + (admin ? "u.user_tag" : "null") + ",'reporterEmail'," +
                (admin ? "u.email" : "null") + ")::text";
    }

    private Report get(UUID owner, UUID id, boolean admin) {
        String from = admin ? "user_reports r join users u on u.user_id=r.reporter_id" : "user_reports r";
        var rows = jdbc.query("select " + payload(admin) + " from " + from + " where r.report_id=?" +
                        (owner == null ? "" : " and r.reporter_id=?"),
                (row, n) -> json.readValue(row.getString(1), Report.class),
                owner == null ? new Object[]{id} : new Object[]{id, owner});
        return rows.stream().findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("A bejelentés nem található."));
    }

    @Transactional(readOnly = true, timeout = 10)
    public List<Report> export(UUID owner) {
        return jdbc.query("select " + payload(false) +
                        " from user_reports r where r.reporter_id=? order by r.created_at,r.report_id",
                (row, n) -> json.readValue(row.getString(1), Report.class), owner);
    }

    @Transactional(timeout = 10)
    public void erase(UUID owner) {
        jdbc.update("delete from user_reports where reporter_id=?", owner);
    }
}
