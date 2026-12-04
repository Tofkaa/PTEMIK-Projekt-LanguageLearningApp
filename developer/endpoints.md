# HTTP-végpontjegyzék

Generált fájl; frissítés: `python scripts/generate_api_reference.py`.
Ellenőrzés: `python scripts/generate_api_reference.py --check`.

31 controller, 199 explicit HTTP-végpont.

A deklaráció mutatja a query-, útvonal-, body-, cookie- és headerparamétereket,
valamint a Java-választípust. Az `Authentication`, `Principal` és servletparaméterek
szerveroldaliak. A Java DTO-mezők és a szolgáltatásvalidáció a szerződés részei;
az `Object`/`Map` válaszokhoz lásd a [kézzel karbantartott API-leírást](api.md).
Ez nem OpenAPI-séma vagy tényleges jogosultságot számító generátor.

[Hitelesítés, jogosultság, hibák és folyamatok](api.md).
A Spring Security OAuth-végpontjai és az Actuator nem controllerdeklarációk;
ezeket szintén a kapcsolódó API-leírás tárgyalja.

## Tartalom

- [AccountDeletionController](#accountdeletioncontroller)
- [AchievementController](#achievementcontroller)
- [AdminAuditController](#adminauditcontroller)
- [AdminController](#admincontroller)
- [AdminDictionaryController](#admindictionarycontroller)
- [AdminReportController](#adminreportcontroller)
- [AssignmentController](#assignmentcontroller)
- [AuthController](#authcontroller)
- [ChallengeController](#challengecontroller)
- [ClassroomController](#classroomcontroller)
- [CourseAdminController](#courseadmincontroller)
- [CourseController](#coursecontroller)
- [CurriculumEditorController](#curriculumeditorcontroller)
- [CurriculumImportController](#curriculumimportcontroller)
- [ExerciseController](#exercisecontroller)
- [FriendshipController](#friendshipcontroller)
- [InvitationController](#invitationcontroller)
- [LeaderboardController](#leaderboardcontroller)
- [LessonController](#lessoncontroller)
- [NotificationController](#notificationcontroller)
- [OAuthLinkController](#oauthlinkcontroller)
- [OAuthLoginController](#oauthlogincontroller)
- [OtherProfileController](#otherprofilecontroller)
- [ResultController](#resultcontroller)
- [RewardCatalogController](#rewardcatalogcontroller)
- [RewardShopController](#rewardshopcontroller)
- [TotpController](#totpcontroller)
- [UserController](#usercontroller)
- [UserReportController](#userreportcontroller)
- [VerificationEmailController](#verificationemailcontroller)
- [VocabularyController](#vocabularycontroller)

## AccountDeletionController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AccountDeletionController.java)

### POST `/api/users/me/deletion/request`

```java
@PostMapping("/request")
public ResponseEntity<AccountDeletionService.Preview> request(
        Authentication auth,
        @CookieValue(name = "refreshToken", required = false) String session
);
```

### POST `/api/users/me/deletion/preview`

```java
@PostMapping("/preview")
public ResponseEntity<AccountDeletionService.Preview> preview(
        Authentication auth,
        @CookieValue(name = "refreshToken", required = false) String session,
        @RequestBody Confirmation request
);
```

### POST `/api/users/me/deletion/confirm`

```java
@PostMapping("/confirm")
public ResponseEntity<Void> confirm(
        Authentication auth,
        @CookieValue(name = "refreshToken", required = false) String session,
        @RequestBody Confirmation request
);
```


## AchievementController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AchievementController.java)

### GET `/api/achievements/me`

```java
@GetMapping("/me")
public ResponseEntity<List<AchievementResponse>> getMyAchievements(
        Authentication authentication
);
```

### GET `/api/achievements/pending`

```java
@GetMapping("/pending")
public List<AchievementFeedback> pending(
        Authentication authentication
);
```

### POST `/api/achievements/acknowledge`

```java
@PostMapping("/acknowledge")
public ResponseEntity<Void> acknowledge(
        Authentication authentication,
        @RequestBody FeedbackAcknowledgement request
);
```


## AdminAuditController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AdminAuditController.java)

### GET `/api/admin/audit/events`

```java
@GetMapping("/events")
public CursorPage<JsonNode> events(
        @RequestParam Map<String, String> params
);
```

### GET `/api/admin/audit/filter-options`

```java
@GetMapping("/filter-options")
public ResponseEntity<AuditReadService.FilterOptions> filterOptions(

);
```

### GET `/api/admin/audit/events/{id}`

```java
@GetMapping("/events/{id}")
public ResponseEntity<JsonNode> detail(
        @PathVariable UUID id
);
```

### GET `/api/admin/audit/export-access`

```java
@GetMapping("/export-access")
public Map<String, Boolean> exportAccess(
        Principal principal
);
```

### POST `/api/admin/audit/export`

```java
@PostMapping("/export")
public ResponseEntity<AuditReadService.Export> export(
        Principal principal,
        @RequestParam Map<String, String> params
);
```


## AdminController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AdminController.java)

### GET `/api/admin/courses`

```java
@GetMapping("/courses")
public com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.CourseAdminResponse> courses(
        @RequestParam java.util.Map<String, String> params
);
```

### GET `/api/admin/courses/languages`

```java
@GetMapping("/courses/languages")
public List<com.languageapp.backend.service.ListReadService.CourseLanguage> courseLanguages(

);
```

### POST `/api/admin/curriculum/import`

```java
@PostMapping("/curriculum/import")
public ResponseEntity<String> importCurriculum(
        @RequestBody java.util.List<TopicImportRequest> requests,
        Authentication auth
);
```

### PUT `/api/admin/curriculum/topic/{id}/status`

```java
@PutMapping("/curriculum/topic/{id}/status")
public ResponseEntity<String> toggleTopicStatus(
        @PathVariable UUID id,
        @RequestParam boolean isActive,
        Authentication auth
);
```

### PUT `/api/admin/curriculum/lesson/{id}/status`

```java
@PutMapping("/curriculum/lesson/{id}/status")
public ResponseEntity<String> toggleLessonStatus(
        @PathVariable UUID id,
        @RequestParam boolean isActive,
        Authentication auth
);
```

### PUT `/api/admin/curriculum/exercise/{id}/status`

```java
@PutMapping("/curriculum/exercise/{id}/status")
public ResponseEntity<String> toggleExerciseStatus(
        @PathVariable UUID id,
        @RequestParam boolean isActive,
        Authentication auth
);
```

### GET `/api/admin/curriculum/topics`

```java
@GetMapping("/curriculum/topics")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.TopicRow>> getAllTopics(
        @RequestParam java.util.Map<String, String> params
);
```

### POST `/api/admin/curriculum/topic/{topicId}/lesson/import`

```java
@PostMapping("/curriculum/topic/{topicId}/lesson/import")
public ResponseEntity<String> importLessonsToTopic(
        @PathVariable UUID topicId,
        @RequestBody List<com.languageapp.backend.dto.request.LessonImportRequest> requests,
        Authentication auth
);
```

### POST `/api/admin/curriculum/lesson/{lessonId}/exercise/import`

```java
@PostMapping("/curriculum/lesson/{lessonId}/exercise/import")
public ResponseEntity<String> importExercisesToLesson(
        @PathVariable UUID lessonId,
        @RequestBody List<com.languageapp.backend.dto.request.ExerciseImportRequest> requests,
        Authentication auth
);
```

### GET `/api/admin/users`

```java
@GetMapping("/users")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.UserRow>> getAllUsers(
        @RequestParam java.util.Map<String, String> params
);
```

### PUT `/api/admin/users/{userId}/role`

```java
@PutMapping("/users/{userId}/role")
public ResponseEntity<String> updateUserRole(
        @PathVariable UUID userId,
        @RequestParam Role newRole,
        @RequestParam(required = false) AccountChangeReason reason,
        @RequestParam(required = false) Role expectedRole,
        @RequestParam(required = false) UUID successorId,
        Authentication authentication
);
```

### GET `/api/admin/users/{userId}/role-impact`

```java
@GetMapping("/users/{userId}/role-impact")
public AdminService.RoleChangeImpact roleChangeImpact(
        @PathVariable UUID userId
);
```

### PUT `/api/admin/users/{userId}/status`

```java
@PutMapping("/users/{userId}/status")
public ResponseEntity<String> toggleUserStatus(
        @PathVariable UUID userId,
        @RequestParam boolean isActive,
        @RequestParam(required = false) AccountChangeReason reason,
        Authentication authentication
);
```

### POST `/api/admin/achievements/import/preview`

```java
@PostMapping("/achievements/import/preview")
public List<AdminImportService.AchievementPreview> previewAchievements(
        @RequestBody JsonNode document
);
```

### POST `/api/admin/achievements/import`

```java
@PostMapping("/achievements/import")
public ResponseEntity<String> importAchievements(
        @RequestBody JsonNode document,
        Authentication auth
);
```

### PUT `/api/admin/achievements/{id}/status`

```java
@PutMapping("/achievements/{id}/status")
public ResponseEntity<String> toggleAchievementStatus(
        @PathVariable UUID id,
        @RequestParam boolean isActive,
        Authentication auth
);
```

### PUT `/api/admin/achievements/{id}`

```java
@PutMapping("/achievements/{id}")
public com.languageapp.backend.dto.response.AchievementAdminView editAchievement(
        @PathVariable UUID id,
        @RequestBody AdminImportService.AchievementEdit request,
        Authentication auth
);
```

### GET `/api/admin/achievements`

```java
@GetMapping("/achievements")
public ResponseEntity<List<com.languageapp.backend.dto.response.AchievementAdminView>> getAllAchievements(

);
```

### GET `/api/admin/classrooms`

```java
@GetMapping("/classrooms")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.ClassroomRow>> getAllClassrooms(
        @RequestParam java.util.Map<String, String> params
);
```

### PUT `/api/admin/classrooms/{id}/status`

```java
@PutMapping("/classrooms/{id}/status")
public ResponseEntity<String> toggleClassroomStatus(
        @PathVariable UUID id,
        @RequestParam boolean isActive,
        Authentication auth
);
```

### PUT `/api/admin/classrooms/{id}/teacher`

```java
@PutMapping("/classrooms/{id}/teacher")
public ResponseEntity<Void> reassignClassroom(
        @PathVariable UUID id,
        @RequestParam UUID expectedTeacherId,
        @RequestParam UUID successorId,
        @RequestParam AccountChangeReason reason,
        Authentication auth
);
```

### GET `/api/admin/logs`

```java
@GetMapping("/logs")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.LogRow>> getSystemLogs(
        @RequestParam java.util.Map<String, String> params
);
```

### GET `/api/admin/curriculum/topic/{id}/lessons`

```java
@GetMapping("/curriculum/topic/{id}/lessons")
public com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.LessonRow> lessons(
        @PathVariable UUID id,
        @RequestParam java.util.Map<String, String> params
);
```

### GET `/api/admin/curriculum/lesson/{id}/exercises`

```java
@GetMapping("/curriculum/lesson/{id}/exercises")
public com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.ExerciseRow> exercises(
        @PathVariable UUID id,
        @RequestParam java.util.Map<String, String> params
);
```

### GET `/api/admin/curriculum/exercise/{id}`

```java
@GetMapping("/curriculum/exercise/{id}")
public com.languageapp.backend.dto.response.AdminExercisePreview preview(
        @PathVariable UUID id
);
```

### PUT `/api/admin/curriculum/exercise/{id}/accepted-answers`

```java
@PutMapping("/curriculum/exercise/{id}/accepted-answers")
public com.languageapp.backend.dto.response.AdminExercisePreview updateTranslationAnswers(
        @PathVariable UUID id,
        @RequestBody AdminService.TranslationAnswers request,
        Authentication auth
);
```


## AdminDictionaryController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AdminDictionaryController.java)

### GET `/api/admin/dictionary`

```java
@GetMapping
public Object list(
        @RequestParam Map<String, String> params
);
```

### GET `/api/admin/dictionary/source-languages`

```java
@GetMapping("/source-languages")
public List<String> sourceLanguages(

);
```

### GET `/api/admin/dictionary/{id}`

```java
@GetMapping("/{id}")
public Object get(
        @PathVariable UUID id,
        Principal actor
);
```

### PUT `/api/admin/dictionary/{id}`

```java
@PutMapping("/{id}")
public Object save(
        @PathVariable UUID id,
        @RequestBody AdminDictionaryStore.Mutation request,
        Principal actor
);
```

### POST `/api/admin/dictionary/{id}/invalidate`

```java
@PostMapping("/{id}/invalidate")
public Object invalidate(
        @PathVariable UUID id,
        @RequestBody AdminDictionaryStore.Mutation request,
        Principal actor
);
```

### POST `/api/admin/dictionary/{id}/preview`

```java
@PostMapping("/{id}/preview")
public Object preview(
        @PathVariable UUID id,
        @RequestBody AdminDictionaryStore.Mutation request,
        Principal actor
);
```

### POST `/api/admin/dictionary/{id}/accept`

```java
@PostMapping("/{id}/accept")
public Object accept(
        @PathVariable UUID id,
        @RequestBody AdminDictionaryService.Accept request,
        Principal actor
);
```

### GET `/api/admin/dictionary/users/{owner}/cards`

```java
@GetMapping("/users/{owner}/cards")
public Object cards(
        @PathVariable UUID owner,
        @RequestParam Map<String, String> params
);
```

### PUT `/api/admin/dictionary/users/{owner}/cards/{id}`

```java
@PutMapping("/users/{owner}/cards/{id}")
public Object supportSave(
        @PathVariable UUID owner,
        @PathVariable UUID id,
        @RequestBody AdminDictionaryStore.Support request,
        Principal actor
);
```

### DELETE `/api/admin/dictionary/users/{owner}/cards/{id}`

```java
@DeleteMapping("/users/{owner}/cards/{id}")
public void supportDelete(
        @PathVariable UUID owner,
        @PathVariable UUID id,
        @RequestBody AdminDictionaryStore.Support request,
        Principal actor
);
```


## AdminReportController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AdminReportController.java)

### GET `/api/admin/reports`

```java
@GetMapping
public Object list(
        Principal principal,
        @RequestParam Map<String, String> params
);
```

### GET `/api/admin/reports/open-count`

```java
@GetMapping("/open-count")
public Map<String, Long> count(
        Principal principal
);
```

### GET `/api/admin/reports/{id}`

```java
@GetMapping("/{id}")
public Object detail(
        Principal principal,
        @PathVariable UUID id
);
```

### PUT `/api/admin/reports/{id}`

```java
@PutMapping("/{id}")
public Object update(
        Principal principal,
        @PathVariable UUID id,
        @RequestBody UserReportService.Update request
);
```


## AssignmentController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AssignmentController.java)

### GET `/api/assignments/sessions/{sessionId}`

```java
@GetMapping("/sessions/{sessionId}")
public ResponseEntity<AssignmentRecoveryResponse> recover(
        @PathVariable UUID sessionId,
        Authentication auth
);
```

### PUT `/api/assignments/sessions/{sessionId}/draft`

```java
@PutMapping("/sessions/{sessionId}/draft")
public ResponseEntity<AssignmentDraftResponse> saveDraft(
        @PathVariable UUID sessionId,
        @Valid @RequestBody com.languageapp.backend.dto.request.AssignmentDraftRequest request,
        Authentication auth
);
```

### POST `/api/assignments/sessions/{sessionId}/exercises/{exerciseId}/check`

```java
@PostMapping("/sessions/{sessionId}/exercises/{exerciseId}/check")
public ResponseEntity<ExerciseCheckResponse> checkSessionExercise(
        @PathVariable UUID sessionId,
        @PathVariable UUID exerciseId,
        @Valid @RequestBody com.languageapp.backend.dto.request.ExerciseCheckRequest request,
        Authentication auth
);
```

### GET `/api/assignments/{id}`

```java
@GetMapping("/{id}")
public ResponseEntity<AssignmentResponse> getDetails(
        @PathVariable UUID id,
        Authentication auth
);
```

### GET `/api/assignments/{id}/accommodations`

```java
@GetMapping("/{id}/accommodations")
public ResponseEntity<List<AssignmentAccommodationResponse>> getAccommodations(
        @PathVariable UUID id,
        Authentication auth
);
```

### PUT `/api/assignments/{id}/accommodations/{userId}`

```java
@PutMapping("/{id}/accommodations/{userId}")
public ResponseEntity<Void> updateAccommodation(
        @PathVariable UUID id,
        @PathVariable UUID userId,
        @Valid @RequestBody com.languageapp.backend.dto.request.AssignmentAccommodationRequest request,
        Authentication auth
);
```

### GET `/api/assignments/sessions/{sessionId}/timing`

```java
@GetMapping("/sessions/{sessionId}/timing")
public ResponseEntity<AssignmentTimingResponse> getSessionTiming(
        @PathVariable UUID sessionId,
        Authentication auth
);
```

### POST `/api/assignments/classroom/{classroomId}`

```java
@PostMapping("/classroom/{classroomId}")
public ResponseEntity<Void> createAssignment(
        @PathVariable UUID classroomId,
        @Valid @RequestBody AssignmentCreateRequest request,
        Authentication auth
);
```

### GET `/api/assignments/classroom/{classroomId}`

```java
@GetMapping("/classroom/{classroomId}")
public ResponseEntity<List<AssignmentResponse>> getClassroomAssignments(
        @PathVariable UUID classroomId,
        Authentication auth
);
```

### GET `/api/assignments/active`

```java
@GetMapping("/active")
public ResponseEntity<List<AssignmentResponse>> getMyActiveAssignments(
        Authentication auth
);
```

### GET `/api/assignments/my-history`

```java
@GetMapping("/my-history")
public ResponseEntity<CursorPage<AssignmentService.OwnSubmission>> ownSubmissionHistory(
        Authentication auth,
        @RequestParam Map<String, String> params
);
```

### POST `/api/assignments/{id}/start`

```java
@PostMapping("/{id}/start")
public ResponseEntity<AssignmentStartResponse> startAssignment(
        @PathVariable UUID id,
        Authentication auth
);
```

### POST `/api/assignments/sessions/{sessionId}/submit`

```java
@PostMapping("/sessions/{sessionId}/submit")
public ResponseEntity<AssignmentTimingResponse> submitAssignment(
        @PathVariable UUID sessionId,
        @Valid @RequestBody AssignmentSubmitRequest request,
        Authentication auth
);
```

### DELETE `/api/assignments/{id}`

```java
@DeleteMapping("/{id}")
public ResponseEntity<Void> deleteAssignment(
        @PathVariable UUID id,
        Authentication auth
);
```

### GET `/api/assignments/{id}/sessions`

```java
@GetMapping("/{id}/sessions")
public ResponseEntity<CursorPage<AssignmentSessionResponse>> getAssignmentSessions(
        @PathVariable UUID id,
        Authentication auth,
        @RequestParam java.util.Map<String, String> params
);
```

### POST `/api/assignments/sessions/{sessionId}/grade`

```java
@PostMapping("/sessions/{sessionId}/grade")
public ResponseEntity<TeacherGradeResponse> gradeAssignmentSession(
        @PathVariable UUID sessionId,
        @Valid @RequestBody TeacherGradeRequest request,
        Authentication auth
);
```

### POST `/api/assignments/{id}/grades/publish`

```java
@PostMapping("/{id}/grades/publish")
public Map<String, Integer> publishGrades(
        @PathVariable UUID id,
        @RequestParam GradePublicationMode mode,
        Authentication auth
);
```

### GET `/api/assignments/{id}/my-sessions`

```java
@GetMapping("/{id}/my-sessions")
public ResponseEntity<CursorPage<AssignmentSessionResponse>> getMyAssignmentSessions(
        @PathVariable UUID id,
        Authentication auth,
        @RequestParam java.util.Map<String, String> params
);
```

### GET `/api/assignments/classroom/{classroomId}/statistics`

```java
@GetMapping("/classroom/{classroomId}/statistics")
public ResponseEntity<ClassroomStatisticsResponse> getClassroomStatistics(
        @PathVariable UUID classroomId,
        Authentication auth
);
```

### GET `/api/assignments/classroom/{classroomId}/my-statistics`

```java
@GetMapping("/classroom/{classroomId}/my-statistics")
public ResponseEntity<StudentClassroomStatisticsResponse> getMyClassroomStatistics(
        @PathVariable UUID classroomId,
        Authentication auth
);
```

### GET `/api/assignments/classroom/{classroomId}/advanced-statistics`

```java
@GetMapping("/classroom/{classroomId}/advanced-statistics")
public ResponseEntity<ClassroomAnalyticsResponse> getClassroomAdvancedStatistics(
        @PathVariable UUID classroomId,
        Authentication auth
);
```

### GET `/api/assignments/sessions/{id}/published`

```java
@GetMapping("/sessions/{id}/published")
public ResponseEntity<AssignmentSessionResponse> published(
        @PathVariable UUID id,
        Authentication auth
);
```

### GET `/api/assignments/{id}/submission-summary`

```java
@GetMapping("/{id}/submission-summary")
public AssignmentSubmissionSummary submissionSummary(
        @PathVariable UUID id,
        Authentication auth
);
```


## AuthController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/AuthController.java)

### POST `/api/auth/register`

```java
@PostMapping("/register")
public ResponseEntity<AuthResponse> register(
        @Valid @RequestBody RegisterRequest request
);
```

### GET `/api/auth/verify`

```java
@GetMapping("/verify")
public ResponseEntity<String> verifyEmail(
        @RequestParam String token
);
```

### POST `/api/auth/login`

```java
@PostMapping("/login")
public ResponseEntity<AuthResponse> login(
        @Valid @RequestBody LoginRequest request,
        @CookieValue(name = TotpService.DEVICE_COOKIE, required = false) String deviceToken
);
```

### POST `/api/auth/refresh`

```java
@PostMapping("/refresh")
public ResponseEntity<AuthResponse> refresh(
        @CookieValue(name = "refreshToken", required = false) String refreshToken
);
```

### POST `/api/auth/totp`

```java
@PostMapping(value = "/totp", consumes = org.springframework.http.MediaType.APPLICATION_JSON_VALUE)
public ResponseEntity<AuthResponse> completeTotp(
        @RequestBody SecondFactor request,
        @RequestHeader(name = HttpHeaders.USER_AGENT, required = false) String userAgent,
        @CookieValue(name = TotpService.DEVICE_COOKIE, required = false) String deviceToken
);
```

### POST `/api/auth/logout`

```java
@PostMapping("/logout")
public ResponseEntity<Void> logout(
        @CookieValue(name = "refreshToken", required = false) String refreshToken,
        @CookieValue(name = TotpService.DEVICE_COOKIE, required = false) String deviceToken
);
```

### POST `/api/auth/forgot-password`

```java
@PostMapping("/forgot-password")
public ResponseEntity<String> forgotPassword(
        @RequestParam String email
);
```

### POST `/api/auth/reset-password`

```java
@PostMapping("/reset-password")
public ResponseEntity<String> resetPassword(
        @Valid @RequestBody ResetPasswordRequest request
);
```


## ChallengeController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/ChallengeController.java)

### POST `/api/challenges/create`

```java
@PostMapping("/create")
public ResponseEntity<ChallengeCreateResponse> createChallenge(
        @jakarta.validation.Valid @RequestBody ChallengeCreateRequest request,
        Authentication authentication
);
```

### GET `/api/challenges/active`

```java
@GetMapping("/active")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.ChallengeRow>> getActiveChallenges(
        Authentication authentication,
        @RequestParam java.util.Map<String, String> params
);
```

### GET `/api/challenges/history`

```java
@GetMapping("/history")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.ChallengeRow>> getChallengeHistory(
        Authentication authentication,
        @RequestParam java.util.Map<String, String> params
);
```


## ClassroomController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/ClassroomController.java)

### POST `/api/classrooms`

```java
@PostMapping
public ResponseEntity<ClassroomResponse> createClassroom(
        @Valid @RequestBody ClassroomCreateRequest request,
        Authentication authentication
);
```

### GET `/api/classrooms/teacher`

```java
@GetMapping("/teacher")
public ResponseEntity<List<ClassroomResponse>> getTeacherClassrooms(
        Authentication authentication
);
```

### GET `/api/classrooms/{classroomId}/members`

```java
@GetMapping("/{classroomId}/members")
public ResponseEntity<List<ClassroomMemberResponse>> getClassroomMembers(
        @PathVariable UUID classroomId,
        @RequestParam MembershipStatus status,
        Authentication authentication
);
```

### PATCH `/api/classrooms/{classroomId}/members/{studentId}/moderate`

```java
@PatchMapping("/{classroomId}/members/{studentId}/moderate")
public ResponseEntity<Void> moderateJoinRequest(
        @PathVariable UUID classroomId,
        @PathVariable UUID studentId,
        @RequestParam boolean approve,
        Authentication authentication
);
```

### GET `/api/classrooms/{classroomId}/stats`

```java
@GetMapping("/{classroomId}/stats")
public ResponseEntity<List<ClassroomMemberStatDTO>> getClassroomStats(
        @PathVariable UUID classroomId,
        Authentication authentication
);
```

### DELETE `/api/classrooms/{classroomId}/members/{studentId}`

```java
@DeleteMapping("/{classroomId}/members/{studentId}")
public ResponseEntity<Void> kickStudent(
        @PathVariable UUID classroomId,
        @PathVariable UUID studentId,
        Authentication authentication
);
```

### POST `/api/classrooms/join`

```java
@PostMapping("/join")
public ResponseEntity<Void> joinClassroom(
        @Valid @RequestBody JoinClassroomRequest request,
        Authentication authentication
);
```

### GET `/api/classrooms/student`

```java
@GetMapping("/student")
public ResponseEntity<List<ClassroomResponse>> getStudentClassrooms(
        Authentication authentication
);
```


## CourseAdminController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/CourseAdminController.java)

### GET `/api/admin/courses/{id}`

```java
@GetMapping("/{id}")
public CourseAdminResponse get(
        @PathVariable UUID id
);
```

### POST `/api/admin/courses`

```java
@PostMapping
public CourseAdminResponse create(
        @RequestBody CourseSettingsRequest request,
        Authentication actor
);
```

### PUT `/api/admin/courses/{id}`

```java
@PutMapping("/{id}")
public CourseAdminResponse update(
        @PathVariable UUID id,
        @RequestBody CourseSettingsRequest request,
        Authentication actor
);
```

### PUT `/api/admin/courses/{id}/status`

```java
@PutMapping("/{id}/status")
public CourseAdminResponse status(
        @PathVariable UUID id,
        @RequestBody CourseAdminService.Status request,
        Authentication actor
);
```

### PUT `/api/admin/courses/{id}/default`

```java
@PutMapping("/{id}/default")
public CourseAdminResponse makeDefault(
        @PathVariable UUID id,
        @RequestBody CourseAdminService.Version request,
        Authentication actor
);
```

### POST `/api/admin/courses/{id}/dictionary-probe`

```java
@PostMapping("/{id}/dictionary-probe")
public CourseAdminService.Probe probe(
        @PathVariable UUID id,
        @RequestBody CourseAdminService.Version request
);
```


## CourseController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/CourseController.java)

### GET `/api/courses`

```java
@GetMapping
public CursorPage<CourseResponse> courses(
        @RequestParam Map<String, String> params,
        @RequestParam(defaultValue = "false") boolean includeEnrolled,
        org.springframework.security.core.Authentication authentication
);
```

### GET `/api/courses/languages`

```java
@GetMapping("/languages")
public List<ListReadService.CourseLanguage> languages(
        @RequestParam(defaultValue = "false") boolean includeEnrolled,
        org.springframework.security.core.Authentication authentication
);
```

### GET `/api/courses/{id}/overview`

```java
@GetMapping("/{id}/overview")
public CourseOverview overview(
        @PathVariable UUID id,
        org.springframework.security.core.Authentication authentication
);
```


## CurriculumEditorController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/CurriculumEditorController.java)

### GET `/api/admin/curriculum/editor/{level}/{id}`

```java
@GetMapping("/editor/{level}/{id}")
public Editable get(
        @PathVariable Level level,
        @PathVariable UUID id
);
```

### PUT `/api/admin/curriculum/editor/{level}/{id}`

```java
@PutMapping("/editor/{level}/{id}")
public UUID save(
        @PathVariable Level level,
        @PathVariable UUID id,
        @RequestBody Change change,
        Authentication actor
);
```

### POST `/api/admin/curriculum/exercise/{id}/transfer`

```java
@PostMapping("/exercise/{id}/transfer")
public UUID transfer(
        @PathVariable UUID id,
        @RequestBody Transfer request,
        Authentication actor
);
```

### GET `/api/admin/curriculum/course/{id}/export`

```java
@GetMapping("/course/{id}/export")
public CoursePackage exportCourse(
        @PathVariable UUID id
);
```

### POST `/api/admin/curriculum/course/import/preview`

```java
@PostMapping("/course/import/preview")
public CoursePreview previewCourse(
        @RequestBody CoursePackage document
);
```

### POST `/api/admin/curriculum/course/import`

```java
@PostMapping("/course/import")
public CourseAdminResponse importCourse(
        @RequestBody CoursePackage document,
        Authentication actor
);
```


## CurriculumImportController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/CurriculumImportController.java)

### POST `/api/admin/curriculum/import/template`

```java
@PostMapping("/template")
public java.util.Map<String, Object> template(
        @RequestBody CurriculumImportService.Request request
);
```

### POST `/api/admin/curriculum/import/preview`

```java
@PostMapping("/preview")
public CurriculumImportService.Preview preview(
        @RequestBody CurriculumImportService.Request request,
        Authentication actor
);
```

### POST `/api/admin/curriculum/import/commit`

```java
@PostMapping("/commit")
public CurriculumImportService.Preview commit(
        @RequestBody CurriculumImportService.Commit request,
        Authentication actor
);
```


## ExerciseController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/ExerciseController.java)

### POST `/api/exercises/{exerciseId}/check`

```java
@PostMapping("/{exerciseId}/check")
public ResponseEntity<ExerciseCheckResponse> checkExercise(
        @PathVariable UUID exerciseId,
        @jakarta.validation.Valid @RequestBody ExerciseCheckRequest request
);
```


## FriendshipController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/FriendshipController.java)

### POST `/api/friendships/request/{targetId}`

```java
@PostMapping("/request/{targetId}")
public ResponseEntity<?> sendProfileRequest(
        @PathVariable UUID targetId,
        Authentication authentication
);
```

### POST `/api/friendships/request`

```java
@PostMapping("/request")
public ResponseEntity<?> sendFriendRequest(
        @RequestBody Map<String, String> payload,
        Authentication authentication
);
```

### GET `/api/friendships/requests/pending`

```java
@GetMapping("/requests/pending")
public ResponseEntity<List<FriendRequestDTO>> getPendingRequests(
        Authentication authentication
);
```

### POST `/api/friendships/requests/{friendshipId}/accept`

```java
@PostMapping("/requests/{friendshipId}/accept")
public ResponseEntity<?> acceptRequest(
        @PathVariable UUID friendshipId,
        Authentication authentication
);
```

### POST `/api/friendships/requests/{friendshipId}/reject`

```java
@PostMapping("/requests/{friendshipId}/reject")
public ResponseEntity<?> rejectRequest(
        @PathVariable UUID friendshipId,
        Authentication authentication
);
```

### DELETE `/api/friendships/{friendshipId}`

```java
@DeleteMapping("/{friendshipId}")
public ResponseEntity<?> removeFriend(
        @PathVariable UUID friendshipId,
        Authentication authentication
);
```

### GET `/api/friendships/accepted`

```java
@GetMapping("/accepted")
public ResponseEntity<List<FriendDTO>> getMyFriends(
        Authentication authentication
);
```


## InvitationController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/InvitationController.java)

### POST `/api/invitations/preview`

```java
@PostMapping("/preview")
public ResponseEntity<InvitationPreview> preview(
        @Valid @RequestBody InvitationRequest request,
        Authentication auth
);
```

### POST `/api/invitations/confirm`

```java
@PostMapping("/confirm")
public ResponseEntity<InvitationPreview> confirm(
        @Valid @RequestBody InvitationRequest request,
        Authentication auth
);
```

### POST `/api/invitations/friend`

```java
@PostMapping("/friend")
public ResponseEntity<InvitationService.ManagedLink> friend(
        Authentication auth
);
```

### PUT `/api/invitations/friend`

```java
@PutMapping("/friend")
public ResponseEntity<InvitationService.ManagedLink> rotateFriend(
        Authentication auth
);
```

### DELETE `/api/invitations/friend`

```java
@DeleteMapping("/friend")
public ResponseEntity<InvitationService.ManagedLink> revokeFriend(
        Authentication auth
);
```

### POST `/api/invitations/classrooms/{id}`

```java
@PostMapping("/classrooms/{id}")
public ResponseEntity<InvitationService.ManagedLink> classroom(
        @PathVariable UUID id,
        Authentication auth
);
```

### PUT `/api/invitations/classrooms/{id}`

```java
@PutMapping("/classrooms/{id}")
public ResponseEntity<InvitationService.ManagedLink> rotateClassroom(
        @PathVariable UUID id,
        Authentication auth
);
```

### DELETE `/api/invitations/classrooms/{id}`

```java
@DeleteMapping("/classrooms/{id}")
public ResponseEntity<InvitationService.ManagedLink> revokeClassroom(
        @PathVariable UUID id,
        Authentication auth
);
```


## LeaderboardController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/LeaderboardController.java)

### GET `/api/leaderboard/global`

```java
@GetMapping("/global")
public ResponseEntity<List<UserRankingDTO>> getGlobalLeaderboard(
        @RequestParam(defaultValue="xp") String sortBy,
        Authentication authentication
);
```

### GET `/api/leaderboard/friends`

```java
@GetMapping("/friends")
public ResponseEntity<List<UserRankingDTO>> getFriendsLeaderboard(
        Authentication authentication,
        @RequestParam(defaultValue="xp") String sortBy
);
```


## LessonController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/LessonController.java)

### GET `/api/lessons`

```java
@GetMapping
public ResponseEntity<List<LessonResponse>> getAllLessons(
        Authentication authentication,
        @RequestParam(required=false) UUID courseId
);
```

### GET `/api/lessons/{id}/exercises`

```java
@GetMapping("/{id}/exercises")
public ResponseEntity<List<ExerciseResponse>> getExercisesByLesson(
        @PathVariable UUID id,
        @RequestParam(required = false) UUID challengeId,
        Authentication authentication
);
```

### POST `/api/lessons/{id}/submit`

```java
@PostMapping("/{id}/submit")
public ResponseEntity<LessonSubmitResponse> submitLesson(
        @PathVariable UUID id,
        @RequestParam(required = false) UUID challengeId,
        @Valid @RequestBody LessonSubmitRequest request,
        Authentication authentication
);
```

### POST `/api/lessons/{id}/attempts`

```java
@PostMapping("/{id}/attempts")
public ResponseEntity<com.languageapp.backend.dto.response.LessonStartResponse> startAttempt(
        @PathVariable UUID id,
        @RequestParam(required = false) UUID challengeId,
        @RequestParam(required = false) String difficulty,
        Authentication authentication
);
```

### POST `/api/lessons/{id}/attempts/{attemptId}/exercises/{exerciseId}/check`

```java
@PostMapping("/{id}/attempts/{attemptId}/exercises/{exerciseId}/check")
public ResponseEntity<ExerciseCheckResponse> checkAttemptExercise(
        @PathVariable UUID id,
        @PathVariable UUID attemptId,
        @PathVariable UUID exerciseId,
        @Valid @RequestBody ExerciseCheckRequest request,
        Authentication authentication
);
```

### POST `/api/lessons/{id}/attempts/{attemptId}/exercises/{exerciseId}/match`

```java
@PostMapping("/{id}/attempts/{attemptId}/exercises/{exerciseId}/match")
public WordMatching.Status matchPair(
        @PathVariable UUID id,
        @PathVariable UUID attemptId,
        @PathVariable UUID exerciseId,
        @RequestBody WordMatching.Move move,
        Authentication authentication
);
```

### GET `/api/lessons/all-for-challenge`

```java
@GetMapping("/all-for-challenge")
public ResponseEntity<List<LessonResponse>> getAllLessonsForChallenge(
        @RequestParam(required = false) UUID courseId,
        @RequestParam(required = false) String courseCode,
        Authentication authentication
);
```


## NotificationController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/NotificationController.java)

### GET `/api/notifications/summary`

```java
@GetMapping("/summary")
public ResponseEntity<NotificationSummaryDTO> getSummary(
        Authentication authentication,
        @org.springframework.web.bind.annotation.RequestParam(required = false) java.util.UUID courseId
);
```

### GET `/api/notifications/stream`

```java
@GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public SseEmitter stream(
        Authentication authentication,
        @org.springframework.web.bind.annotation.RequestHeader("Authorization") String authorization
);
```


## OAuthLinkController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/OAuthLinkController.java)

### GET `/api/oauth-links`

```java
@GetMapping
public List<OAuthLinkService.Status> list(
        Authentication auth
);
```

### POST `/api/oauth-links/request`

```java
@PostMapping("/request")
public OAuthLinkService.RequestInfo request(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(value = "refreshToken", required = false) String cookie,
        @RequestBody Map<String, String> body
);
```

### POST `/api/oauth-links/verify`

```java
@PostMapping("/verify")
public OAuthLinkService.Authorization verify(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(value = "refreshToken", required = false) String cookie,
        @RequestBody Map<String, String> body
);
```

### POST `/api/oauth-links/preview`

```java
@PostMapping("/preview")
public OAuthLinkService.Preview preview(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(value = "refreshToken", required = false) String cookie,
        @RequestBody Map<String, String> body
);
```

### POST `/api/oauth-links/confirm`

```java
@PostMapping("/confirm")
public OAuthLinkService.Preview confirm(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(value = "refreshToken", required = false) String cookie,
        @RequestBody Confirmation body
);
```

### POST `/api/oauth-links/cancel`

```java
@PostMapping("/cancel")
public void cancel(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(value = "refreshToken", required = false) String cookie
);
```


## OAuthLoginController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/OAuthLoginController.java)

### POST `/api/auth/oauth/exchange`

```java
@PostMapping(value = "/exchange", consumes = MediaType.APPLICATION_JSON_VALUE)
public ResponseEntity<Access> exchange(
        @RequestBody Exchange body,
        @RequestHeader(value = "Origin", required = false) String origin,
        HttpServletRequest request
);
```


## OtherProfileController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/OtherProfileController.java)

### GET `/api/users/{userId}/profile`

```java
@GetMapping("/{userId}/profile")
public ResponseEntity<OtherProfileResponse> profile(
        @PathVariable UUID userId,
        Authentication auth
);
```

### GET `/api/users/{userId}/profile/comparison`

```java
@GetMapping("/{userId}/profile/comparison")
public ResponseEntity<List<OtherProfileResponse.Comparison>> comparison(
        @PathVariable UUID userId,
        Authentication auth
);
```

### PUT `/api/users/me/profile-visibility`

```java
@PutMapping("/me/profile-visibility")
public ResponseEntity<Void> updateVisibility(
        @Valid @RequestBody VisibilityRequest request,
        Authentication auth
);
```


## ResultController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/ResultController.java)

### GET `/api/results/recent`

```java
@GetMapping("/recent")
public ResponseEntity<List<RecentResultResponse>> getRecentResults(
        Authentication authentication
);
```


## RewardCatalogController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/RewardCatalogController.java)

### GET `/api/admin/reward-catalog`

```java
@GetMapping
public List<Item> list(
        Authentication authentication
);
```

### POST `/api/admin/reward-catalog`

```java
@PostMapping
public Item create(
        Authentication authentication,
        @Valid @RequestBody Details request
);
```

### PUT `/api/admin/reward-catalog/{id}`

```java
@PutMapping("/{id}")
public Item update(
        Authentication authentication,
        @PathVariable UUID id,
        @Valid @RequestBody Details request
);
```

### PATCH `/api/admin/reward-catalog/{id}/availability`

```java
@PatchMapping("/{id}/availability")
public Item availability(
        Authentication authentication,
        @PathVariable UUID id,
        @Valid @RequestBody Availability request
);
```


## RewardShopController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/RewardShopController.java)

### GET `/api/rewards/shop`

```java
@GetMapping("/shop")
public Shop shop(
        Authentication authentication
);
```

### POST `/api/rewards/shop/{id}/purchase`

```java
@PostMapping("/shop/{id}/purchase")
public ResponseEntity<PurchaseResult> purchase(
        Authentication authentication,
        @PathVariable UUID id,
        @Valid @RequestBody Purchase request
);
```

### PUT `/api/rewards/equipment`

```java
@PutMapping("/equipment")
public void equip(
        Authentication authentication,
        @Valid @RequestBody Equipment request
);
```

### GET `/api/rewards/profile`

```java
@GetMapping("/profile")
public OwnPresentation profile(
        Authentication authentication
);
```

### PUT `/api/rewards/biography`

```java
@PutMapping("/biography")
public void biography(
        Authentication authentication,
        @Valid @RequestBody Biography request
);
```

### POST `/api/rewards/frames`

```java
@PostMapping("/frames")
public Map<UUID, Appearance> frames(
        Authentication authentication,
        @Valid @RequestBody FrameBatch request
);
```


## TotpController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/TotpController.java)

### GET `/api/users/me/totp`

```java
@GetMapping("/api/users/me/totp")
public TotpService.Status status(
        Authentication auth
);
```

### POST `/api/users/me/totp/enrollment`

```java
@PostMapping("/api/users/me/totp/enrollment")
public TotpService.Enrollment enrollment(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(name = "refreshToken", required = false) String cookie,
        @RequestBody EnrollmentRequest request
);
```

### POST `/api/users/me/totp/enable`

```java
@PostMapping("/api/users/me/totp/enable")
public ResponseEntity<Changed> enable(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(name = "refreshToken", required = false) String cookie,
        @RequestBody Credentials request
);
```

### DELETE `/api/users/me/totp/enrollment`

```java
@DeleteMapping("/api/users/me/totp/enrollment")
public void cancelEnrollment(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(name = "refreshToken", required = false) String cookie
);
```

### POST `/api/users/me/totp/recovery-codes`

```java
@PostMapping("/api/users/me/totp/recovery-codes")
public ResponseEntity<Changed> regenerate(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(name = "refreshToken", required = false) String cookie,
        @RequestBody Credentials request
);
```

### POST `/api/users/me/totp/disable`

```java
@PostMapping("/api/users/me/totp/disable")
public ResponseEntity<Changed> disable(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(name = "refreshToken", required = false) String cookie,
        @RequestBody Credentials request
);
```

### DELETE `/api/users/me/totp/devices/{id}`

```java
@DeleteMapping("/api/users/me/totp/devices/{id}")
public void revoke(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @CookieValue(name = "refreshToken", required = false) String cookie,
        @PathVariable UUID id
);
```

### POST `/api/admin/users/{id}/totp-recovery`

```java
@PostMapping("/api/admin/users/{id}/totp-recovery")
public void recover(
        Authentication auth,
        @RequestHeader("Authorization") String access,
        @PathVariable UUID id,
        @CookieValue(name = "refreshToken", required = false) String cookie,
        @RequestBody Recovery request
);
```


## UserController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/UserController.java)

### GET `/api/users/me`

```java
@GetMapping("/me")
public ResponseEntity<UserResponse> getCurrentUserProfile(
        Authentication authentication
);
```

### GET `/api/users/me/progress`

```java
@GetMapping("/me/progress")
public ResponseEntity<List<ProgressResponse>> getCurrentUserProgress(
        Authentication authentication
);
```

### PUT `/api/users/me/preferences`

```java
@PutMapping("/me/preferences")
public ResponseEntity<String> updatePreferences(
        @RequestBody UserPreferencesRequest request,
        Authentication authentication
);
```

### PATCH `/api/users/me/active-course`

```java
@PatchMapping("/me/active-course")
public ResponseEntity<UserResponse> updateActiveCourse(
        @RequestParam(required=false) java.util.UUID courseId,
        @RequestParam(required=false) String courseCode,
        @RequestParam long expectedRevision,
        @RequestParam java.util.UUID intentId,
        Authentication authentication
);
```

### POST `/api/users/me/profile-picture`

```java
@PostMapping(value = "/me/profile-picture", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
public ResponseEntity<String> uploadProfilePicture(
        @RequestParam("file") MultipartFile file,
        Authentication authentication
);
```

### DELETE `/api/users/me/profile-picture`

```java
@DeleteMapping("/me/profile-picture")
public ResponseEntity<Void> deleteProfilePicture(
        Authentication authentication
);
```

### PUT `/api/users/me/name`

```java
@PutMapping("/me/name")
public ResponseEntity<UserResponse> updateName(
        @RequestBody UpdateNameRequest request,
        Authentication authentication
);
```

### PUT `/api/users/me/password`

```java
@PutMapping("/me/password")
public ResponseEntity<String> changePassword(
        @RequestBody ChangePasswordRequest request,
        Authentication authentication
);
```

### POST `/api/users/me/email-change/request`

```java
@PostMapping("/me/email-change/request")
public ResponseEntity<String> requestEmailChange(
        @RequestBody EmailChangeRequestDto request,
        Authentication authentication
);
```

### POST `/api/users/me/email-change/verify`

```java
@PostMapping("/me/email-change/verify")
public ResponseEntity<String> verifyEmailChange(
        @RequestBody EmailChangeVerifyDto request,
        Authentication authentication
);
```

### GET `/api/users/me/export`

```java
@GetMapping("/me/export")
public ResponseEntity<Map<String, Object>> exportMyData(
        Authentication authentication
);
```

### DELETE `/api/users/me`

```java
@DeleteMapping("/me")
public ResponseEntity<Void> deleteMyAccount(
        @RequestBody DeleteAccountRequest request,
        Authentication authentication
);
```


## UserReportController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/UserReportController.java)

### GET `/api/reports/contact`

```java
@GetMapping("/contact")
public UserReportService.Contact contact(

);
```

### POST `/api/reports`

```java
@PostMapping
public UserReportService.Report create(
        Principal principal,
        @RequestBody UserReportService.Create request
);
```

### GET `/api/reports`

```java
@GetMapping
public Object mine(
        Principal principal,
        @RequestParam Map<String, String> params
);
```

### GET `/api/reports/{id}`

```java
@GetMapping("/{id}")
public Object mine(
        Principal principal,
        @PathVariable UUID id
);
```


## VerificationEmailController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/VerificationEmailController.java)

### POST `/api/users/me/verification-email`

```java
@PostMapping("/api/users/me/verification-email")
public ResponseEntity<Void> resend(
        Authentication authentication
);
```


## VocabularyController

[Forrás](../backend/src/main/java/com/languageapp/backend/controller/VocabularyController.java)

### GET `/api/vocabulary/limits`

```java
@GetMapping("/limits")
public Object limits(
        Principal principal
);
```

### POST `/api/vocabulary/cards`

```java
@PostMapping("/cards")
public Object createCard(
        Principal principal,
        @Valid @RequestBody com.languageapp.backend.service.PersonalVocabularyService.Save request
);
```

### PUT `/api/vocabulary/cards/{id}`

```java
@PutMapping("/cards/{id}")
public Object updateCard(
        Principal principal,
        @PathVariable UUID id,
        @Valid @RequestBody com.languageapp.backend.service.PersonalVocabularyService.Save request
);
```

### DELETE `/api/vocabulary/cards/{id}`

```java
@DeleteMapping("/cards/{id}")
public ResponseEntity<Void> deleteCard(
        Principal principal,
        @PathVariable UUID id,
        @RequestParam UUID courseId,
        @RequestParam long version
);
```

### POST `/api/vocabulary/suggest`

```java
@PostMapping("/suggest")
public Object suggest(
        Principal principal,
        @Valid @RequestBody com.languageapp.backend.service.PersonalVocabularyService.Suggest request
);
```

### POST `/api/vocabulary/lookup`

```java
@PostMapping("/lookup")
public ResponseEntity<VocabularyResponse> lookupWord(
        Authentication authentication,
        @Valid @RequestBody VocabularyLookupRequest request
);
```

### POST `/api/vocabulary/{id}/practice`

```java
@PostMapping("/{id}/practice")
public ResponseEntity<VocabularyResponse> recordPractice(
        @PathVariable UUID id,
        Authentication authentication,
        @Valid @RequestBody VocabularyPracticeRequest request
);
```

### GET `/api/vocabulary/due`

```java
@GetMapping("/due")
public ResponseEntity<List<VocabularyResponse>> getDueVocabulary(
        Authentication authentication,
        @RequestParam(required = false) UUID courseId
);
```

### GET `/api/vocabulary/learned`

```java
@GetMapping("/learned")
public ResponseEntity<Map<String, Integer>> getVocabularyMap(
        Authentication authentication,
        @RequestParam(required = false) UUID courseId
);
```

### POST `/api/vocabulary/known-batch`

```java
@PostMapping("/known-batch")
public ResponseEntity<Void> addKnownWordsBatch(
        Authentication authentication,
        @Valid @RequestBody com.languageapp.backend.dto.request.KnownWordsRequest request
);
```

### GET `/api/vocabulary/hub`

```java
@GetMapping("/hub")
public ResponseEntity<com.languageapp.backend.dto.response.CursorPage<com.languageapp.backend.dto.response.ListViews.VocabularyRow>> getVocabularyHub(
        Principal principal,
        @RequestParam(required = false) UUID courseId,
        @RequestParam Map<String, String> params
);
```

### POST `/api/vocabulary/practice/start`

```java
@PostMapping("/practice/start")
public ResponseEntity<com.languageapp.backend.service.DynamicPracticeService.Start> start(
        Principal principal,
        @Valid @RequestBody StartRequest request
);
```

### POST `/api/vocabulary/practice/check`

```java
@PostMapping("/practice/check")
public ResponseEntity<com.languageapp.backend.service.DynamicPracticeService.Checked> check(
        Principal principal,
        @Valid @RequestBody com.languageapp.backend.dto.request.DynamicPracticeCheckRequest request
);
```

### POST `/api/vocabulary/practice/submit`

```java
@PostMapping("/practice/submit")
public ResponseEntity<com.languageapp.backend.dto.response.DynamicPracticeResult> submitDynamicPractice(
        Principal principal,
        @Valid @RequestBody DynamicPracticeSubmitRequest request
);
```

### POST `/api/vocabulary/practice/{attemptId}/exercises/{exerciseId}/match`

```java
@PostMapping("/practice/{attemptId}/exercises/{exerciseId}/match")
public com.languageapp.backend.validation.WordMatching.Status matchPair(
        Principal principal,
        @PathVariable UUID attemptId,
        @PathVariable UUID exerciseId,
        @RequestBody com.languageapp.backend.validation.WordMatching.Move move
);
```
