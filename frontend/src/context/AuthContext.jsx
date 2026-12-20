import { safeError } from '../utils/safeError';
import { clearInvitation } from '../utils/invitationIntent';
import React, { createContext, useState, useEffect, useContext, useCallback, useRef } from 'react';
import axios from 'axios';
import api from '../services/api';
import { vocabularyApi } from '../services/vocabularyApi';
import { userApi } from '../services/userApi';
import { parseServerDate } from '../utils/dateUtils';
import { streakDay, streakDisplay } from '../utils/streak';
import {
    authSnapshot,
    beginAuthentication,
    endSession,
    getAccessToken,
    getAuthEpoch,
    isCurrentAuth,
    queueAuthCookieOperation,
    requireCurrentAuth,
    storeAccessToken,
    subscribeAuth,
} from '../services/authSession';

const AuthContext = createContext();
const COURSE_NOTICE = 'languageapp-course-change';
const revision = value =>
    Number.isSafeInteger(value?.activeCourseRevision) && value.activeCourseRevision >= 0
        ? value.activeCourseRevision
        : 0;
const courseKey = value =>
    JSON.stringify([value?.userId, value?.activeCourseId, value?.activeCourseCode, revision(value)]);
const mergeProfile = (current, data) => {
    if (!current) return { ...data, activeCourseRevision: revision(data) };
    const next = { ...current, ...data };
    if (
        data.streakStatus &&
        (parseServerDate(data.streakStatus.serverNow)?.getTime() ?? 0) <
            (parseServerDate(current.streakStatus?.serverNow)?.getTime() ?? 0)
    ) {
        next.streakStatus = current.streakStatus;
        next.streak = current.streak;
    }
    if (
        data.activeCourseId &&
        data.activeCourseId !== current.activeCourseId &&
        data.activeCourseRevision >= revision(current)
    ) {
        next.activeCourseName = data.activeCourseName;
        next.activeCourseFlagUrl = data.activeCourseFlagUrl;
        next.activeCourseDictionaryEnabled = data.activeCourseDictionaryEnabled;
        next.activeCourseStatus = data.activeCourseStatus;
    }
    if (!Number.isSafeInteger(data.activeCourseRevision) || data.activeCourseRevision < revision(current)) {
        next.activeCourseId = current.activeCourseId;
        next.activeCourseCode = current.activeCourseCode;
        next.activeCourseName = current.activeCourseName;
        next.activeCourseFlagUrl = current.activeCourseFlagUrl;
        next.activeCourseDictionaryEnabled = current.activeCourseDictionaryEnabled;
        next.activeCourseStatus = current.activeCourseStatus;
        next.activeCourseRevision = revision(current);
    }
    return next;
};
const broadcastCourse = user => {
    try {
        localStorage.setItem(
            COURSE_NOTICE,
            JSON.stringify({ userId: user.userId, revision: revision(user), nonce: crypto.randomUUID() })
        );
    } catch {
        /* Focus and notification reconciliation still work without browser storage. */
    }
};

