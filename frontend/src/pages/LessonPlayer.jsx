import UiIcon from '../components/UiIcon';
import RewardBreakdown from '../components/RewardBreakdown';
import { safeError } from '../utils/safeError';
import { VocabularyCourseProvider } from '../context/VocabularyCourseContext';
import { getAuthEpoch } from '../services/authSession';
import EarnedAchievements from '../components/EarnedAchievements';
import { useState, useEffect, useRef } from 'react';
import { useParams, useNavigate, useSearchParams } from 'react-router-dom';
import { Container, Card, Button, ProgressBar, Spinner, Form, Row, Col } from 'react-bootstrap';
import api from '../services/api.jsx';
import { useAuth } from '../context/AuthContext.jsx';
import ExerciseAudio from '../components/ExerciseAudio.jsx';
import WordBankExercise from '../components/exercises/WordBankExercise.jsx';
import WordMatchingExercise from '../components/exercises/WordMatchingExercise';
import { encodeMatching, matchingComplete } from '../utils/wordMatching';
import MultipleChoiceExercise from '../components/exercises/MultipleChoiceExercise.jsx';
import ImageChoiceExercise from '../components/exercises/ImageChoiceExercise.jsx';
import ImageSelectExercise from '../components/exercises/ImageSelectExercise.jsx';
import { useNotifications } from '../context/NotificationContext.jsx';
import CryptoJS from 'crypto-js';
import ClickableText from '../components/ClickableText.jsx';
import LearningFeedback from '../components/LearningFeedback.jsx';
import StreakCelebration from '../components/StreakCelebration';
import LanguageText from '../components/LanguageText.jsx';
import TranslationHint from '../components/TranslationHint.jsx';
import DurationText from '../components/DurationText.jsx';
import LiveDuration from '../components/LiveDuration.jsx';
import useStageFocus from '../hooks/useStageFocus';
import { hasCourseWords, languageName } from '../utils/courseText';

const SALT = import.meta.env.VITE_APP_SECURITY_EXERCISE_SALT;
const generateHash = input => {
    // Match AnswerText on ASCII and Latin letters through U+017F. Other input
    // goes to the server so differences between Unicode runtimes cannot affect feedback.
    // eslint-disable-next-line no-control-regex
    if (input.length > 10_000 || /[^\u0000-\u017f]/u.test(input)) return null;
    const normalized = input
        .replace(/[\x21-\x2f\x3a-\x40\x5b-\x60\x7b-\x7e]/g, '')
        .toLowerCase()
        .replace(/[ \t\n\v\f\r]+/g, ' ')
        // eslint-disable-next-line no-control-regex
        .replace(/^[\u0000-\u0020]+|[\u0000-\u0020]+$/g, '');
    return CryptoJS.SHA256(normalized + SALT).toString(CryptoJS.enc.Hex);
};
/**
 * LessonPlayer Component
 * Manages the interactive learning experience (Quiz Engine).
 * Full lifecycle: Data Fetching -> Quiz Engine -> POST Submission -> Result Screen
 */
