package com.languageapp.backend;

import com.languageapp.backend.config.DataSeeder;
import com.languageapp.backend.dto.request.*;
import com.languageapp.backend.entity.*;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.*;
import com.languageapp.backend.scheduler.*;
import com.languageapp.backend.security.*;
import com.languageapp.backend.service.*;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@EnabledIfEnvironmentVariable(named="DYNAMIC_PRACTICE_TEST_DATABASE_URL",matches="jdbc:postgresql://[^/]+/languageapp_practice_check_[a-zA-Z0-9_]+")
@SpringBootTest(properties={"spring.datasource.url=${DYNAMIC_PRACTICE_TEST_DATABASE_URL}","spring.jpa.hibernate.ddl-auto=validate","spring.jpa.show-sql=false",
        "jwt.secret=U2VjdXJpdHkgZm91bmRhdGlvbnMgdGVzdCBvbmx5IHNpZ25pbmcga2V5IG5vdCBmb3IgZGVwbG95bWVudCE="})
class DynamicPracticePersistenceTest {
    static final Instant NOW=Instant.parse("2026-10-28T10:00:00Z");
    @Autowired DynamicPracticeService service;
    @Autowired PersonalVocabularyService personal;
    @Autowired VocabularyBudgets budgets;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired VocabularyService vocabulary;
    @Autowired DynamicPracticeAttemptRepository attempts;
    @Autowired StudentVocabularyRepository words;
    @Autowired UserRepository users;
    @Autowired UserService profiles;
    @Autowired RefreshTokenService sessions;
    @Autowired JwtService jwt;
    @Autowired PasswordEncoder encoder;
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager manager;
    @Autowired WebApplicationContext context;
    @Autowired tools.jackson.databind.ObjectMapper json;
    @MockitoBean Clock clock;
    @MockitoBean DataSeeder seeder;
    @MockitoBean EmailService mail;
    @MockitoBean ImageStorageService images;
    @MockitoBean StreakService streak;
    @MockitoBean AchievementService achievements;
    @MockitoBean SseService sse;
    @MockitoBean AssignmentExpiryScheduler expiry;
    @MockitoBean ChallengeScheduler challenges;
    TransactionTemplate tx;
    record Fixture(UUID user,String email,UUID course,List<UUID> words) { }
    @BeforeEach void setup(){tx=new TransactionTemplate(manager);when(clock.instant()).thenReturn(NOW);when(clock.getZone()).thenReturn(ZoneOffset.UTC);}
    Fixture fixture(int count,boolean due){return tx.execute(s->{
        String key=UUID.randomUUID().toString().substring(0,8);
        var course=new Course();course.setLanguageCode(key);course.setLanguageName("Practice test");em.persist(course);
        var user=new User();user.setName("Practice "+key);user.setEmail(key+"@example.test");user.setActiveCourse(course);user.setXp(10);user.setVerified(true);user.setPasswordHash(encoder.encode("Practice-password"));em.persist(user);
        var ids=new ArrayList<UUID>();for(int i=0;i<count;i++){var word=new StudentVocabulary();word.setUser(user);word.setCourse(course);word.setWord("green apple "+i);word.setTranslation("zöld alma "+i);word.setSrsLevel(1);word.setNextPracticeAt(due?NOW.minusSeconds(10):NOW.plusSeconds(3600));em.persist(word);em.flush();ids.add(word.getVocabularyId());}
        return new Fixture(user.getUserId(),user.getEmail(),course.getCourseId(),ids);
    });}
    DynamicPracticeSubmitRequest submit(UUID id,boolean correct){var a=attempts.findById(id).orElseThrow();var request=new DynamicPracticeSubmitRequest();request.setAttemptId(id);
        request.setResults(a.getQuestions().stream().map(q->{var answer=new DynamicPracticeSubmitRequest.AnswerResult();answer.setExerciseId(q.exercise().getExerciseId());answer.setAnswer(correct?q.expectedAnswer():"WRONG");return answer;}).toList());return request;}
    int xp(Fixture f){return users.findById(f.user).orElseThrow().getXp();}

