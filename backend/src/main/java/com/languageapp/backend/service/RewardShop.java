package com.languageapp.backend.service;

import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ConflictException;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.repository.UserRepository;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.languageapp.backend.service.RewardCatalog.*;

@Service
@RequiredArgsConstructor
public class RewardShop {
    public enum Visibility { HIDDEN, FRIENDS, PROFILE }
    public enum PurchaseStatus { PURCHASED, ALREADY_OWNED, PRICE_CHANGED, UNAVAILABLE, INSUFFICIENT_BALANCE }
    public record Purchase(@NotNull @Min(0) @Max(1000000) @Digits(integer = 7, fraction = 0) BigDecimal price) { }
    public record PurchaseResult(PurchaseStatus status, int price, long balance) { }
    public record Equipment(@NotNull Kind kind, UUID itemId) { }
    public record Biography(@NotNull String text, @NotNull Visibility visibility) { }
    public record Presentation(Appearance frame, Appearance background, String biography) { }
    public record OwnPresentation(Appearance frame, Appearance background, Biography biographySettings) { }
    public record ShopItem(Item item, boolean owned, boolean equipped) { }
    public record Shop(long balance, List<ShopItem> items, Biography biography) { }

    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final UserRepository users;
    private final RewardCatalog catalog;
    private final RewardLedger ledger;
    private final Clock clock;

