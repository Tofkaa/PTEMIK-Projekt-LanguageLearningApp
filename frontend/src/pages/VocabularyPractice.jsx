import UiIcon from '../components/UiIcon';
import RewardBreakdown from '../components/RewardBreakdown';
import { safeError } from '../utils/safeError';
import EarnedAchievements from '../components/EarnedAchievements';
import StreakCelebration from '../components/StreakCelebration';
import StreakIndicator from '../components/StreakIndicator';
import { useState, useEffect, useRef } from 'react';
import { Container, Card, Button, ProgressBar, Spinner, Form } from 'react-bootstrap';
import { useNavigate } from 'react-router-dom';
import api from '../services/api.jsx';
import { useNotifications } from '../context/NotificationContext.jsx';
import MultipleChoiceExercise from '../components/exercises/MultipleChoiceExercise';
import WordBankExercise from '../components/exercises/WordBankExercise';
import WordMatchingExercise from '../components/exercises/WordMatchingExercise';
import { encodeMatching } from '../utils/wordMatching';
import LearningFeedback from '../components/LearningFeedback';
import useStageFocus from '../hooks/useStageFocus';
import LanguageText from '../components/LanguageText';
import { exerciseTypeLabel } from '../utils/exerciseTypeLabel';
import { useAuth } from '../context/AuthContext';
import { getAuthEpoch } from '../services/authSession';
import GoogleTranslationAttribution from '../components/GoogleTranslationAttribution';

const VocabularyPractice = () => {
    const { user } = useAuth();
    return (
        <VocabularySession
            key={JSON.stringify([
                getAuthEpoch(),
                user?.userId,
                user?.activeCourseCode,
                user?.activeCourseId,
                user?.activeCourseRevision,
            ])}
            courseId={user?.activeCourseId}
        />
    );
};

