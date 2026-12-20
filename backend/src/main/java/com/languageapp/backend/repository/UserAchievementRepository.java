package com.languageapp.backend.repository;

import com.languageapp.backend.entity.UserAchievement;
import com.languageapp.backend.dto.response.OtherProfileResponse.Award;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface UserAchievementRepository extends JpaRepository<UserAchievement, UUID> {
    List<UserAchievement> findByUserUserId(UUID userId);

    @Query("""
            select new com.languageapp.backend.dto.response.OtherProfileResponse$Award(
                a.achievementId, a.name, a.description, a.iconUrl,
                min(case when ua.user.userId = :viewerId then ua.achievedAt else null end),
                min(case when ua.user.userId = :targetId then ua.achievedAt else null end))
            from UserAchievement ua join ua.achievement a
            where ua.user.userId = :targetId or ua.user.userId = :viewerId
            group by a.achievementId, a.name, a.description, a.iconUrl
            order by a.name, a.achievementId
            """)
    List<Award> findProfileAwards(@Param("targetId") UUID targetId, @Param("viewerId") UUID viewerId);

    @Query("select ua.achievement.achievementId from UserAchievement ua where ua.user.userId = :userId")
    List<UUID> findOwnedAchievementIds(@Param("userId") UUID userId);
    boolean existsByUserUserIdAndAchievementAchievementId(UUID userId, UUID achievementId);
    @EntityGraph(attributePaths = "achievement")
    List<UserAchievement> findByUserUserIdAndFeedbackEnabledTrueAndPresentedAtIsNullOrderByAchievedAtAsc(UUID userId);
}