export const AuthProvider = ({ children }) => {
    const [user, setUser] = useState(null);
    const userRef = useRef(null);
    const [vocabularyMap, setVocabularyMap] = useState({});
    const [loading, setLoading] = useState(true);
    const [startupError, setStartupError] = useState(false);
    const vocabularyRequest = useRef(0);
    const courseRequest = useRef(0);
    const courseQueue = useRef(Promise.resolve());
    const profileFlight = useRef(null);
    const [streakClock, setStreakClock] = useState(() => Date.now());

    const publishProfile = useCallback((data, snapshot) => {
        // An in-flight profile response can outlive the session that requested it.
        if (!data || !isCurrentAuth(snapshot)) return null;
        const current = userRef.current;
        if (current?.userId && data.userId && current.userId !== data.userId) return null;
        const next = mergeProfile(current, data);
        if (next.streakStatus && next.streakStatus !== current?.streakStatus) {
            const receivedAt = Date.now();
            next.streakClockOffset =
                (parseServerDate(next.streakStatus.serverNow)?.getTime() ?? receivedAt) - receivedAt;
            setStreakClock(receivedAt);
        }
        if (courseKey(current) !== courseKey(next)) {
            ++vocabularyRequest.current;
            setVocabularyMap({});
        }
        userRef.current = next;
        setUser(next);
        return next;
    }, []);
    const fetchVocabularyMap = useCallback(async (snapshot, selection = userRef.current) => {
        const request = ++vocabularyRequest.current;
        const scope = courseKey(selection);
        try {
            const response = await vocabularyApi.getVocabularyMap(selection?.activeCourseId);
            if (
                isCurrentAuth(snapshot) &&
                request === vocabularyRequest.current &&
                courseKey(userRef.current) === scope
            )
                setVocabularyMap(response.data);
        } catch (error) {
            if (isCurrentAuth(snapshot) && request === vocabularyRequest.current && !axios.isCancel(error))
                console.error('Hiba a szótérkép betöltésekor:', safeError(error));
        }
    }, []);
    const refreshProfile = useCallback(
        (afterSubmission = false) => {
            const snapshot = authSnapshot();
            if (!snapshot.token || !userRef.current?.userId) return Promise.resolve(false);
            if (!afterSubmission && profileFlight.current?.epoch === snapshot.epoch)
                return profileFlight.current.promise;
            const promise = (async () => {
                try {
                    const response = await api.get('/users/me', { skipGlobalError: true });
                    if (!isCurrentAuth(snapshot)) return false;
                    const next = publishProfile(response?.data, snapshot);
                    if (!next) return false;
                    if (!afterSubmission) await fetchVocabularyMap(snapshot, next);
                    return true;
                } catch (error) {
                    if (isCurrentAuth(snapshot) && [401, 403].includes(error.response?.status))
                        endSession(snapshot.epoch);
                    return false;
                }
            })();
            profileFlight.current = { epoch: snapshot.epoch, promise };
            void promise.finally(() => {
                if (profileFlight.current?.promise === promise) profileFlight.current = null;
            });
            return promise;
        },
        [publishProfile, fetchVocabularyMap]
    );
    const refreshStreak = useCallback(() => refreshProfile(true), [refreshProfile]);

    useEffect(() => {
        const nextDay = parseServerDate(user?.streakStatus?.nextDayAt)?.getTime();
        if (!nextDay) return;
        const offset = user.streakClockOffset || 0;
        const updateClock = () => setStreakClock(Date.now());
        let active = true;
        let timer;
        const rollOver = async () => {
            updateClock();
            if (!(await refreshStreak()) && active) timer = window.setTimeout(rollOver, 60_000);
        };
        timer = window.setTimeout(rollOver, Math.max(0, nextDay - (Date.now() + offset)));
        window.addEventListener('focus', updateClock);
        window.addEventListener('online', rollOver);
        document.addEventListener('visibilitychange', updateClock);
        return () => {
            active = false;
            window.clearTimeout(timer);
            window.removeEventListener('focus', updateClock);
            window.removeEventListener('online', rollOver);
            document.removeEventListener('visibilitychange', updateClock);
        };
    }, [user?.streakStatus, user?.streakClockOffset, refreshStreak]);
    const checkLoggedInUser = useCallback(async () => {
        const snapshot = authSnapshot();
        setStartupError(false);
        if (!snapshot.token) {
            setLoading(false);
            return;
        }
        setLoading(true);
        try {
            const response = await api.get('/users/me');
            requireCurrentAuth(snapshot);
            const next = publishProfile(response.data, snapshot);
            await fetchVocabularyMap(snapshot, next);
        } catch (error) {
            if (!isCurrentAuth(snapshot) || axios.isCancel(error)) return;
            if ([401, 403].includes(error.response?.status)) endSession(snapshot.epoch);
            else setStartupError(true);
        } finally {
            if (isCurrentAuth(snapshot)) setLoading(false);
        }
    }, [fetchVocabularyMap, publishProfile]);

    useEffect(() => {
        const unsubscribe = subscribeAuth(type => {
            ++vocabularyRequest.current;
            ++courseRequest.current;
            userRef.current = null;
            profileFlight.current = null;
            courseQueue.current = Promise.resolve();
            setUser(null);
            setVocabularyMap({});
            setStartupError(false);
            setLoading(false);
            if (type === 'external' && getAccessToken()) void checkLoggedInUser();
        });
        if (window.location.pathname === '/oauth2/redirect') setLoading(false);
        else void checkLoggedInUser();
        return unsubscribe;
    }, [checkLoggedInUser]);
    useEffect(() => {
        const onStorage = event => {
            if (event.key !== COURSE_NOTICE || !userRef.current) return;
            try {
                const hint = JSON.parse(event.newValue);
                // Storage is only a wake-up hint; all actual selection data is re-read from the server.
                if (
                    hint.userId === userRef.current.userId &&
                    Number.isSafeInteger(hint.revision) &&
                    hint.revision > revision(userRef.current)
                )
                    void refreshProfile();
            } catch {
                /* Ignore malformed or unrelated hints. */
            }
        };
        const onFocus = () => {
            if (userRef.current) void refreshProfile();
        };
        const onVisibility = () => {
            if (document.visibilityState === 'visible') onFocus();
        };
        window.addEventListener('storage', onStorage);
        window.addEventListener('focus', onFocus);
        window.addEventListener('course-catalog-updated', onFocus);
        document.addEventListener('visibilitychange', onVisibility);
        return () => {
            window.removeEventListener('storage', onStorage);
            window.removeEventListener('focus', onFocus);
            window.removeEventListener('course-catalog-updated', onFocus);
            document.removeEventListener('visibilitychange', onVisibility);
        };
    }, [refreshProfile]);

    const updateProfile = async userData => {
        const snapshot = authSnapshot();
        const next = publishProfile(userData, snapshot);
        if (next) await fetchVocabularyMap(snapshot, next);
    };
    const login = async (token, userData, rememberMe = false) => {
        const epoch = beginAuthentication(rememberMe);
        storeAccessToken(token, epoch);
        const next = publishProfile(userData, { epoch });
        await fetchVocabularyMap({ epoch }, next);
        requireCurrentAuth({ epoch });
    };
    const authenticate = async credentials => {
        const epoch = beginAuthentication(credentials.rememberMe);
        const response = await queueAuthCookieOperation(epoch, () =>
            api.post('/auth/login', credentials, {
                _authEpoch: epoch,
                timeout: 15000,
                skipGlobalError: true,
            })
        );
        requireCurrentAuth({ epoch });
        if (response.data.totpChallenge) return { challenge: response.data.totpChallenge, epoch };
        storeAccessToken(response.data.accessToken, epoch);
        const profile = await api.get('/users/me');
        requireCurrentAuth({ epoch });
        const next = publishProfile(profile.data, { epoch });
        await fetchVocabularyMap({ epoch }, next);
        requireCurrentAuth({ epoch });
    };
    const completeOAuthLogin = useCallback(
        async code => {
            const epoch = beginAuthentication(true);
            const exchange = await queueAuthCookieOperation(epoch, () =>
                api.post(
                    '/auth/oauth/exchange',
                    { code },
                    {
                        _authEpoch: epoch,
                        timeout: 15000,
                        skipGlobalError: true,
                    }
                )
            );
            requireCurrentAuth({ epoch });
            if (exchange.data.totpChallenge) return { challenge: exchange.data.totpChallenge, epoch };
            storeAccessToken(exchange.data.accessToken, epoch);
            const profile = await api.get('/users/me');
            requireCurrentAuth({ epoch });
            const next = publishProfile(profile.data, { epoch });
            // Authentication is complete; optional dictionary data must not hold the callback screen open.
            void fetchVocabularyMap({ epoch }, next);
            requireCurrentAuth({ epoch });
        },
        [fetchVocabularyMap, publishProfile]
    );
    const completeTotp = async ({ challenge, epoch }, code, rememberDevice) => {
        requireCurrentAuth({ epoch });
        const response = await queueAuthCookieOperation(epoch, () =>
            api.post(
                '/auth/totp',
                {
                    challenge,
                    code,
                    rememberDevice,
                },
                { _authEpoch: epoch, timeout: 15000, skipGlobalError: true }
            )
        );
        storeAccessToken(response.data.accessToken, epoch);
        const profile = await api.get('/users/me');
        requireCurrentAuth({ epoch });
        const next = publishProfile(profile.data, { epoch });
        void fetchVocabularyMap({ epoch }, next);
    };
    const logout = async (skipServerCall = false) => {
        clearInvitation();
        endSession();
        const epoch = getAuthEpoch();
        if (skipServerCall) return;
        try {
            await queueAuthCookieOperation(
                epoch,
                () =>
                    api.post('/auth/logout', null, {
                        _authEpoch: epoch,
                        _allowStaleAuthOperation: true,
                        timeout: 15000,
                        skipGlobalError: true,
                    }),
                true
            );
        } catch (error) {
            if (!axios.isCancel(error)) console.error('Error during server-side logout:', safeError(error));
        }
    };
    const changeLanguage = async courseId => {
        const snapshot = authSnapshot();
        const request = ++courseRequest.current;
        ++vocabularyRequest.current;
        setVocabularyMap({});
        const pending = courseQueue.current.then(async () => {
            requireCurrentAuth(snapshot);
            try {
                const response = await userApi.changeActiveCourse(
                    courseId,
                    revision(userRef.current),
                    crypto.randomUUID()
                );
                requireCurrentAuth(snapshot);
                const next = publishProfile(response.data, snapshot);
                if (next) broadcastCourse(next);
                return next;
            } catch (error) {
                if (isCurrentAuth(snapshot)) await refreshProfile();
                throw error;
            }
        });
        courseQueue.current = pending.catch(() => {});
        const next = await pending;
        requireCurrentAuth(snapshot);
        if (request !== courseRequest.current) return false;
        await fetchVocabularyMap(snapshot, next);
        return true;
    };
    const syncXp = useCallback(
        (userId, xp) => {
            if (!Number.isFinite(xp) || xp < 0 || userRef.current?.userId !== userId) return;
            publishProfile({ userId, xp }, authSnapshot());
        },
        [publishProfile]
    );
    const syncCourseSelection = useCallback(
        (ownerId, data) => {
            if (
                userRef.current?.userId !== ownerId ||
                !data?.activeCourseId ||
                !Number.isSafeInteger(data.activeCourseRevision) ||
                data.activeCourseRevision < revision(userRef.current)
            )
                return false;
            const snapshot = authSnapshot();
            const metadata = Object.fromEntries(
                ['activeCourseName', 'activeCourseFlagUrl', 'activeCourseStatus', 'activeCourseDictionaryEnabled']
                    .filter(key => data[key] !== undefined)
                    .map(key => [key, data[key]])
            );
            if (data.activeCourseRevision === revision(userRef.current)) {
                if (
                    data.activeCourseId === userRef.current.activeCourseId &&
                    Object.keys(metadata).some(key => metadata[key] !== userRef.current[key])
                )
                    publishProfile(
                        {
                            userId: ownerId,
                            activeCourseId: data.activeCourseId,
                            activeCourseRevision: data.activeCourseRevision,
                            ...metadata,
                        },
                        snapshot
                    );
                return false;
            }
            const next = publishProfile(
                {
                    userId: ownerId,
                    activeCourseId: data.activeCourseId,
                    activeCourseCode: data.activeCourseCode,
                    activeCourseRevision: data.activeCourseRevision,
                    ...metadata,
                },
                snapshot
            );
            if (next) {
                broadcastCourse(next);
                void fetchVocabularyMap(snapshot, next);
                return true;
            }
            return false;
        },
        [publishProfile, fetchVocabularyMap]
    );
    const updateCurrentUser = update => {
        const current = userRef.current;
        if (current) publishProfile(typeof update === 'function' ? update(current) : update, authSnapshot());
    };

    if (loading)
        return (
            <div className="d-flex justify-content-center align-items-center vh-100">
                <div className="spinner-border text-primary" role="status">
                    <span className="visually-hidden">Betöltés…</span>
                </div>
            </div>
        );
    if (startupError)
        return (
            <main className="container py-5">
                <h1 className="h3">A bejelentkezés ellenőrzése nem sikerült</h1>
                <p role="alert">Ellenőrizd a kapcsolatot, majd próbáld újra. A munkamenetedet megőriztük.</p>
                <button type="button" className="btn btn-primary me-2" onClick={checkLoggedInUser}>
                    Újrapróbálás
                </button>
                <button type="button" className="btn btn-outline-secondary" onClick={() => logout()}>
                    Kijelentkezés
                </button>
            </main>
        );

    const serverTime = streakClock + (user?.streakClockOffset || 0);
    const streak = streakDisplay(user?.streakStatus, user?.streak, serverTime);
    return (
        <AuthContext.Provider
            value={{
                user,
                streak,
                streakToday: streakDay(serverTime),
                refreshStreak,
                setUser: updateCurrentUser,
                login,
                authenticate,
                completeOAuthLogin,
                completeTotp,
                logout,
                vocabularyMap,
                refreshVocabulary: () => fetchVocabularyMap(authSnapshot()),
                changeLanguage,
                updateProfile,
                refreshProfile,
                syncXp,
                syncCourseSelection,
            }}
        >
            {children}
        </AuthContext.Provider>
    );
};

// eslint-disable-next-line react-refresh/only-export-components
export const useAuth = () => useContext(AuthContext);
