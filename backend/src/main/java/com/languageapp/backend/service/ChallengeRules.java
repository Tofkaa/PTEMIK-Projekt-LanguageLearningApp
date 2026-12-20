package com.languageapp.backend.service;

import com.languageapp.backend.entity.Challenge;
import com.languageapp.backend.enums.ChallengeStatus;
import com.languageapp.backend.exception.*;

import java.time.*;
import java.util.*;

/**
 * Call under the challenge row lock before allocating, checking or accepting new work.
 */
public final class ChallengeRules {
    private ChallengeRules() {
    }

    public static void requireTurn(Challenge c, UUID user, UUID lesson, Instant now) {
        boolean challenger = c.getChallenger().getUserId().equals(user), opponent = c.getOpponent().getUserId()
                .equals(user);
        if (!challenger && !opponent) throw new ForbiddenException("Nem vagy résztvevője ennek a kihívásnak.");
        if (!c.getLesson().getLessonId().equals(lesson))
            throw new ForbiddenException("Ez a kihívás másik leckéhez tartozik.");
        if (c.getEndTime() == null || !now.isBefore(c.getEndTime()))
            throw new ConflictException("A kihívás lejárt. Új eredmény már nem adható be.");
        if (!((c.getStatus() == ChallengeStatus.DRAFT && challenger) ||
                (c.getStatus() == ChallengeStatus.PENDING && opponent)))
            throw new ConflictException("Ebben a kihívásban most nem te következel, vagy már lezárult.");
        if (!Set.of("EASY", "MEDIUM", "HARD").contains(Objects.toString(c.getTargetDifficulty(), "")))
            throw new ConflictException("A kihívás nehézsége nem rögzített. Hozzatok létre új kihívást.");
        if (!c.getLesson().isActive() || !c.getLesson().getTopic().isActive())
            throw new ConflictException("A kihívás leckéje már nem elérhető.");
    }

    public static Optional<com.languageapp.backend.entity.LessonAttempt> allocation(
            com.languageapp.backend.repository.LessonAttemptRepository repository, UUID challenge, UUID user) {
        var rows = repository.findTop2ByChallengeIdAndUserUserIdOrderByStartedAtAscAttemptIdAsc(challenge, user);
        if (rows.size() > 1) throw new ConflictException(
                "Ehhez a régi kihíváshoz több próba tartozik. Hozzatok létre új kihívást; a korábbi eredmények " +
                        "megmaradnak.");
        return rows.stream().findFirst();
    }

    public static int elapsedSeconds(Instant start, Instant end) {
        if (start == null || end.isBefore(start)) throw new ConflictException("A próba kezdési ideje nem érvényes.");
        Duration elapsed = Duration.between(start, end);
        return (int) Math.min(Integer.MAX_VALUE, elapsed.getSeconds() + (elapsed.getNano() > 0 ? 1L : 0L));
    }
}
