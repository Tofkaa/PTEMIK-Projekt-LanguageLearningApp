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
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static com.languageapp.backend.service.RewardCatalog.*;

@Service
@RequiredArgsConstructor
public class RewardCatalogAdmin {
    private final RewardCatalog catalog;
    private final AuditTrail audit;
    private final AdminService adminLogs;
    private final UserRepository users;

    public record Details(@NotNull Kind kind, @NotBlank @Size(max = 80) String name,
                          @NotNull @Size(max = 300) String description,
                          @NotNull @Min(0) @Max(1000000) @Digits(integer = 7, fraction = 0) BigDecimal price,
                          Appearance appearance, @Min(0) long revision) {
    }

    public record Availability(@NotNull Boolean active, @Min(0) long revision) {
    }

    @Transactional(readOnly = true)
    public List<Item> list(String email) {
        requireAdmin(email);
        return catalog.all();
    }

    @Transactional
    public Item create(String email, Details request) {
        var admin = requireAdmin(email);
        if (request.kind() == Kind.BIOGRAPHY) throw new BadRequestException("A bemutatkozás feloldása már létezik.");
        var item = new Item(UUID.randomUUID(), request.kind(), request.name().strip(), request.description().strip(),
                request.price().intValueExact(), appearance(request), true, 0);
        catalog.create(item);
        audit.success(admin.getUserId(), "REWARD_ITEM_CREATED", "REWARD_ITEM", item.id(), null, item.auditState(),
                null);
        adminLogs.logImportAction(email, "REWARD_ITEM_CREATED", "Profilbolt: " + item.name() + " (" + item.id() + ")");
        return item;
    }

    @Transactional
    public Item update(String email, UUID id, Details request) {
        var admin = requireAdmin(email);
        var before = locked(id, request.revision());
        if (before.kind() != request.kind()) throw new BadRequestException("A bolti elem típusa rögzített.");
        var after = new Item(id, before.kind(), request.name().strip(), request.description().strip(),
                request.price().intValueExact(), appearance(request), before.active(), before.revision() + 1);
        if (before.auditState().equals(after.auditState())) return before;
        return apply(admin, before, after, "REWARD_ITEM_UPDATED");
    }

    @Transactional
    public Item availability(String email, UUID id, Availability request) {
        var admin = requireAdmin(email);
        var before = locked(id, request.revision());
        if (before.active() == request.active()) return before;
        var after = new Item(id, before.kind(), before.name(), before.description(), before.price(),
                before.appearance(),
                request.active(), before.revision() + 1);
        return apply(admin, before, after, after.active() ? "REWARD_ITEM_RESTORED" : "REWARD_ITEM_SUSPENDED");
    }

    private Item apply(User admin, Item before, Item after, String action) {
        catalog.update(after);
        audit.success(admin.getUserId(), action, "REWARD_ITEM", before.id(), before.auditState(), after.auditState(),
                null);
        adminLogs.logImportAction(admin.getEmail(), action, "Profilbolt: " + after.name() + " (" + after.id() + ")"
                + (before.price() == after.price() ? "" : " · Ár: " + before.price() + " → " + after.price() + " RP"));
        return after;
    }

    private Item locked(UUID id, long revision) {
        var item = catalog.lock(id);
        if (item.revision() != revision)
            throw new ConflictException("Az elem közben megváltozott. Töltsd újra a kínálatot.");
        return item;
    }

    private User requireAdmin(String email) {
        var user = users.findByEmail(email).orElse(null);
        ConnectionChecks.requireVerified(user);
        if (user.getRole() != Role.ADMIN) throw new ForbiddenException("Adminisztrátori jogosultság szükséges.");
        return user;
    }

    private Appearance appearance(Details request) {
        var visual = request.appearance();
        if (request.kind() == Kind.BIOGRAPHY && visual == null) return null;
        if (request.kind() == Kind.BIOGRAPHY || visual == null || !validColor(visual.color()) ||
                !validColor(visual.accent())
                || visual.pattern() == null) throw new BadRequestException("Érvénytelen megjelenés.");
        boolean supported = switch (request.kind()) {
            case FRAME -> visual.pattern() == Pattern.SOLID || visual.pattern() == Pattern.BOTANICAL ||
                    visual.pattern() == Pattern.STARS;
            case BACKGROUND -> visual.pattern() != Pattern.BOTANICAL;
            case BIOGRAPHY -> false;
        };
        if (!supported) throw new BadRequestException("Ez a minta ennél az elemtípusnál nem használható.");
        return visual;
    }

    private boolean validColor(String value) {
        return value != null && value.matches("#[0-9a-fA-F]{6}");
    }
}
