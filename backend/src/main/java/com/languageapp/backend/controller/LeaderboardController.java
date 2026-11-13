package com.languageapp.backend.controller;

import com.languageapp.backend.dto.response.UserRankingDTO;
import com.languageapp.backend.service.LeaderboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/leaderboard")
@RequiredArgsConstructor
public class LeaderboardController {
    private final LeaderboardService leaderboard;

    @GetMapping("/global")
    public ResponseEntity<List<UserRankingDTO>> getGlobalLeaderboard(@RequestParam(defaultValue="xp") String sortBy,
            Authentication authentication) {
        return ResponseEntity.ok(leaderboard.global(sortBy, authentication == null ? null : authentication.getName()));
    }

    @GetMapping("/friends")
    public ResponseEntity<List<UserRankingDTO>> getFriendsLeaderboard(Authentication authentication,
            @RequestParam(defaultValue="xp") String sortBy) {
        return ResponseEntity.ok(leaderboard.friends(authentication.getName(),sortBy));
    }
}