    public long balance(UUID userId) {
        return ledger.balance(userId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Shop shop(String email) {
        UUID userId = user(email, false).getUserId();
        var items = jdbc.query("""
                select c.*, o.item_id is not null as owned, e.item_id is not null as equipped
                from reward_catalog c
                left join reward_owned_items o on o.item_id = c.item_id and o.user_id = ?
                left join reward_equipment e on e.item_id = c.item_id and e.user_id = ?
                where c.active or o.item_id is not null
                order by c.kind, c.price, c.name, c.item_id
                """, (rs, row) -> new ShopItem(ITEM.mapRow(rs, row), rs.getBoolean("owned"), rs.getBoolean("equipped")),
                userId, userId);
        return new Shop(ledger.balance(userId), items, ownsBiography(userId) ? biography(userId) : null);
    }

    @Transactional
    public PurchaseResult purchase(String email, UUID itemId, Purchase request) {
        // Learning and purchases take the same user lock before changing the balance.
        UUID userId = user(email, true).getUserId();
        var item = catalog.lock(itemId);
        long balance = ledger.balance(userId);
        if (owns(userId, itemId)) return new PurchaseResult(PurchaseStatus.ALREADY_OWNED, item.price(), balance);
        if (!item.active()) return new PurchaseResult(PurchaseStatus.UNAVAILABLE, item.price(), balance);
        if (item.price() != request.price().intValueExact()) return new PurchaseResult(PurchaseStatus.PRICE_CHANGED, item.price(), balance);
        if (balance < item.price()) return new PurchaseResult(PurchaseStatus.INSUFFICIENT_BALANCE, item.price(), balance);
        ledger.initialize(userId);
        if (!ledger.record(userId, "PURCHASE", itemId.toString(), -item.price(), clock.instant())) {
            throw new ConflictException("A vásárlás már megtörtént.");
        }
        jdbc.update("insert into reward_owned_items(user_id, item_id) values (?, ?)", userId, itemId);
        return new PurchaseResult(PurchaseStatus.PURCHASED, item.price(), balance - item.price());
    }

    @Transactional
    public void equip(String email, Equipment equipment) {
        UUID userId = user(email, true).getUserId();
        if (equipment.kind() == Kind.BIOGRAPHY) throw new BadRequestException("A bemutatkozás láthatósága külön állítható.");
        String kind = equipment.kind().name();
        UUID item = equipment.itemId();
        if (item == null) {
            jdbc.update("delete from reward_equipment where user_id = ? and kind = ?", userId, kind);
            return;
        }
        int updated = jdbc.update("""
                insert into reward_equipment(user_id, kind, item_id)
                select o.user_id, c.kind, c.item_id from reward_owned_items o
                    join reward_catalog c on c.item_id = o.item_id
                where o.user_id = ? and c.item_id = ? and c.kind = ?
                on conflict (user_id, kind) do update set item_id = excluded.item_id
                """, userId, item, kind);
        if (updated == 0) throw new ForbiddenException("Csak a saját, megfelelő típusú díszed állítható be.");
    }

    @Transactional
    public void updateBiography(String email, Biography biography) {
        UUID userId = user(email, true).getUserId();
        if (!ownsBiography(userId)) throw new ForbiddenException("Előbb oldd fel a bemutatkozást a profilboltban.");
        String text = biography.text().strip();
        if (text.codePointCount(0, text.length()) > 160 || text.codePoints().anyMatch(Character::isISOControl)) {
            throw new BadRequestException("A bemutatkozás legfeljebb 160 karakteres, egyszerű szöveg lehet.");
        }
        jdbc.update("update reward_accounts set biography = ?, biography_visibility = ? where user_id = ?",
                text, biography.visibility().name(), userId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OwnPresentation ownPresentation(String email) {
        UUID id = user(email, false).getUserId();
        var cosmetics = presentation(id, true, false);
        return new OwnPresentation(cosmetics.frame(), cosmetics.background(), ownsBiography(id) ? biography(id) : null);
    }

    /** Called only after the enclosing profile endpoint authorizes the viewer. */
    public Presentation presentation(UUID id, boolean owner, boolean friend) {
        var items = jdbc.query("""
                select c.* from reward_equipment e join reward_catalog c on c.item_id = e.item_id
                where e.user_id = ?
                """, ITEM, id);
        var bio = biography(id);
        boolean visible = owner || bio.visibility() == Visibility.PROFILE || friend && bio.visibility() == Visibility.FRIENDS;
        return new Presentation(equipped(items, Kind.FRAME), equipped(items, Kind.BACKGROUND),
                visible && !bio.text().isBlank() ? bio.text() : null);
    }

    @Transactional(readOnly = true)
    public Map<UUID, Appearance> frames(String email, Set<UUID> ids) {
        var viewer = user(email, false);
        if (ids.isEmpty()) return Map.of();
        return namedJdbc.query("""
                select e.user_id, c.color, c.accent, c.pattern from reward_equipment e
                join reward_catalog c on c.item_id = e.item_id join users u on u.user_id = e.user_id
                where e.kind = 'FRAME' and e.user_id in (:ids) and u.is_active and u.role <> 'DELETED'
                    and (e.user_id = :viewer or (:verified and u.is_verified))
                """, Map.of("ids", ids, "viewer", viewer.getUserId(), "verified", viewer.isVerified()), rs -> {
            var frames = new HashMap<UUID, Appearance>();
            while (rs.next()) frames.put(rs.getObject(1, UUID.class), appearance(rs.getString(2), rs.getString(3), rs.getString(4)));
            return frames;
        });
    }

    private User user(String email, boolean lock) {
        return (lock ? users.findByEmailForAuthentication(email) : users.findByEmail(email))
                .filter(user -> user.isActive() && user.getRole() != Role.DELETED)
                .orElseThrow(() -> new ForbiddenException("A fiók nem érhető el."));
    }

    private Appearance equipped(List<Item> items, Kind kind) {
        return items.stream().filter(item -> item.kind() == kind).findFirst().map(Item::appearance).orElse(null);
    }

    private boolean owns(UUID userId, UUID itemId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from reward_owned_items where user_id = ? and item_id = ?)
                """, Boolean.class, userId, itemId));
    }

    private boolean ownsBiography(UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select 1 from reward_owned_items o join reward_catalog c on c.item_id = o.item_id
                    where o.user_id = ? and c.kind = 'BIOGRAPHY')
                """, Boolean.class, userId));
    }

    private Biography biography(UUID userId) {
        return jdbc.query("""
                select biography, biography_visibility from reward_accounts where user_id = ?
                """, rs -> rs.next() ? new Biography(rs.getString(1), Visibility.valueOf(rs.getString(2)))
                : new Biography("", Visibility.HIDDEN), userId);
    }
}
