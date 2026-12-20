package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.OtherProfileResponse;
import com.languageapp.backend.dto.response.OtherProfileResponse.*;
import com.languageapp.backend.entity.Friendship;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.FriendshipStatus;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.FriendshipRepository;
import com.languageapp.backend.repository.ProgressRepository;
import com.languageapp.backend.repository.UserAchievementRepository;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OtherProfileService {
    private final UserRepository users;
    private final FriendshipRepository friendships;
    private final UserAchievementRepository achievements;
    private final ProgressRepository progress;
    private final MasteryService mastery;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final RewardShop rewardShop;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public OtherProfileResponse profile(String email, UUID targetId) {
        User viewer = verifiedViewer(email);
        User other = availableUser(targetId);
        Relationship relationship = relationship(viewer, other);
        boolean friends = relationship.state() == Connection.FRIENDS;
        List<Award> awards = achievements.findProfileAwards(targetId, friends ? viewer.getUserId() : null);
        if (!friends) {
            awards = awards.stream().map(a -> new Award(a.achievementId(), a.name(), a.description(), a.iconUrl(), null, null)).toList();
        }
        var now = clock.instant();
        return new OtherProfileResponse(person(other, viewer), ProfileVisibility.friendCode(other, viewer),
                other.getXp(), StreakService.status(other, now).days(), awards,
                commonClassrooms(viewer.getUserId(), targetId), relationship,
                friends ? mutualFriends(viewer, other) : null,
                friends ? new ViewerStats(viewer.getXp(), StreakService.status(viewer, now).days()) : null,
                viewer.getRole() == Role.ADMIN ? other.getEmail() : null,
                rewardShop.presentation(targetId, viewer.getUserId().equals(targetId), friends));
    }

    @Transactional
    public void updateVisibility(String email, boolean hideUserTag, boolean hideFriendCode) {
        User user = users.findByEmailForInvitationUpdate(email)
                .orElseThrow(() -> new ResourceNotFoundException("A fiók nem található."));
        user.setHideUserTag(hideUserTag);
        user.setHideFriendCode(hideFriendCode);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 10)
    public List<Comparison> compare(String email, UUID targetId) {
        User viewer = verifiedViewer(email);
        User other = availableUser(targetId);
        if (relationship(viewer, other).state() != Connection.FRIENDS) {
            throw new ForbiddenException("A haladást csak elfogadott barátok hasonlíthatják össze.");
        }

        UUID viewerId = viewer.getUserId();
        List<ComparedCourse> courses = jdbc.query("""
                select c.course_id, c.title,
                       exists(select 1 from course_enrollments e where e.course_id=c.course_id and e.user_id=?) as viewer_started,
                       exists(select 1 from course_enrollments e where e.course_id=c.course_id and e.user_id=?) as other_started
                from courses c
                where c.status in ('PUBLISHED','ARCHIVED')
                  and exists(select 1 from course_enrollments e where e.course_id=c.course_id and e.user_id in (?, ?))
                order by c.title, c.course_id
                """, (rs, row) -> new ComparedCourse(rs.getObject("course_id", UUID.class), rs.getString("title"),
                rs.getBoolean("viewer_started"), rs.getBoolean("other_started")), viewerId, targetId, viewerId, targetId);
        return courses.stream().map(course -> new Comparison(course.id(), course.title(),
                course.viewerStarted() ? progress(viewer, course.id()) : null,
                course.otherStarted() ? progress(other, course.id()) : null)).toList();
    }

    private record ComparedCourse(UUID id, String title, boolean viewerStarted, boolean otherStarted) { }

    private Progress progress(User user, UUID courseId) {
        var snapshot = mastery.getCourseSnapshot(user, courseId);
        long cards = jdbc.queryForObject("select count(*) from student_vocabulary where user_id=? and course_id=?",
                Long.class, user.getUserId(), courseId);
        return new Progress(progress.countCompletedCourseLessons(user.getUserId(), courseId),
                cards, snapshot.byLesson().values().stream().filter(MasteryService.LessonMastery::mastered).count(),
                snapshot.masteredTopics().size());
    }

    private User verifiedViewer(String email) {
        User viewer = users.findByEmail(email).orElse(null);
        ConnectionChecks.requireVerified(viewer);
        return viewer;
    }

    private User availableUser(UUID targetId) {
        return users.findById(targetId).filter(OtherProfileService::isAvailable)
                .orElseThrow(() -> new ResourceNotFoundException("Ez a profil jelenleg nem elérhető."));
    }

    private static boolean isAvailable(User user) {
        return user.isActive() && user.isVerified() && user.getRole() != Role.DELETED;
    }

    private Relationship relationship(User viewer, User other) {
        UUID viewerId = viewer.getUserId();
        if (viewerId.equals(other.getUserId())) return new Relationship(Connection.SELF, null);
        var connections = friendships.findConnectionsBetween(viewerId, other.getUserId());
        if (connections.stream().anyMatch(f -> f.getStatus() == FriendshipStatus.ACCEPTED)) {
            return new Relationship(Connection.FRIENDS, null);
        }
        if (connections.isEmpty()) return new Relationship(Connection.NONE, null);
        Friendship pending = connections.getFirst();
        return pending.getUser().getUserId().equals(viewerId)
                ? new Relationship(Connection.OUTGOING, null)
                : new Relationship(Connection.INCOMING, pending.getFriendshipId());
    }

    private List<Room> commonClassrooms(UUID viewerId, UUID otherId) {
        return jdbc.query("""
                select c.classroom_id, c.name from classrooms c
                join users viewer on viewer.user_id=? and viewer.is_active
                join users profile on profile.user_id=? and profile.is_active
                where c.is_active
                  and ((viewer.role='TEACHER' and c.teacher_id=viewer.user_id) or
                       (viewer.role='STUDENT' and exists(select 1 from classroom_members m
                           where m.classroom_id=c.classroom_id and m.user_id=viewer.user_id and m.status='ACCEPTED')))
                  and ((profile.role='TEACHER' and c.teacher_id=profile.user_id) or
                       (profile.role='STUDENT' and exists(select 1 from classroom_members m
                           where m.classroom_id=c.classroom_id and m.user_id=profile.user_id and m.status='ACCEPTED')))
                order by c.name, c.classroom_id
                """, (rs, row) -> new Room(rs.getObject("classroom_id", UUID.class), rs.getString("name")),
                viewerId, otherId);
    }

    private List<Person> mutualFriends(User viewer, User other) {
        Set<UUID> otherFriends = friendsOf(other).stream().map(User::getUserId).collect(Collectors.toSet());
        return friendsOf(viewer).stream().filter(friend -> otherFriends.contains(friend.getUserId()))
                .filter(OtherProfileService::isAvailable)
                .sorted(Comparator.comparing(User::getName, String.CASE_INSENSITIVE_ORDER).thenComparing(User::getUserId))
                .map(friend -> person(friend, viewer)).distinct().toList();
    }

    private List<User> friendsOf(User user) {
        UUID userId = user.getUserId();
        return friendships.findAcceptedFriendships(userId, FriendshipStatus.ACCEPTED).stream()
                .map(f -> f.getUser().getUserId().equals(userId) ? f.getFriend() : f.getUser()).toList();
    }

    private Person person(User subject, User viewer) {
        return new Person(subject.getUserId(), subject.getName(), ProfileVisibility.tag(subject, viewer),
                subject.getProfilePictureUrl());
    }
}
