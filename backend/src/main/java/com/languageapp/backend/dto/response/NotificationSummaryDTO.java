package com.languageapp.backend.dto.response;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

@Data
@AllArgsConstructor
public class NotificationSummaryDTO {
    private int pendingFriendRequests;
    private int pendingChallenges;
    private int totalAcceptedFriends;
    private int totalHistoryItems;

    private List<String> teacherPendingJoinRequestIds;
    private List<String> teacherUngradedSubmissionIds;

    private List<String> studentActiveAssignmentIds;
    private List<String> studentGradedSessionIds;

    private long lastPingTime;
    private int dueVocabularyCount;
    private int currentXp;
    private long rewardBalance;
    private java.util.UUID vocabularyCourseId;
    private java.util.UUID activeCourseId;
    private String activeCourseCode;
    private long activeCourseRevision;
    private String activeCourseName;
    private String activeCourseFlagUrl;
    private com.languageapp.backend.enums.CourseStatus activeCourseStatus;
    private Boolean activeCourseDictionaryEnabled;
    private String role;

    public int getTotal() {
        return pendingFriendRequests + pendingChallenges +
                (teacherPendingJoinRequestIds != null ? teacherPendingJoinRequestIds.size() : 0) +
                (teacherUngradedSubmissionIds != null ? teacherUngradedSubmissionIds.size() : 0);
    }
}
