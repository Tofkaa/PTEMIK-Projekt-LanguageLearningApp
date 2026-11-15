package com.languageapp.backend.service;

import com.languageapp.backend.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class RewardCatalog {
    public enum Kind { FRAME, BACKGROUND, BIOGRAPHY }
    public enum Pattern { SOLID, BOTANICAL, STARS, PAPER, WAVES }

    public record Appearance(String color, String accent, Pattern pattern) { }

    public record Item(UUID id, Kind kind, String name, String description, int price, Appearance appearance,
                boolean active, long revision) {
        Map<String, ?> auditState() {
            var state = new java.util.LinkedHashMap<String, Object>();
            state.put("kind", kind.name());
            state.put("name", name);
            state.put("description", description);
            state.put("price", price);
            state.put("active", active);
            if (appearance != null) state.put("appearance", appearance);
            return state;
        }
    }

    static final RowMapper<Item> ITEM = (rs, row) -> new Item(rs.getObject("item_id", UUID.class),
            Kind.valueOf(rs.getString("kind")), rs.getString("name"), rs.getString("description"),
            rs.getInt("price"), appearance(rs.getString("color"), rs.getString("accent"), rs.getString("pattern")),
            rs.getBoolean("active"), rs.getLong("revision"));

    static Appearance appearance(String color, String accent, String pattern) {
        return pattern == null ? null : new Appearance(color, accent, Pattern.valueOf(pattern));
    }

    private final JdbcTemplate jdbc;

    List<Item> all() {
        return jdbc.query("select * from reward_catalog order by kind, price, name, item_id", ITEM);
    }

    Item lock(UUID id) {
        return jdbc.query("select * from reward_catalog where item_id = ? for update", ITEM, id).stream()
                .findFirst().orElseThrow(() -> new ResourceNotFoundException("A bolti elem nem található."));
    }

    void create(Item item) {
        var visual = item.appearance();
        jdbc.update("""
                insert into reward_catalog(item_id, kind, name, description, price, color, accent, pattern)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, item.id(), item.kind().name(), item.name(), item.description(), item.price(),
                visual.color(), visual.accent(), visual.pattern().name());
    }

    void update(Item item) {
        var visual = item.appearance();
        jdbc.update("""
                update reward_catalog set name = ?, description = ?, price = ?, color = ?, accent = ?,
                    pattern = ?, active = ?, revision = ? where item_id = ?
                """, item.name(), item.description(), item.price(),
                visual == null ? null : visual.color(), visual == null ? null : visual.accent(),
                visual == null ? null : visual.pattern().name(), item.active(), item.revision(), item.id());
    }
}