    PersonalVocabularyService.Save save(Fixture f,String word,String translation,Long version){return new PersonalVocabularyService.Save(f.course,word,translation,version);}
    @Test void fourCorrectAnswersWithThreeAutomaticAndOnePersonalEarnSevenXp() {
        var f = fixture(5, true);
        UUID personalWord = f.words().getFirst();
        jdbc.update("update student_vocabulary set manually_added=true,personal_meaning=true where vocabulary_id=?", personalWord);
        var start = service.start(f.email(), f.course());
        var attempt = attempts.findById(start.attemptId()).orElseThrow();
        UUID wrong = attempt.getQuestions().stream()
                .filter(question -> !question.vocabularyId().equals(personalWord))
                .findFirst().orElseThrow().exercise().getExerciseId();
        var request = submit(start.attemptId(), true);
        request.getResults().stream().filter(answer -> answer.getExerciseId().equals(wrong))
                .findFirst().orElseThrow().setAnswer("WRONG");
        var result = service.submit(f.email(), request);
        assertEquals(4, result.correctCount());
        assertEquals(7, result.earnedXp());
        assertEquals(new com.languageapp.backend.dto.response.DynamicPracticeResult.Rewards(6, 1, 1, 50), result.rewards());
        assertEquals(1, personal.limits(f.email()).personalXpToday());
        assertEquals(result, service.submit(f.email(), request));
        assertEquals(17, xp(f));
        assertEquals(1, personal.limits(f.email()).personalXpToday());
    }

    @Test void manuallyAddedCommonMeaningStillEarnsAutomaticXpWithoutUsingPersonalBudget() {
        var f = fixture(5, true);
        jdbc.update("update student_vocabulary set manually_added=true where vocabulary_id=?", f.words().getFirst());
        var start = service.start(f.email(), f.course());
        var request = submit(start.attemptId(), true);
        request.getResults().getLast().setAnswer("WRONG");
        var result = service.submit(f.email(), request);
        assertEquals(4, result.correctCount());
        assertEquals(8, result.earnedXp());
        assertEquals(new com.languageapp.backend.dto.response.DynamicPracticeResult.Rewards(8, 0, 0, 50), result.rewards());
        assertEquals(0, personal.limits(f.email()).personalXpToday());
    }