const VocabularySession = ({ courseId }) => {
    const navigate = useNavigate();
    const { streak, refreshStreak } = useAuth();
    const { refreshNotifications } = useNotifications();
    const [exercises, setExercises] = useState([]);
    const [attemptId, setAttemptId] = useState(null);
    const [currentIndex, setCurrentIndex] = useState(0);
    const [isLoading, setIsLoading] = useState(true);
    const [currentAnswer, setCurrentAnswer] = useState('');
    const [matchingByExercise, setMatchingByExercise] = useState({});
    const [isChecking, setIsChecking] = useState(false);
    const [feedback, setFeedback] = useState(null);
    const [error, setError] = useState(null);
    const [results, setResults] = useState([]);
    const [isCompleted, setIsCompleted] = useState(false);
    const [sessionSummary, setSessionSummary] = useState(null);
    const [saveError, setSaveError] = useState(null);
    const actionRef = useRef(null);
    const alive = useRef(false);
    const submission = useRef(null);
    const checking = useRef(false);
    const stageRef = useRef(null);
    const headingRef = useStageFocus(
        isLoading
            ? 'loading'
            : error
              ? 'error'
              : isCompleted
                ? 'result'
                : exercises.length
                  ? `question-${currentIndex}`
                  : 'empty',
        stageRef
    );
    const currentEx = exercises[currentIndex];
    const isMatching = currentEx?.type === 'WORD_MATCHING';
    const matching = matchingByExercise[currentEx?.exerciseId];
    const checked = isMatching ? matching?.finished : !!feedback;
    const exerciseFeedback =
        isMatching && matching?.finished
            ? matching.correct
                ? { type: 'success', msg: 'Minden pár helyes.' }
                : { type: 'danger', msg: 'Elfogyott a hibakeret. A feladat hibás.' }
            : feedback;

    useEffect(() => {
        const controller = new AbortController();
        let active = true;
        alive.current = true;
        const fetchDynamicExercises = async () => {
            try {
                const response = await api.post(
                    '/vocabulary/practice/start',
                    { courseId },
                    { signal: controller.signal, skipGlobalError: true }
                );
                if (!active) return;
                setAttemptId(response.data.attemptId);
                setMatchingByExercise(response.data.matching || {});
                if (response.data.exercises.length === 0) {
                    setExercises([]);
                } else {
                    setExercises(response.data.exercises);
                }
            } catch (err) {
                if (!active) return;
                console.error('Hiba a dinamikus gyakorlás lekérésekor:', safeError(err));
                setError(
                    err.response?.status === 409
                        ? 'A kurzus megváltozott. Nyisd meg újra a gyakorlást.'
                        : 'Nem sikerült betölteni a gyakorló feladatokat.'
                );
            } finally {
                if (active) setIsLoading(false);
            }
        };

        fetchDynamicExercises();
        return () => {
            active = false;
            alive.current = false;
            controller.abort();
            submission.current?.abort();
        };
    }, [courseId]);

    const handleCheckAnswer = async () => {
        if (feedback || isChecking || checking.current || !currentAnswer.trim()) return;
        checking.current = true;
        actionRef.current?.focus();
        const currentEx = exercises[currentIndex];
        const controller = new AbortController();
        submission.current = controller;
        setIsChecking(true);
        setSaveError(null);
        try {
            const response = await api.post(
                '/vocabulary/practice/check',
                {
                    attemptId,
                    exerciseId: currentEx.exerciseId,
                    answer: currentAnswer,
                },
                { signal: controller.signal, skipGlobalError: true }
            );
            if (!alive.current || controller.signal.aborted) return;
            const checked = response.data;
            setCurrentAnswer(checked.answer);
            setFeedback(
                checked.correct
                    ? {
                          type: 'success',
                          msg: (
                              <>
                                  Tökéletes! <UiIcon name="check" />
                              </>
                          ),
                      }
                    : {
                          type: 'danger',
                          msg: (
                              <>
                                  {'Helytelen! A helyes válasz: '}
                                  <span lang={currentEx.answerLang || 'hu'}>{checked.correctAnswer}</span>{' '}
                                  <UiIcon name="close" />
                              </>
                          ),
                      }
            );
            setResults(prev => [
                ...prev.filter(item => item.exerciseId !== currentEx.exerciseId),
                { exerciseId: currentEx.exerciseId, answer: checked.answer },
            ]);
        } catch (err) {
            if (!alive.current || controller.signal.aborted) return;
            if (err.response?.status === 409) {
                setError(err.response?.data?.message || 'A kurzus megváltozott. Nyisd meg újra a gyakorlást.');
                return;
            }
            console.error('Hiba a válasz ellenőrzésekor:', safeError(err));
            setSaveError('Nem sikerült ellenőrizni a választ. A válaszod megmaradt, próbáld újra az ellenőrzést.');
        } finally {
            checking.current = false;
            if (alive.current && !controller.signal.aborted) setIsChecking(false);
        }
    };

    const matchPair = async (wordId, meaningId) => {
        if (checking.current || matching?.finished) return;
        checking.current = true;
        const controller = new AbortController();
        submission.current = controller;
        setIsChecking(true);
        setSaveError(null);
        try {
            const response = await api.post(
                `/vocabulary/practice/${attemptId}/exercises/${currentEx.exerciseId}/match`,
                {
                    wordId,
                    meaningId,
                    revision: matching?.progress.revision ?? 0,
                },
                { signal: controller.signal, skipGlobalError: true }
            );
            if (alive.current && !controller.signal.aborted) {
                setMatchingByExercise(previous => ({ ...previous, [currentEx.exerciseId]: response.data }));
            }
        } catch (err) {
            if (!alive.current || controller.signal.aborted) return;
            if (err.response?.status === 409) {
                setError(err.response?.data?.message || 'A szókártyák megváltoztak. Nyisd meg újra a gyakorlást.');
            } else {
                setSaveError('A párosítást nem sikerült ellenőrizni. Próbáld újra.');
            }
        } finally {
            checking.current = false;
            if (alive.current && !controller.signal.aborted) setIsChecking(false);
        }
    };

    const handleNext = async () => {
        if (!checked || isChecking) return;
        const finalResults = isMatching
            ? [
                  ...results.filter(item => item.exerciseId !== currentEx.exerciseId),
                  {
                      exerciseId: currentEx.exerciseId,
                      answer: encodeMatching(matching.progress.pairs),
                  },
              ]
            : results;
        if (currentIndex < exercises.length - 1) {
            if (isMatching) setResults(finalResults);
            setCurrentIndex(prev => prev + 1);
            setCurrentAnswer('');
            setFeedback(null);
            return;
        }
        setIsChecking(true);
        setSaveError(null);
        const controller = new AbortController();
        submission.current = controller;
        try {
            const response = await api.post(
                '/vocabulary/practice/submit',
                {
                    attemptId,
                    results: finalResults,
                },
                { signal: controller.signal, skipGlobalError: true }
            );
            if (!alive.current || controller.signal.aborted) return;
            setSessionSummary(response.data);
            setIsCompleted(true);
            refreshNotifications?.();
            void refreshStreak?.();
        } catch (err) {
            if (!alive.current || controller.signal.aborted) return;
            if (err.response?.status === 409) {
                setError(err.response?.data?.message || 'A kurzus megváltozott. Nyisd meg újra a gyakorlást.');
                return;
            }
            console.error('Hiba az eredmények mentésekor:', safeError(err));
            setSaveError('Nem sikerült menteni az eredményeket. A válaszaid megmaradtak, próbáld újra a mentést.');
        } finally {
            if (alive.current) setIsChecking(false);
        }
    };

    if (isLoading) {
        return (
            <div className="min-vh-100 d-flex flex-column justify-content-center align-items-center text-light">
                <Spinner animation="border" variant="info" className="mb-3" />
                <h1 ref={headingRef} tabIndex={-1} className="h5">
                    Dinamikus gyakorlás generálása...
                </h1>
            </div>
        );
    }

    if (error) {
        return (
            <Container className="min-vh-100 d-flex flex-column justify-content-center align-items-center text-center text-light">
                <h1 ref={headingRef} tabIndex={-1} className="h3 text-danger mb-4">
                    {error}
                </h1>
                <Button variant="outline-secondary" onClick={() => navigate('/dashboard')}>
                    Vissza a Dashboardra
                </Button>
            </Container>
        );
    }

    if (exercises.length === 0) {
        return (
            <Container className="min-vh-100 d-flex flex-column justify-content-center align-items-center text-center text-light">
                <div aria-hidden="true" className="mb-4" style={{ fontSize: '4rem' }}>
                    <UiIcon name="trophy" />
                </div>
                <h1 ref={headingRef} tabIndex={-1} className="h2 fw-bold mb-3">
                    Nincs elég szó a gyakorláshoz!
                </h1>
                <p className="text-light opacity-75 mb-4">
                    Gyűjts még szavakat a leckékből vagy a szótárból, hogy indíthass egy dinamikus sessiont.
                </p>
                <Button variant="info" size="lg" className="rounded-pill fw-bold" onClick={() => navigate('/hub')}>
                    Vissza a Szótárba
                </Button>
            </Container>
        );
    }

    if (isCompleted) {
        return (
            <Container className="min-vh-100 d-flex flex-column justify-content-center align-items-center text-center text-light">
                <div aria-hidden="true" className="mb-4" style={{ fontSize: '4rem' }}>
                    <UiIcon name="book" />
                </div>
                <h1 ref={headingRef} tabIndex={-1} className="h2 fw-bold mb-3">
                    Dinamikus gyakorlás teljesítve!
                </h1>

                {sessionSummary ? (
                    <div
                        className="bg-dark p-4 rounded-4 border border-secondary mb-4 w-100 shadow-lg"
                        style={{ maxWidth: '400px' }}
                    >
                        <h2 className="h4 text-info fw-bold mb-4">Eredmények</h2>
                        <p className="fs-5 mb-2 d-flex justify-content-between">
                            <span>
                                <UiIcon name="check" /> Helyes:
                            </span>
                            <span className="text-success fw-bold">
                                <span aria-hidden="true">
                                    {sessionSummary.correctCount} / {sessionSummary.totalQuestions}
                                </span>
                                <span lang="hu" className="visually-hidden">
                                    {sessionSummary.totalQuestions} feladatból {sessionSummary.correctCount} helyes
                                    válasz
                                </span>
                            </span>
                        </p>
                        <p className="fs-5 mb-2 d-flex justify-content-between">
                            <span>
                                <UiIcon name="star" /> Szerzett XP:
                            </span>
                            <span className="text-warning fw-bold">+{sessionSummary.earnedXp}</span>
                        </p>
                        {sessionSummary.rewards && (
                            <div className="small text-start mb-3" aria-label="XP-jutalom részletei">
                                <p className="mb-1">
                                    Automatikus jutalmazásból: +{sessionSummary.rewards.automaticXp} XP.
                                </p>
                                <p className="mb-1">Saját jelentésekből: +{sessionSummary.rewards.personalXp} XP.</p>
                                <p className="mb-0">
                                    Napi saját XP a kör lezárásakor: {sessionSummary.rewards.personalXpToday}{' / '}
                                    {sessionSummary.rewards.dailyPersonalXpLimit}.
                                </p>
                            </div>
                        )}
                        <p className="small text-light opacity-75">
                            A kézzel felvett közös jelentés is automatikus jutalmazású. A saját jelentésű szavakért
                            csökkentett XP jár, a hozzájuk kapcsolódó bónusszal együtt napi 50 XP-ig. A keret elérése
                            után az SRS-haladásod továbbra is frissül.
                        </p>
                        <hr className="border-secondary" />
                        <p className="fs-5 mb-0 d-flex justify-content-between">
                            <span>Napi sorozat</span>
                            <StreakIndicator streak={streak || { days: sessionSummary.newStreak }} />
                        </p>
                    </div>
                ) : (
                    <p className="text-light opacity-75 mb-4">
                        Sikeresen végigmentél a vegyes tesztsorozaton. Remek munkát végeztél!
                    </p>
                )}

                <RewardBreakdown credits={sessionSummary?.rewardCredits} awards={sessionSummary?.newAchievements} />
                <EarnedAchievements awards={sessionSummary?.newAchievements} />
                <StreakCelebration awardedDay={sessionSummary?.streakAwardedDay} />
                <Button
                    variant="success"
                    size="lg"
                    className="rounded-pill fw-bold shadow-sm mt-4"
                    onClick={() => navigate('/hub')}
                >
                    Vissza a Szótárba
                </Button>
            </Container>
        );
    }

    const progressPercentage = (currentIndex / exercises.length) * 100;
    const questionLang = currentEx.questionLang || 'hu';
    // Focus announcements may flatten mixed-language descendants into one voice.
    // Keep instructions separate and make the explicitly authored foreign text reachable by Tab.
    const mixedQuestion =
        Array.isArray(currentEx.questionParts) &&
        currentEx.questionParts.every(part => typeof part?.text === 'string' && typeof part?.lang === 'string') &&
        currentEx.questionParts.map(part => part.text).join('') === currentEx.question &&
        currentEx.questionParts.some(part => part.lang !== questionLang && part.text.trim());

    return (
        <div ref={stageRef} className="learning-player pb-5 text-light">
            <Container className="learning-player-shell learning-player-shell-narrow d-flex flex-column align-items-center">
                {/* Progress bar */}
                <div className="learning-player-progress w-100 mb-4" style={{ maxWidth: '600px' }}>
                    <div className="learning-player-progress-row d-flex justify-content-between align-items-center mb-2 fw-bold text-light opacity-75 small">
                        <span>
                            <span aria-hidden="true">
                                Feladat: {currentIndex + 1} / {exercises.length}
                            </span>
                            <span lang="hu" className="visually-hidden">
                                {currentIndex + 1}. feladat, összesen {exercises.length}.
                            </span>
                        </span>
                        <span className="text-uppercase text-info">{exerciseTypeLabel(currentEx.type)}</span>
                    </div>
                    <ProgressBar
                        now={progressPercentage}
                        variant="info"
                        style={{ height: '10px', backgroundColor: '#333' }}
                        className="rounded-pill border border-secondary"
                    >
                        <ProgressBar
                            aria-label="Szókincsgyakorlás előrehaladása"
                            now={progressPercentage}
                            variant="info"
                        />
                    </ProgressBar>
                </div>

                {/* Card container */}
                <Card
                    className="shadow-lg border-0 bg-dark text-light rounded-4 w-100 mb-4 text-center"
                    style={{ maxWidth: '600px' }}
                >
                    <Card.Body className="learning-player-body p-4 p-md-5">
                        <h1
                            ref={headingRef}
                            tabIndex={-1}
                            lang="hu"
                            className={mixedQuestion ? 'h6 fw-bold text-body mb-3' : 'h4 fw-bold text-body mb-4'}
                        >
                            {mixedQuestion ? (
                                <>
                                    <span>
                                        {currentEx.type === 'MULTIPLE_CHOICE'
                                            ? 'Válaszd ki a helyes opciót'
                                            : currentEx.answerLang === 'hu'
                                              ? 'Fordítsd le magyarra'
                                              : 'Fordítás'}
                                        .
                                    </span>
                                    <span lang="hu" className="visually-hidden">
                                        {' '}
                                        {currentIndex + 1}. feladat, összesen {exercises.length}. Az idegen nyelvű
                                        szöveg Tab billentyűvel is elérhető.
                                    </span>
                                </>
                            ) : (
                                <>
                                    <span lang="hu" className="visually-hidden">
                                        {exerciseTypeLabel(currentEx.type)}. {currentIndex + 1}{'. feladat, összesen '}
                                        {exercises.length}{'. '}
                                    </span>
                                    <LanguageText
                                        text={currentEx.question}
                                        lang={questionLang}
                                        parts={currentEx.questionParts}
                                    />
                                </>
                            )}
                        </h1>
                        {mixedQuestion && (
                            <h2 lang={questionLang} className="h4 fw-bold text-body mb-4">
                                <LanguageText
                                    text={currentEx.question}
                                    lang={questionLang}
                                    parts={currentEx.questionParts}
                                    focusForeignParts
                                />
                            </h2>
                        )}

                        <GoogleTranslationAttribution provider={currentEx.provider} />

                        {/* RENDER BASED ON EXERCISE TYPE */}
                        {currentEx.type === 'MULTIPLE_CHOICE' && (
                            <MultipleChoiceExercise
                                data={{ options: currentEx.options, answerLang: currentEx.answerLang || 'hu' }}
                                currentAnswer={currentAnswer}
                                onAnswer={setCurrentAnswer}
                                disabled={isChecking || !!feedback}
                            />
                        )}

                        {currentEx.type === 'WORD_BANK' && (
                            <div className="my-4">
                                <WordBankExercise
                                    key={currentEx.exerciseId}
                                    data={{ options: currentEx.options, answerLang: currentEx.answerLang }}
                                    currentAnswer={currentAnswer}
                                    onAnswer={setCurrentAnswer}
                                    disabled={isChecking || !!feedback}
                                />
                            </div>
                        )}
                        {isMatching && (
                            <WordMatchingExercise
                                key={currentEx.exerciseId}
                                board={currentEx.matching}
                                status={matching}
                                onMatch={matchPair}
                                disabled={isChecking}
                                showOutcome={false}
                            />
                        )}

                        {currentEx.type === 'TRANSLATION' && (
                            <Form.Group className="my-4" controlId="vocabulary-answer">
                                <Form.Label id="vocabulary-answer-label" lang="hu">
                                    Válaszod
                                </Form.Label>
                                <Form.Control
                                    type="text"
                                    aria-labelledby="vocabulary-answer-label"
                                    value={currentAnswer}
                                    onChange={e => setCurrentAnswer(e.target.value)}
                                    className="bg-black text-info text-center fs-4 py-3 rounded-pill border-secondary shadow-none fw-bold"
                                    lang={currentEx.answerLang || 'hu'}
                                    disabled={isChecking || !!feedback}
                                    onKeyDown={e => {
                                        if (e.key === 'Enter' && currentAnswer.trim() && !isChecking) {
                                            handleCheckAnswer();
                                        }
                                    }}
                                />
                            </Form.Group>
                        )}
                    </Card.Body>
                </Card>

                {/* Action button */}
                <div className="w-100 d-flex flex-column gap-3" style={{ maxWidth: '600px' }}>
                    <Button
                        ref={actionRef}
                        variant="info"
                        size="lg"
                        className="rounded-pill fw-bold py-3 text-dark shadow-sm"
                        onClick={checked ? handleNext : handleCheckAnswer}
                        disabled={!checked && (isMatching || !currentAnswer.trim())}
                        aria-disabled={isChecking || (!checked && (isMatching || !currentAnswer.trim()))}
                        aria-busy={isChecking}
                    >
                        {isChecking ? (
                            <>
                                <Spinner size="sm" animation="border" aria-hidden="true" />{' '}
                                {checked ? 'Mentés folyamatban...' : 'Ellenőrzés folyamatban...'}
                            </>
                        ) : !checked && !isMatching ? (
                            'Ellenőrzés'
                        ) : saveError && checked ? (
                            'Mentés újrapróbálása'
                        ) : currentIndex < exercises.length - 1 ? (
                            'Következő feladat'
                        ) : (
                            'Befejezés és mentés'
                        )}
                    </Button>
                    <Button
                        variant="link"
                        className="text-secondary text-decoration-none"
                        onClick={() => navigate('/hub')}
                    >
                        Kilépés a Szótárba
                    </Button>
                </div>
                <div className="lesson-check-feedback w-100" style={{ maxWidth: '600px' }}>
                    <LearningFeedback feedback={exerciseFeedback} error={saveError} />
                </div>
            </Container>
        </div>
    );
};

export default VocabularyPractice;
