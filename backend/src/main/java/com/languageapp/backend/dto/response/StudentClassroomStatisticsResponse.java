package com.languageapp.backend.dto.response;

/** Published student aggregates; intentionally contains no student list or unpublished scores. */
public record StudentClassroomStatisticsResponse(
        int completedCount, int totalAssignments, double myAverage, double classAverage, int remainingCount) { }