    @Test void olderCompletedResultsWithoutRewardBreakdownRemainReplayable() {
        var f = fixture(1, true);
        var start = service.start(f.email(), f.course());
        var request = submit(start.attemptId(), true);
        var first = service.submit(f.email(), request);
        jdbc.update("update dynamic_practice_attempts set result=result-'rewards' where attempt_id=?", start.attemptId());
        var legacy = service.submit(f.email(), request);
        assertEquals(first.earnedXp(), legacy.earnedXp());
        assertNull(legacy.rewards());
        assertEquals(22, xp(f));
    }
    @Test void manualCardUsesOnlyAnExactPublicMeaningAndKeepsPrivateMeaningsOnLaterLookup(){
        var f=fixture(0,true);
        jdbc.update("insert into dictionary_translations(translation_id,source_language,target_language,word_key,translation) values (?,?,'hu','apple','alma')",UUID.randomUUID(),jdbc.queryForObject("select language_code from courses where course_id=?",String.class,f.course));
        var common=personal.create(f.email,save(f,"Apple","alma",null));assertTrue(common.manuallyAdded());assertFalse(common.personalMeaning());
        var own=personal.create(f.email,save(f,"other","saját",null));assertTrue(own.personalMeaning());
        assertEquals(own.vocabularyId(),vocabulary.lookupAndSaveWord(f.email,"OTHER","LESSON",f.course).getVocabularyId());
        assertEquals("saját",vocabulary.lookupAndSaveWord(f.email,"other","LESSON",f.course).getTranslation());
        var duplicate=personal.create(f.email,save(f," APPLE ","más",null));assertTrue(duplicate.existing());assertEquals(common.vocabularyId(),duplicate.vocabularyId());assertEquals("alma",duplicate.translation());
        assertEquals(2,personal.limits(f.email).createdToday());
    }
    @Test void personalEditsKeepSrsAndProtectVersionOwnershipAndCourse(){
        var f=fixture(1,true);var other=fixture(0,true);var id=f.words.getFirst();var before=words.findById(id).orElseThrow();
        var updated=personal.update(f.email,id,save(f,before.getWord(),"saját jelentés",before.getContentVersion()));
        assertTrue(updated.personalMeaning());var after=words.findById(id).orElseThrow();assertEquals(before.getSrsLevel(),after.getSrsLevel());assertEquals(before.getNextPracticeAt(),after.getNextPracticeAt());
        assertThrows(ConflictException.class,()->personal.update(f.email,id,save(f,before.getWord(),"stale",before.getContentVersion())));
        assertThrows(ForbiddenException.class,()->personal.update(other.email,id,save(other,before.getWord(),"private",updated.version())));
        assertThrows(BadRequestException.class,()->personal.delete(f.email,id,f.course,updated.version()));
        assertEquals(0,personal.limits(f.email).cards());
    }
    @Test void deletingManualCardFreesSpaceButDoesNotRefundDailyCreations(){
        var f=fixture(0,true);var a=personal.create(f.email,save(f,"custom","saját",null));personal.delete(f.email,a.vocabularyId(),f.course,a.version());
        assertEquals(0,personal.limits(f.email).cards());assertEquals(1,personal.limits(f.email).createdToday());
        personal.create(f.email,save(f,"custom","új",null));assertEquals(2,personal.limits(f.email).createdToday());
    }
    @Test void budgetsSurviveServiceCallsAndResetOnlyAtUtcDayBoundary(){
        var f=fixture(0,true);personal.create(f.email,save(f,"first","első",null));
        jdbc.update("update vocabulary_daily_budgets set cards_created=100,personal_xp=49 where user_id=?",f.user);
        assertThrows(BadRequestException.class,()->personal.create(f.email,save(f,"blocked","tiltott",null)));
        assertEquals(1,tx.execute(t->budgets.award(f.user,20)).intValue());assertEquals(0,tx.execute(t->budgets.award(f.user,20)).intValue());
        when(clock.instant()).thenReturn(NOW.plus(Duration.ofDays(1)));assertEquals(0,personal.limits(f.email).createdToday());
        personal.create(f.email,save(f,"tomorrow","holnap",null));assertEquals(1,personal.limits(f.email).createdToday());assertEquals(0,personal.limits(f.email).personalXpToday());
    }
    @Test void personalPracticeEarnsHalfXpAndCappedBonusWithoutStoppingSrs(){
        var f=fixture(0,true);var own=personal.create(f.email,save(f,"custom","saját",null));
        jdbc.update("update vocabulary_daily_budgets set personal_xp=48 where user_id=?",f.user);
        var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        assertEquals(2,service.submit(f.email,request).earnedXp());assertEquals(2,service.submit(f.email,request).earnedXp());assertEquals(12,xp(f));
        assertEquals(50,personal.limits(f.email).personalXpToday());assertEquals(1,words.findById(own.vocabularyId()).orElseThrow().getSrsLevel());
        verify(achievements).checkAndAwardAchievements(any(),eq(-1));
        personal.create(f.email,save(f,"another","másik",null));var next=service.start(f.email,f.course);assertEquals(0,service.submit(f.email,submit(next.attemptId(),true)).earnedXp());
    }
    @Test void mixedPracticeKeepsAutomaticXpOutsidePersonalBudget(){
        var f=fixture(1,true);personal.create(f.email,save(f,"custom","saját",null));jdbc.update("update vocabulary_daily_budgets set personal_xp=50 where user_id=?",f.user);
        var start=service.start(f.email,f.course);assertEquals(2,service.submit(f.email,submit(start.attemptId(),true)).earnedXp());
    }
    @Test void editingDuringAllocatedPracticeCannotGradeOldContentOrAwardXp(){
        var f=fixture(0,true);var own=personal.create(f.email,save(f,"custom","saját",null));var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        personal.update(f.email,own.vocabularyId(),save(f,"custom","módosított",own.version()));
        assertEquals(0,service.submit(f.email,request).earnedXp());assertEquals(0,words.findById(own.vocabularyId()).orElseThrow().getSrsLevel());
    }
    @Test void concurrentDuplicateCreatesExactlyOneCardAndConsumesOneSlot() throws Exception {
        var f=fixture(0,true);var pool=Executors.newFixedThreadPool(2);
        try {var tasks=pool.invokeAll(List.<Callable<PersonalVocabularyService.Card>>of(()->personal.create(f.email,save(f,"duplicate","azonos",null)),()->personal.create(f.email,save(f,"DUPLICATE","azonos",null))));
            assertEquals(tasks.get(0).get().vocabularyId(),tasks.get(1).get().vocabularyId());assertEquals(1,personal.limits(f.email).createdToday());
        } finally {pool.shutdownNow();}
    }