const LessonPlayer = () => {
    const { id: lessonId } = useParams();
    const navigate = useNavigate();
    const { user, updateProfile, refreshStreak } = useAuth();

    const [searchParams] = useSearchParams();
    const challengeId = searchParams.get('challengeId');
    const replayDifficulty = searchParams.get('difficulty');
    const [attempt, setAttempt] = useState(null);

    const [exercises, setExercises] = useState([]);
    const [isLoading, setIsLoading] = useState(true);
    const [isSubmitting, setIsSubmitting] = useState(false);
    const [error, setError] = useState(null);
    const [lessonResult, setLessonResult] = useState(null);

    const [currentIndex, setCurrentIndex] = useState(0);
    const [currentAnswer, setCurrentAnswer] = useState('');
    const [matchingByExercise, setMatchingByExercise] = useState({});
    const [collectedAnswers, setCollectedAnswers] = useState([]);
    const [startTime, setStartTime] = useState(null);
    const [elapsedTime, setElapsedTime] = useState(0);

    const [feedback, setFeedback] = useState(null);
    const [isChecking, setIsChecking] = useState(false);
    const [checkError, setCheckError] = useState(null);
    const [submissionError, setSubmissionError] = useState(null);
    const stageRef = useRef(null);
    const actionRef = useRef(null);
    const headingRef = useStageFocus(
        lessonResult
            ? 'result'
            : submissionError
              ? 'submission-error'
              : error
                ? 'error'
                : isLoading
                  ? 'loading'
                  : isSubmitting
                    ? 'submitting'
                    : `question-${currentIndex}`,
        stageRef
    );

    const [renderedWords, setRenderedWords] = useState([]);
    const [clickedWords, setClickedWords] = useState(new Set());

    const { refreshNotifications } = useNotifications();

    // Load the exercise set for the active lesson or challenge.
    useEffect(() => {
        let cancelled = false;
        const fetchExercises = async () => {
            try {
                const params = new URLSearchParams();
                if (challengeId) params.set('challengeId', challengeId);
                if (replayDifficulty) params.set('difficulty', replayDifficulty);
                const response = await api.post(`/lessons/${lessonId}/attempts${params.size ? `?${params}` : ''}`);
                if (cancelled) return;
                if (response.data.exercises.length === 0) {
                    setError('Ehhez a leckéhez nem található feladat.');
                } else {
                    setAttempt(response.data);
                    setMatchingByExercise(response.data.matching || {});
                    setExercises(response.data.exercises);
                    const serverElapsed =
                        response.data.startedAt && response.data.serverNow
                            ? Math.max(
                                  0,
                                  (Date.parse(response.data.serverNow) - Date.parse(response.data.startedAt)) / 1000
                              )
                            : 0;
                    setElapsedTime(Math.floor(serverElapsed));
                    setStartTime(Date.now() - serverElapsed * 1000);
                }
            } catch (err) {
                if (cancelled) return;
                console.error('Error fetching exercises:', safeError(err));
                setError(err.response?.data?.message || 'Nem sikerült betölteni a feladatokat.');
            } finally {
                if (!cancelled) setIsLoading(false);
            }
        };

        fetchExercises();
        return () => {
            cancelled = true;
        };
    }, [challengeId, lessonId, replayDifficulty]);

    useEffect(() => {
        let timer;
        if (startTime && !isSubmitting && !lessonResult) {
            timer = setInterval(() => {
                setElapsedTime(Math.floor((Date.now() - startTime) / 1000));
            }, 1000);
        }
        return () => clearInterval(timer);
    }, [startTime, isSubmitting, lessonResult]);

    const progressPercentage = exercises.length > 0 ? (currentIndex / exercises.length) * 100 : 0;
    const currentExercise = exercises[currentIndex];
    const isMatching = currentExercise?.type === 'WORD_MATCHING';
    const matching = matchingByExercise[currentExercise?.exerciseId];
    const matchingFinished = !!matching?.finished;
    const exerciseFeedback = matchingFinished
        ? matching.correct
            ? { type: 'success', msg: 'Minden pár helyes!' }
            : {
                  type: 'danger',
                  msg: (
                      <>
                          Helytelen! Semmi baj, menjünk tovább. <UiIcon name="close" />
                      </>
                  ),
              }
        : feedback;

    useEffect(() => {
        if (matchingFinished) actionRef.current?.focus();
    }, [matchingFinished]);
    const canAdvance = isMatching
        ? challengeId
            ? matchingComplete(currentExercise.content.matching, currentAnswer)
            : !!matching?.finished
        : !!currentAnswer.trim();

    const isInputDisabled = isChecking || isSubmitting || !!(feedback && feedback.type !== 'warning');

    const handleAutoAddWords = () => {
        const unclicked = renderedWords.filter(w => !clickedWords.has(w));

        if (unclicked.length > 0) {
            api.post('/vocabulary/known-batch', { words: unclicked, courseId: attempt.courseId }).catch(err =>
                console.error('Auto-add sikertelen:', safeError(err))
            );
        }
    };

    const matchPair = async (wordId, meaningId) => {
        if (isChecking || matching?.finished) return;
        setIsChecking(true);
        setCheckError(null);
        try {
            const response = await api.post(
                `/lessons/${lessonId}/attempts/${attempt.attemptId}/exercises/${currentExercise.exerciseId}/match`,
                {
                    wordId,
                    meaningId,
                    revision: matching?.progress.revision ?? 0,
                }
            );
            setMatchingByExercise(previous => ({ ...previous, [currentExercise.exerciseId]: response.data }));
        } catch (err) {
            console.error('Hiba a szópárosítás ellenőrzésekor:', safeError(err));
            setCheckError('A párosítást nem sikerült ellenőrizni. Próbáld újra.');
        } finally {
            setIsChecking(false);
        }
    };

    const handleCheckOrNext = async () => {
        if (isChecking || isSubmitting || !canAdvance) return;
        setCheckError(null);
        if (isMatching) {
            finalizeAnswerAndMove();
            return;
        }
        if (!feedback || feedback.type === 'warning') {
            setIsChecking(true);

            const answer = currentAnswer.trim();
            const expectedHash = currentExercise.normalizedAnswerHash;
            const localHash =
                !challengeId && !currentExercise.audioUrl && currentExercise.type !== 'TRANSLATION' && expectedHash
                    ? generateHash(answer)
                    : null;
            if (localHash === null) {
                // Challenge feedback and translation use the allocated server snapshot.
                try {
                    const response = await api.post(
                        `/lessons/${lessonId}/attempts/${attempt.attemptId}/exercises/${currentExercise.exerciseId}/check`,
                        {
                            answer,
                        }
                    );

                    const { correct, almostCorrect, feedbackMessage, audioTranscript } = response.data;

                    if (correct) {
                        setFeedback({ type: 'success', msg: feedbackMessage, audioTranscript });
                        handleAutoAddWords();
                    } else if (almostCorrect) {
                        setFeedback({ type: 'warning', msg: feedbackMessage });
                    } else {
                        setFeedback({ type: 'danger', msg: feedbackMessage, audioTranscript });

                        if (!currentExercise.isRetry) {
                            setExercises(prev => [...prev, { ...currentExercise, isRetry: true }]);
                        }
                    }
                } catch (err) {
                    console.error('Hiba a backend ellenőrzés során:', safeError(err));
                    setCheckError('Nem sikerült ellenőrizni a választ. A válaszod megmaradt, próbáld újra.');
                } finally {
                    setIsChecking(false);
                }
            } else {
                // Ordinary non-translation practice keeps its public local-feedback optimization.
                try {
                    if (localHash === expectedHash) {
                        setFeedback({
                            type: 'success',
                            msg: (
                                <>
                                    Tökéletes! <UiIcon name="check" />
                                </>
                            ),
                        });
                        handleAutoAddWords();
                    } else {
                        setFeedback({
                            type: 'danger',
                            msg: (
                                <>
                                    Helytelen! Semmi baj, menjünk tovább. <UiIcon name="close" />
                                </>
                            ),
                        });

                        if (!currentExercise.isRetry) {
                            setExercises(prev => [...prev, { ...currentExercise, isRetry: true }]);
                        }
                    }
                } catch (err) {
                    console.error('Hiba a lokális hash ellenőrzés során:', safeError(err));
                    setCheckError('Nem sikerült ellenőrizni a választ. A válaszod megmaradt, próbáld újra.');
                } finally {
                    setIsChecking(false);
                }
            }
        } else {
            finalizeAnswerAndMove();
        }
    };

    const finalizeAnswerAndMove = () => {
        const finalAnswers = [
            ...collectedAnswers,
            {
                exerciseId: currentExercise.exerciseId,
                answer: isMatching && !challengeId ? encodeMatching(matching.progress.pairs) : currentAnswer.trim(),
                isRetry: !!currentExercise.isRetry,
            },
        ];

        setCollectedAnswers(finalAnswers);
        setCurrentAnswer('');
        setFeedback(null);
        setRenderedWords([]);
        setClickedWords(new Set());

        if (currentIndex < exercises.length - 1) {
            setCurrentIndex(prevIndex => prevIndex + 1);
        } else {
            submitLesson(finalAnswers);
        }
    };

    const submitLesson = async finalAnswers => {
        setIsSubmitting(true);
        setSubmissionError(null);
        const payload = {
            attemptId: attempt.attemptId,
            timeTakenSeconds: elapsedTime,
            answers: finalAnswers,
        };

        try {
            const endpoint = challengeId
                ? `/lessons/${lessonId}/submit?challengeId=${challengeId}`
                : `/lessons/${lessonId}/submit`;

            const response = await api.post(endpoint, payload);
            setLessonResult(response.data);

            if (refreshNotifications) {
                refreshNotifications();
            }

            if (refreshStreak) {
                void refreshStreak();
            } else
                try {
                    const userResponse = await api.get('/users/me');
                    await updateProfile(userResponse.data);
                } catch (fetchErr) {
                    console.warn('Failed to fetch fresh profile, initiating fallback update:', safeError(fetchErr));
                    const updatedUser = {
                        ...user,
                        xp: user.xp + (response.data.xpEarned || 0),
                        streak: response.data.newStreak !== undefined ? response.data.newStreak : user.streak,
                    };
                    await updateProfile(updatedUser);
                }
        } catch (err) {
            console.error('Submission error:', safeError(err));
            setSubmissionError(err.response?.data?.message || 'Nem sikerült beküldeni a válaszokat.');
        } finally {
            setIsSubmitting(false);
        }
    };

    if (lessonResult) {
        const isPassed = lessonResult.passed;
        const originalTotalQ = lessonResult.totalQuestionsCount || 1;
        const mistakesCount = lessonResult.mistakes ? lessonResult.mistakes.length : 0;
        const totalAttempts = originalTotalQ + mistakesCount;
        const totalCorrectAnswers = lessonResult.correctAnswersCount;
        const displayAccuracy = Math.round((totalCorrectAnswers / totalAttempts) * 100);
        const isAlreadyCompleted = isPassed && lessonResult.xpEarned === 0;
        const maxPotentialXp = originalTotalQ * 10;
        const lostXp = maxPotentialXp - lessonResult.xpEarned;

        return (
            <div className="min-vh-100 d-flex flex-column align-items-center text-light px-3 pb-5 pt-4">
                <div className="text-center mb-4">
                    <div
                        className="lesson-result-icon mb-3 d-inline-flex justify-content-center align-items-center rounded-circle shadow-lg"
                        style={{
                            backgroundColor: isPassed ? 'rgba(25, 135, 84, 0.2)' : 'rgba(220, 53, 69, 0.2)',
                            border: `4px solid ${isPassed ? '#198754' : '#dc3545'}`,
                        }}
                    >
                        <UiIcon name={isPassed ? 'trophy' : 'warning'} />
                    </div>
                    <h1 ref={headingRef} tabIndex={-1} className="fw-bold display-5 mb-2">
                        {isPassed ? 'Sikeres Lecke!' : 'Gyakorolj még egy kicsit!'}
                    </h1>
                    <p className="text-light opacity-75 fs-5 fst-italic">"{lessonResult.feedback}"</p>
                    <div className="d-flex flex-wrap justify-content-center gap-2">
                        {isPassed || challengeId ? (
                            <Button
                                variant="info"
                                size="lg"
                                className="fw-bold rounded-pill text-dark px-4"
                                onClick={() => navigate(challengeId ? '/friends' : '/dashboard')}
                            >
                                Visszatérés
                            </Button>
                        ) : (
                            <>
                                <Button
                                    variant="outline-info"
                                    size="lg"
                                    className="fw-bold rounded-pill"
                                    onClick={() => window.location.reload()}
                                >
                                    Újrapróbálom
                                </Button>
                                <Button variant="outline-secondary" onClick={() => navigate('/dashboard')}>
                                    Később folytatom
                                </Button>
                            </>
                        )}
                    </div>
                    <RewardBreakdown
                        credits={lessonResult?.rewardCredits}
                        challenge={Boolean(challengeId)}
                        awards={lessonResult.newAchievements}
                    />
                    <EarnedAchievements awards={lessonResult.newAchievements} />
                    <StreakCelebration awardedDay={lessonResult.streakAwardedDay} />
                    {(lessonResult.lessonMastered || lessonResult.topicMastered) && (
                        <div className="border border-success rounded p-3 mt-3">
                            <h2 className="h4">
                                {lessonResult.topicMastered ? 'Témakörmastery teljesítve!' : 'Leckemastery teljesítve!'}
                            </h2>
                            <p className="mb-0">
                                {'Minden elérhető nehézségi szintet sikeresen teljesítettél '}
                                {lessonResult.topicMastered ? 'ebben a témakörben' : 'ebben a leckében'}.
                            </p>
                        </div>
                    )}
                </div>

                {(lessonResult.isLevelUp || lessonResult.levelUp) && (
                    <div
                        className="reward-reveal mb-4 p-3 rounded-4 border border-warning w-100 d-flex align-items-center justify-content-center gap-3"
                        style={{
                            maxWidth: '600px',
                            backgroundColor: 'rgba(255, 193, 7, 0.15)',
                        }}
                    >
                        <UiIcon name="flame" className="fs-1" />
                        <div className="text-start">
                            <h2 className="h4 text-warning fw-bold mb-1">Szintet léptél!</h2>
                            <p className="text-light opacity-75 mb-0 small">
                                {'Kiválóan teljesítesz! A rendszer '}
                                <strong className="text-warning">{lessonResult.newDifficulty}</strong> szintre kapcsolt.
                            </p>
                        </div>
                    </div>
                )}

                {(lessonResult.isLevelDown || lessonResult.levelDown) && (
                    <div
                        className="mb-4 p-3 rounded-4 w-100 d-flex align-items-center justify-content-center gap-3 breathing-demote-banner"
                        style={{
                            maxWidth: '600px',
                            backgroundColor: 'rgba(255, 255, 255, 0.05)',
                        }}
                    >
                        <UiIcon name="trendDown" className="fs-1" />
                        <div className="text-start">
                            <h2 className="h4 text-secondary fw-bold mb-1">Kicsit visszavettünk a tempóból</h2>
                            <p className="text-light opacity-75 mb-0 small">
                                A rendszer <strong className="text-light">{lessonResult.newDifficulty}</strong> szintre
                                állított, hogy nyugodtan gyakorolhass.
                            </p>
                        </div>
                    </div>
                )}

                <Card
                    className="shadow-lg border-0 bg-dark text-light p-3 rounded-4 w-100 mb-4"
                    style={{ maxWidth: '600px' }}
                >
                    <Card.Body>
                        <Row className="lesson-result-stats text-center mb-4 g-3">
                            <Col>
                                <dl className="p-3 bg-secondary bg-opacity-25 rounded-4 border border-secondary h-100 mb-0 d-flex flex-column justify-content-center">
                                    <dt
                                        className="text-body-secondary text-uppercase fw-bold mb-2"
                                        style={{ fontSize: '0.75rem', letterSpacing: '1px' }}
                                    >
                                        Pontosság
                                    </dt>
                                    <dd
                                        className={`h3 fw-bold mb-0 ${displayAccuracy >= 60 ? 'text-success' : 'text-warning'}`}
                                    >
                                        {displayAccuracy}%
                                    </dd>
                                </dl>
                            </Col>
                            <Col>
                                <dl className="p-3 bg-secondary bg-opacity-25 rounded-4 border border-secondary h-100 mb-0 d-flex flex-column justify-content-center">
                                    <dt
                                        className="text-body-secondary text-uppercase fw-bold mb-2"
                                        style={{ fontSize: '0.75rem', letterSpacing: '1px' }}
                                    >
                                        Idő
                                    </dt>
                                    <dd className="h3 text-info fw-bold mb-0">
                                        <DurationText seconds={lessonResult.timeTakenSeconds ?? elapsedTime} />
                                    </dd>
                                </dl>
                            </Col>
                            <Col>
                                <dl className="p-3 bg-secondary bg-opacity-25 rounded-4 border border-secondary h-100 mb-0 d-flex flex-column justify-content-center">
                                    <dt
                                        className="text-body-secondary text-uppercase fw-bold mb-2"
                                        style={{ fontSize: '0.75rem', letterSpacing: '1px' }}
                                    >
                                        XP
                                    </dt>
                                    <dd className="mb-0">
                                        {isAlreadyCompleted ? (
                                            <>
                                                <p className="h4 text-secondary fw-bold mb-0">
                                                    0<UiIcon name="star" />
                                                </p>
                                                <span
                                                    className="text-info mt-1 d-block"
                                                    style={{ fontSize: '0.70rem', fontWeight: 'bold' }}
                                                >
                                                    Már teljesítve
                                                </span>
                                            </>
                                        ) : (
                                            <>
                                                <p className="h3 text-warning fw-bold mb-0">
                                                    +{lessonResult.xpEarned}
                                                    <UiIcon name="star" />
                                                </p>
                                                {lostXp > 0 && (
                                                    <span
                                                        className="text-danger mt-1 d-block"
                                                        style={{ fontSize: '0.75rem', fontWeight: 'bold' }}
                                                    >
                                                        -{lostXp} XP (hibák)
                                                    </span>
                                                )}
                                            </>
                                        )}
                                    </dd>
                                </dl>
                            </Col>
                        </Row>

                        <div className="d-flex flex-wrap gap-2 justify-content-between align-items-center p-3 mb-4 bg-black bg-opacity-25 rounded-3 border border-secondary">
                            <span className="text-light fw-bold">Helyes válaszok (próbálkozásokkal)</span>
                            <span className="fs-5 fw-bold text-info">
                                <span aria-hidden="true">
                                    {totalCorrectAnswers}{' '}
                                    <span className="text-body-secondary fs-6">/ {totalAttempts}</span>
                                </span>
                                <span lang="hu" className="visually-hidden">
                                    {totalAttempts} próbálkozásból {totalCorrectAnswers} helyes válasz
                                </span>
                            </span>
                        </div>

                        {lessonResult.mistakes && lessonResult.mistakes.length > 0 && (
                            <div className="mt-4 text-start">
                                <h2 className="h5 text-warning fw-bold mb-3 border-bottom border-secondary pb-2">
                                    Hibák áttekintése:
                                </h2>
                                {lessonResult.mistakes.map((mistake, idx) => {
                                    const mistakeExercise = exercises.find(
                                        exercise => exercise.exerciseId === mistake.exerciseId
                                    );
                                    const mistakeContent = mistakeExercise?.content || {};
                                    const imageAnswer = mistakeExercise?.type === 'IMAGE_SELECT';
                                    return (
                                        <div
                                            key={idx}
                                            className="bg-black bg-opacity-50 p-3 rounded-3 mb-3 border border-secondary"
                                        >
                                            <ExerciseAudio
                                                exercise={mistake.exercise}
                                                transcript={mistake.exercise?.content?.audioTranscript}
                                            />
                                            <p className="mb-2 text-light fw-bold">
                                                <LanguageText
                                                    text={mistake.question}
                                                    lang={mistakeContent.questionLang}
                                                    parts={mistakeContent.questionParts}
                                                />
                                            </p>
                                            <p className="mb-1 text-danger small fw-bold">
                                                <UiIcon name="close" />{' Te válaszod: '}
                                                <span
                                                    lang={mistake.submittedAnswer ? mistakeContent.answerLang : 'hu'}
                                                    className="fw-normal"
                                                >
                                                    {mistake.submittedAnswer
                                                        ? imageAnswer
                                                            ? `${mistake.submittedAnswer}. kép`
                                                            : mistake.submittedAnswer.replace(/[[\]]/g, '')
                                                        : '(Üresen hagyva)'}
                                                </span>
                                            </p>
                                            <p className="mb-0 text-success small fw-bold">
                                                <UiIcon name="check" />{' Helyes válasz: '}
                                                <span lang={mistakeContent.answerLang} className="fw-normal">
                                                    {imageAnswer
                                                        ? `${mistake.correctAnswer}. kép`
                                                        : mistake.correctAnswer}
                                                </span>
                                            </p>
                                        </div>
                                    );
                                })}
                            </div>
                        )}
                    </Card.Body>
                </Card>
            </div>
        );
    }
    if (isLoading || isSubmitting) {
        return (
            <div className="min-vh-100 d-flex flex-column justify-content-center align-items-center text-light">
                <Spinner animation="border" variant="info" className="mb-3" />
                <h1 ref={headingRef} tabIndex={-1} className="h5">
                    {isSubmitting ? 'Válaszok értékelése...' : 'Feladatok betöltése...'}
                </h1>
            </div>
        );
    }

    if (submissionError) {
        return (
            <Container className="mt-5 text-center">
                <h1 ref={headingRef} tabIndex={-1} className="h3">
                    {submissionError}
                </h1>
                <p>A válaszaid ezen az oldalon megmaradtak. Ellenőrizd a kapcsolatod, majd próbáld újra a mentést.</p>
                <Button onClick={() => submitLesson(collectedAnswers)}>Mentés újrapróbálása</Button>
            </Container>
        );
    }

    if (error) {
        return (
            <Container className="mt-5 text-center text-light">
                <h1 ref={headingRef} tabIndex={-1} className="h3 text-danger">
                    {error}
                </h1>
                <Button variant="outline-secondary" className="mt-3" onClick={() => navigate('/dashboard')}>
                    Vissza az áttekintéshez
                </Button>
            </Container>
        );
    }

    const renderExercise = () => {
        if (!currentExercise) return null;

        const { type, content } = currentExercise;

        const questionText = content?.question || '';

        const getTitle = () => {
            if (type === 'TRANSLATION') {
                const qLang = languageName(content?.questionLang);
                const aLang = languageName(content?.answerLang);
                return `Fordítás (${qLang} ➔ ${aLang})`;
            }
            switch (type) {
                case 'MULTIPLE_CHOICE':
                    return 'Válaszd ki a helyes opciót';
                case 'WORD_BANK':
                    return 'Rakd sorba a szavakat';
                case 'WORD_MATCHING':
                    return 'Párosítsd a szavakat';
                case 'IMAGE_CHOICE':
                    return 'Válaszd ki a képhez illő szót';
                case 'IMAGE_SELECT':
                    return 'Válaszd ki a kérdéshez illő képet';
                default:
                    return 'Feladat';
            }
        };
        const allowDictionary = hasCourseWords(content, attempt?.courseCode || user?.activeCourseCode);
        const courseDictionaryEnabled = attempt?.dictionaryEnabled ?? true;
        const Instruction = 'h1';

        return (
            <div className="d-flex flex-column align-items-center w-100">
                <Instruction
                    id="lesson-task-instruction"
                    lang="hu"
                    ref={headingRef}
                    tabIndex={0}
                    className="text-body-secondary fw-bold text-uppercase mb-3 d-block"
                    style={{ letterSpacing: '2px', fontSize: '0.9rem' }}
                >
                    {getTitle()}
                    <span className="visually-hidden">
                        . {currentIndex + 1}. feladat, összesen {exercises.length}.
                    </span>
                </Instruction>

                <ExerciseAudio key={`${currentExercise.exerciseId}:${currentIndex}`} exercise={currentExercise} />
                {questionText && (
                    <div
                        className="learning-player-question-panel mb-4 p-4 rounded-4 border border-info border-opacity-50 text-center w-100"
                        style={{
                            maxWidth: '800px',
                            backgroundColor: 'rgba(13, 202, 240, 0.05)',
                            borderWidth: '2px',
                            boxShadow: '0 0 20px rgba(13, 202, 240, 0.15)',
                        }}
                    >
                        <h2
                            tabIndex={0}
                            lang={content?.questionLang || 'hu'}
                            className="learning-player-question fw-bold text-light mb-0"
                        >
                            <ClickableText
                                key={`${currentExercise.exerciseId}:${currentIndex}`}
                                text={questionText}
                                lang={content?.questionLang}
                                languageParts={content?.questionParts}
                                disabled={!!challengeId || !allowDictionary}
                                hint={content?.hint}
                                hintDirection={content?.hintDirection}
                                source="LESSON"
                                onWordsFound={setRenderedWords}
                                onWordClick={word => setClickedWords(prev => new Set(prev).add(word))}
                            />
                        </h2>

                        {(!allowDictionary || !courseDictionaryEnabled) && content?.hint && (
                            <div
                                tabIndex={0}
                                role="note"
                                aria-labelledby="lesson-hint-title"
                                aria-describedby="lesson-hint-content"
                                className="d-inline-block text-start mt-2 px-3 py-2 rounded"
                                style={{ backgroundColor: 'rgba(13, 202, 240, 0.1)', borderLeft: '4px solid #0dcaf0' }}
                            >
                                <span
                                    id="lesson-hint-title"
                                    lang="hu"
                                    className="small text-light fw-bold text-uppercase"
                                    style={{ letterSpacing: '1px' }}
                                >
                                    <i className="bi bi-lightbulb me-2 text-warning"></i>Tipp a fordításhoz
                                </span>
                                <div id="lesson-hint-content" className="mt-1 small fw-medium text-body">
                                    <TranslationHint content={content} />
                                </div>
                            </div>
                        )}
                    </div>
                )}

                <div className="w-100" style={{ maxWidth: '700px' }}>
                    {type === 'IMAGE_CHOICE' && (
                        <ImageChoiceExercise
                            exercise={currentExercise}
                            currentAnswer={currentAnswer}
                            onAnswer={setCurrentAnswer}
                            disabled={isInputDisabled}
                        />
                    )}
                    {type === 'IMAGE_SELECT' && (
                        <ImageSelectExercise
                            exercise={currentExercise}
                            currentAnswer={currentAnswer}
                            onAnswer={setCurrentAnswer}
                            disabled={isInputDisabled}
                        />
                    )}

                    {type === 'WORD_BANK' && (
                        <WordBankExercise
                            key={`${currentExercise.exerciseId}:${currentIndex}`}
                            data={content}
                            onAnswer={setCurrentAnswer}
                            currentAnswer={currentAnswer}
                            disabled={isInputDisabled}
                        />
                    )}
                    {isMatching && (
                        <WordMatchingExercise
                            key={currentExercise.exerciseId}
                            board={content.matching}
                            status={matching}
                            onMatch={challengeId ? undefined : matchPair}
                            currentAnswer={currentAnswer}
                            onAnswer={setCurrentAnswer}
                            disabled={isInputDisabled}
                            showOutcome={false}
                        />
                    )}

                    {type === 'MULTIPLE_CHOICE' && (
                        <MultipleChoiceExercise
                            data={content}
                            currentAnswer={currentAnswer}
                            onAnswer={setCurrentAnswer}
                            disabled={isInputDisabled}
                        />
                    )}

                    {type === 'TRANSLATION' && (
                        <Form.Group className="mb-4 text-start" controlId="lesson-answer">
                            <Form.Label id="lesson-answer-label" lang="hu">
                                Válaszod
                            </Form.Label>
                            <Form.Control
                                as="textarea"
                                rows={3}
                                aria-labelledby="lesson-answer-label"
                                value={currentAnswer}
                                onChange={e => setCurrentAnswer(e.target.value)}
                                className="fs-4 p-4 rounded-4 shadow-none text-info fw-bold"
                                style={{
                                    backgroundColor: 'rgba(0, 0, 0, 0.3)',
                                    border: '2px solid rgba(13, 202, 240, 0.2)',
                                    resize: 'none',
                                }}
                                lang={content?.answerLang}
                                disabled={isInputDisabled}
                            />
                        </Form.Group>
                    )}
                </div>
            </div>
        );
    };

    let buttonText = isMatching ? 'Tovább' : 'Ellenőrzés';
    let buttonVariant = 'info';

    if (exerciseFeedback) {
        if (exerciseFeedback.type === 'warning') {
            buttonText = 'Újraellenőrzés';
            buttonVariant = 'warning';
        } else if (exerciseFeedback.type === 'success') {
            buttonText = 'Tovább';
            buttonVariant = 'success';
        } else {
            buttonText = 'Tovább';
            buttonVariant = 'danger';
        }
    }

    if (
        currentIndex === exercises.length - 1 &&
        (isMatching || (exerciseFeedback && exerciseFeedback.type !== 'warning'))
    ) {
        buttonText = 'Befejezés és Értékelés';
    }

    return (
        <VocabularyCourseProvider
            courseId={attempt?.courseId}
            courseCode={attempt?.courseCode}
            dictionaryEnabled={attempt?.dictionaryEnabled}
        >
            <div ref={stageRef} className="learning-player pb-5 text-light">
                <Container className="learning-player-shell core-lesson-shell">
                    {/* Progress Bar Header */}
                    {attempt && (
                        <p className="small text-body-secondary mb-2">
                            {attempt.manualPractice ? 'Kézzel választott ismétlés' : 'A lecke szintje'}{': '}
                            {attempt.difficulty}.{attempt.manualPractice && ' A dinamikus ajánlásod változatlan marad.'}
                        </p>
                    )}
                    {challengeId && (
                        <details lang="hu" className="small text-body-secondary mb-2">
                            <summary>Kihívás mód</summary>
                            <p className="mb-0 mt-1">
                                Az idő az első megnyitástól telik. A szünet és az offline idő is beleszámít.
                            </p>
                        </details>
                    )}
                    <div className="learning-player-progress mb-3">
                        <div className="learning-player-progress-row d-flex justify-content-between align-items-center mb-2 fw-bold text-light opacity-75 small">
                            <span style={{ width: '60px' }}>
                                <span aria-hidden="true">
                                    {currentIndex + 1} / {exercises.length}
                                </span>
                                <span lang="hu" className="visually-hidden">
                                    {currentIndex + 1}. feladat, összesen {exercises.length}.
                                </span>
                            </span>

                            <LiveDuration
                                id="lesson-elapsed-time"
                                seconds={elapsedTime}
                                label="Eltelt idő"
                                className="lesson-clock text-info fs-6 px-3 py-1 bg-dark rounded-pill border border-secondary"
                            />

                            <span className="text-end" style={{ width: '60px' }}>
                                {Math.round(progressPercentage)}%
                            </span>
                        </div>
                        <ProgressBar
                            style={{ height: '10px', backgroundColor: '#333' }}
                            className="rounded-pill border border-secondary"
                        >
                            <ProgressBar aria-label="Lecke előrehaladása" now={progressPercentage} variant="info" />
                        </ProgressBar>
                    </div>

                    {/* Quiz Card */}
                    <Card className="shadow-lg border-0 bg-dark text-light rounded-4">
                        <Card.Body className="learning-player-body p-3 p-md-4 text-center d-flex flex-column align-items-center">
                            {renderExercise()}

                            <div className="learning-player-actions lesson-actions d-grid mt-3 w-100">
                                <Button
                                    variant="outline-secondary"
                                    className="rounded-pill px-4"
                                    onClick={() => navigate('/dashboard')}
                                >
                                    Később folytatom
                                </Button>

                                <Button
                                    ref={actionRef}
                                    variant={buttonVariant}
                                    size="lg"
                                    className="lesson-check-action fw-bold rounded-pill shadow-sm"
                                    onClick={handleCheckOrNext}
                                    disabled={!canAdvance}
                                    aria-disabled={isChecking || isSubmitting || !canAdvance}
                                    aria-busy={isChecking || isSubmitting}
                                >
                                    <span className="lesson-action-sizing" aria-hidden="true">
                                        Befejezés és Értékelés
                                    </span>
                                    <span>
                                        {isChecking ? (
                                            <>
                                                <Spinner size="sm" animation="border" aria-hidden="true" /> Ellenőrzés…
                                            </>
                                        ) : (
                                            buttonText
                                        )}
                                    </span>
                                </Button>
                            </div>
                            <div className="lesson-check-feedback w-100">
                                <LearningFeedback feedback={exerciseFeedback} error={checkError} />
                                {feedback?.audioTranscript && (
                                    <p className="mt-2 mb-0 text-start">
                                        <strong>Leirat: </strong>
                                        <span lang={currentExercise?.content?.audioLang}>
                                            {feedback.audioTranscript}
                                        </span>
                                    </p>
                                )}
                            </div>
                        </Card.Body>
                    </Card>
                </Container>
            </div>
        </VocabularyCourseProvider>
    );
};

export default function LessonPlayerRoute() {
    const { user } = useAuth() || {};
    const { id } = useParams();
    const [params] = useSearchParams();
    return (
        <LessonPlayer
            key={`${getAuthEpoch()}-${user?.userId}-${id}-${params.get('challengeId') || ''}-${params.get('difficulty') || ''}`}
        />
    );
}
