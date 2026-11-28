package com.languageapp.backend.dto.response;

import java.util.List;
import java.util.UUID;

public record CourseOverview(UUID courseId, String title, String description, List<String> topics) { }