    @Test void totalManualCapacityIsGlobalAndFreedByDeletion(){
        var f=fixture(0,true);
        jdbc.update("insert into student_vocabulary(vocabulary_id,user_id,course_id,word,translation,srs_level,first_seen_at,next_practice_at,manually_added,personal_meaning) select gen_random_uuid(),?,?,'bulk-'||n,'saját',0,now(),now(),true,true from generate_series(1,1000) n",f.user,f.course);
        assertThrows(BadRequestException.class,()->personal.create(f.email,save(f,"blocked","tiltott",null)));
        var row=jdbc.queryForMap("select vocabulary_id,content_version from student_vocabulary where user_id=? limit 1",f.user);
        personal.delete(f.email,(UUID)row.get("vocabulary_id"),f.course,((Number)row.get("content_version")).longValue());
        personal.create(f.email,save(f,"allowed","engedett",null));assertEquals(1000,personal.limits(f.email).cards());
        assertEquals(0,words.countByUser_UserId(f.user));
    }
    @Test void cardEndpointsRequireAuthenticationAndCheckOwner() throws Exception {
        var mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        mvc.perform(post("/api/vocabulary/cards").contentType("application/json").content("{}" )).andExpect(status().isUnauthorized());
        var f=fixture(0,true);var other=fixture(0,true);var card=personal.create(f.email,save(f,"private","magán",null));
        var session=sessions.createSession(other.user);String token=jwt.generateSessionToken(org.springframework.security.core.userdetails.User.withUsername(other.email).password("unused").roles("STUDENT").build(),session.id());
        mvc.perform(put("/api/vocabulary/cards/"+card.vocabularyId()).header("Authorization","Bearer "+token).contentType("application/json")
                .content(json.writeValueAsString(save(other,"private","tiltott",card.version())))).andExpect(status().isForbidden());
    }

