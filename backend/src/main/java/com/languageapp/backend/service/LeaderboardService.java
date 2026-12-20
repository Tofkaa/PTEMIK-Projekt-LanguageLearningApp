package com.languageapp.backend.service;

import com.languageapp.backend.dto.response.UserRankingDTO;
import com.languageapp.backend.entity.Friendship;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.FriendshipStatus;
import com.languageapp.backend.repository.FriendshipRepository;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Ranking policy and aggregation; controllers only bind HTTP arguments. */
@Service @RequiredArgsConstructor
public class LeaderboardService {
    private final FriendshipRepository friendshipRepository;
    private final UserRepository userRepository;

    public List<UserRankingDTO> global(String sortBy, String email) {
        User viewer = email == null ? null : userRepository.findByEmail(email).orElse(null);
        List<User> topUsers;
        if ("streak".equalsIgnoreCase(sortBy)) {
            topUsers = userRepository.findTop50ByOrderByStreakDesc();
        } else {
            topUsers = userRepository.findTop50ByOrderByXpDesc();
        }

        List<UserRankingDTO> leaderboard = new java.util.ArrayList<>();
        int currentRank = 1;
        for (User u : topUsers) {
            leaderboard.add(new UserRankingDTO(
                    u.getUserId(), u.getName(), ProfileVisibility.tag(u, viewer), u.getXp(), u.getStreak(),
                    currentRank++, u.getProfilePictureUrl()
            ));
        }

        return leaderboard;
    }

    @Transactional(readOnly=true)
    public List<UserRankingDTO> friends(String email, String sortBy) {
        User currentUser = userRepository.findByEmail(email).orElseThrow();

        List<Friendship> friendships = friendshipRepository.findAcceptedFriendships(currentUser.getUserId(), FriendshipStatus.ACCEPTED);

        List<User> leaderboardUsers = new java.util.ArrayList<>();
        leaderboardUsers.add(currentUser);

        for (Friendship f : friendships) {
            User friend = f.getUser().getUserId().equals(currentUser.getUserId()) ? f.getFriend() : f.getUser();
            if (friend.isActive() && friend.getRole() != com.languageapp.backend.enums.Role.DELETED)
                leaderboardUsers.add(friend);
        }

        if ("streak".equalsIgnoreCase(sortBy)) {
            leaderboardUsers.sort((u1, u2) -> Integer.compare(u2.getStreak(), u1.getStreak()));
        } else {
            leaderboardUsers.sort((u1, u2) -> Integer.compare(u2.getXp(), u1.getXp()));
        }

        List<UserRankingDTO> leaderboard = new java.util.ArrayList<>();
        int currentRank = 1;
        for (User u : leaderboardUsers) {
            leaderboard.add(new UserRankingDTO(
                    u.getUserId(), u.getName(), ProfileVisibility.tag(u, currentUser), u.getXp(), u.getStreak(),
                    currentRank++, u.getProfilePictureUrl()
            ));
        }

        return leaderboard;
    }
}