    @Test void publicAllocationContainsLanguagesAndNoPrematureSolutionsOrTargetWord(){
        Fixture f=fixture(10,true);var started=service.start(f.email,f.course);assertEquals(10,started.exercises().size());
        String payload=json.writeValueAsString(started);assertFalse(payload.contains("\"correctAnswer\""));assertFalse(payload.contains("\"targetWord\""));assertFalse(payload.contains("\"hint\""));
        for(var e:started.exercises()){assertNotNull(e.getAnswerLang());assertEquals("hu",e.getQuestionLang());if(e.getQuestionParts()!=null)assertEquals(e.getQuestion(),e.getQuestionParts().stream().map(p->p.text()).collect(java.util.stream.Collectors.joining()));}
        assertEquals(started.attemptId(),service.start(f.email,f.course).attemptId());
    }
    @Test void startIsBoundToActiveCourseAndOnlyAllocatesDueOwnedWords(){
        Fixture f=fixture(15,true),other=fixture(2,true);var start=service.start(f.email,f.course);assertEquals(10,start.exercises().size());
        assertThrows(ConflictException.class,()->service.start(f.email,other.course));
        assertTrue(attempts.findById(start.attemptId()).orElseThrow().getQuestions().stream().allMatch(q->f.words.contains(q.vocabularyId())));
    }
    @Test void noDueWordsCreateNoAttemptAndNoReward(){Fixture f=fixture(1,false);var start=service.start(f.email,f.course);assertNull(start.attemptId());assertTrue(start.exercises().isEmpty());assertTrue(attempts.findByUserUserId(f.user).isEmpty());assertEquals(10,xp(f));verifyNoInteractions(streak,achievements);}
    @Test void rawCorrectAnswersAreEvaluatedAndRewardedExactlyOnceAcrossRetries(){
        Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        var first=service.submit(f.email,request);var repeat=service.submit(f.email,request);assertEquals(first,repeat);assertEquals(12,first.earnedXp());assertEquals(22,xp(f));
        var word=words.findById(f.words.getFirst()).orElseThrow();assertEquals(2,word.getSrsLevel());assertEquals(NOW.plus(Duration.ofDays(3)),word.getNextPracticeAt());
        verify(streak,times(1)).updateActivity(any());verify(achievements,times(1)).checkAndAwardAchievements(any(),eq(100));assertTrue(service.start(f.email,f.course).exercises().isEmpty());
    }
    @Test void firstCheckedWrongAnswerCannotBeChangedAfterRevealingTheSolution(){
        Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var good=submit(start.attemptId(),true);var q=good.getResults().getFirst();
        var bad=new DynamicPracticeCheckRequest(start.attemptId(),q.getExerciseId(),"WRONG");var first=service.check(f.email,bad);assertFalse(first.correct());
        var retry=service.check(f.email,new DynamicPracticeCheckRequest(start.attemptId(),q.getExerciseId(),q.getAnswer()));assertEquals(first,retry);
        assertThrows(BadRequestException.class,()->service.submit(f.email,good));assertEquals(10,xp(f));assertNull(attempts.findById(start.attemptId()).orElseThrow().getCompletedAt());
        assertEquals(0,service.submit(f.email,submit(start.attemptId(),false)).earnedXp());assertEquals(0,words.findById(f.words.getFirst()).orElseThrow().getSrsLevel());
    }
    @Test void checkingReturnsTheServerAcceptedAnswerWithoutAwardingXp(){Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var q=submit(start.attemptId(),true).getResults().getFirst();
        var checked=service.check(f.email,new DynamicPracticeCheckRequest(start.attemptId(),q.getExerciseId(),"  "+q.getAnswer().toUpperCase(Locale.ROOT)+"  "));assertTrue(checked.correct());assertEquals(10,xp(f));assertNull(words.findById(f.words.getFirst()).orElseThrow().getLastPracticedAt());verifyNoInteractions(streak,achievements);}
    @Test void forgedForeignQuestionAndDuplicateIdsRollBackWithoutAnySrsOrXp(){Fixture f=fixture(2,true);var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        request.getResults().getLast().setExerciseId(UUID.randomUUID());assertThrows(BadRequestException.class,()->service.submit(f.email,request));assertEquals(10,xp(f));
        for(UUID id:f.words)assertEquals(1,words.findById(id).orElseThrow().getSrsLevel());
        var duplicate=submit(start.attemptId(),true);duplicate.getResults().getLast().setExerciseId(duplicate.getResults().getFirst().getExerciseId());assertThrows(BadRequestException.class,()->service.submit(f.email,duplicate));verifyNoInteractions(streak,achievements);
    }
    @Test void foreignUserAndCourseSwitchCannotUseTheAttempt(){Fixture f=fixture(1,true),other=fixture(1,true);var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        assertThrows(ForbiddenException.class,()->service.submit(other.email,request));tx.executeWithoutResult(s->users.changeCourseSelection(f.user,other.course,0,UUID.randomUUID()));
        assertThrows(ConflictException.class,()->service.submit(f.email,request));assertEquals(10,xp(f));assertNull(attempts.findById(start.attemptId()).orElseThrow().getCompletedAt());
    }
    @Test void aWordPracticedElsewhereCannotEarnDuplicateXpOrThePerfectBonus(){Fixture f=fixture(1,true);var start=service.start(f.email,f.course);
        vocabulary.recordPracticeResult(f.words.getFirst(),f.email,true);var before=words.findById(f.words.getFirst()).orElseThrow().getNextPracticeAt();clearInvocations(achievements);
        assertEquals(0,service.submit(f.email,submit(start.attemptId(),true)).earnedXp());assertEquals(10,xp(f));assertEquals(before,words.findById(f.words.getFirst()).orElseThrow().getNextPracticeAt());verifyNoInteractions(streak);verify(achievements,never()).checkAndAwardAchievements(any(),anyInt());}
    @Test void concurrentStartsShareOnePendingAllocation()throws Exception{Fixture f=fixture(1,true);var pool=Executors.newFixedThreadPool(2);var go=new CountDownLatch(1);
        try{Callable<UUID> job=()->{go.await();return service.start(f.email,f.course).attemptId();};var a=pool.submit(job);var b=pool.submit(job);go.countDown();assertEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));assertEquals(1,attempts.findByUserUserId(f.user).size());}finally{go.countDown();pool.shutdownNow();}}
    @Test void concurrentSubmissionsHaveOneRewardAndOneSrsTransition()throws Exception{Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);var pool=Executors.newFixedThreadPool(2);var go=new CountDownLatch(1);
        try{Callable<com.languageapp.backend.dto.response.DynamicPracticeResult> job=()->{go.await();return service.submit(f.email,request);};var a=pool.submit(job);var b=pool.submit(job);go.countDown();assertEquals(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS));}finally{go.countDown();pool.shutdownNow();}
        assertEquals(22,xp(f));assertEquals(2,words.findById(f.words.getFirst()).orElseThrow().getSrsLevel());verify(streak,times(1)).updateActivity(any());}
    @Test void rollbackDoesNotLeaveARewardOrConsumedAttempt(){Fixture f=fixture(1,true);var start=service.start(f.email,f.course);tx.executeWithoutResult(s->{service.submit(f.email,submit(start.attemptId(),true));s.setRollbackOnly();});assertEquals(10,xp(f));assertNull(attempts.findById(start.attemptId()).orElseThrow().getResult());assertEquals(12,service.submit(f.email,submit(start.attemptId(),true)).earnedXp());}
    @Test void accountExportIncludesRawPracticeDataAndDeletionRemovesIt(){Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var q=submit(start.attemptId(),true).getResults().getFirst();service.check(f.email,new DynamicPracticeCheckRequest(start.attemptId(),q.getExerciseId(),"WRONG"));
        var data=profiles.exportUserData(f.email);assertEquals(1,((List<?>)data.get("dynamicPracticeAttempts")).size());assertFalse(json.writeValueAsString(data.get("dynamicPracticeAttempts")).contains("expectedAnswer"));
        profiles.deleteAndAnonymizeMyAccount(f.email,"Practice-password",true);assertTrue(attempts.findByUserUserId(f.user).isEmpty());assertFalse(attempts.existsById(start.attemptId()));}
    @Test void postedCorrectFlagDoesNotOverrideTheWrongRawAnswer()throws Exception{Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var sid=sessions.createSession(f.user);String token=jwt.generateSessionToken(org.springframework.security.core.userdetails.User.withUsername(f.email).password("unused").roles("STUDENT").build(),sid.id());
        String body="{\"attemptId\":\""+start.attemptId()+"\",\"results\":[{\"exerciseId\":\""+start.exercises().getFirst().getExerciseId()+"\",\"answer\":\"WRONG\",\"isCorrect\":true}]}";
        MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build().perform(post("/api/vocabulary/practice/submit").header("Authorization","Bearer "+token).contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.earnedXp").value(0));assertEquals(10,xp(f));}
    @Test void aPersistedAchievementResponseRetainsItsWireShapeOnRetry() {
        Fixture f=fixture(1,true);var started=service.start(f.email,f.course);
        var award=new com.languageapp.backend.dto.response.AchievementFeedback(UUID.randomUUID(),"Award","Description",null,"2026-10-28T10:00:00Z");
        when(achievements.checkAndAwardAchievements(any(),anyInt())).thenReturn(List.of(award));
        var first=service.submit(f.email,submit(started.attemptId(),true));
        var retry=service.submit(f.email,submit(started.attemptId(),true));
        assertEquals(json.readTree(json.writeValueAsString(first)),json.readTree(json.writeValueAsString(retry)));
        assertEquals(22,xp(f));verify(achievements,times(1)).checkAndAwardAchievements(any(),anyInt());
    }
    @Test void aDeletedDictionaryEntryCannotBeRewardedFromAnOlderAllocation() {
        Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        tx.executeWithoutResult(s->words.deleteById(f.words.getFirst()));
        assertEquals(0,service.submit(f.email,request).earnedXp());assertEquals(10,xp(f));verifyNoInteractions(streak,achievements);
    }
    @Test void anotherTabCanReadFrozenFeedbackAfterCompletionWithoutAnotherReward() {
        Fixture f=fixture(1,true);var start=service.start(f.email,f.course);var request=submit(start.attemptId(),true);
        var summary=service.submit(f.email,request);var answer=request.getResults().getFirst();
        var frozen=service.check(f.email,new DynamicPracticeCheckRequest(start.attemptId(),answer.getExerciseId(),"WRONG"));
        assertEquals(answer.getAnswer(),frozen.answer());assertTrue(frozen.correct());
        assertEquals(json.readTree(json.writeValueAsString(summary)),json.readTree(json.writeValueAsString(service.submit(f.email,request))));
        assertEquals(22,xp(f));verify(streak,times(1)).updateActivity(any());
    }
}
