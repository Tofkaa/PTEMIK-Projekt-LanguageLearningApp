import { useEffect, useState } from 'react';
import { useAuth } from '../context/AuthContext';
import { streakDay } from '../utils/streak';
import UiIcon from './UiIcon';

const shownInThisTab = new Set();

function claimCelebration(userId, day) {
    const key = `languageapp-streak-celebration:${userId}`;
    const attempt = `${key}:${day}`;
    if (shownInThisTab.has(attempt)) return false;
    shownInThisTab.add(attempt);
    try {
        if (localStorage.getItem(key) === day) return false;
        localStorage.setItem(key, day);
    } catch { /* The current tab still remembers the celebration when storage is unavailable. */ }
    return true;
}

export default function StreakCelebration({ awardedDay }) {
    const { user, streakToday } = useAuth() || {};
    const userId = user?.userId;
    const today = streakToday || streakDay();
    const [celebratedDay, setCelebratedDay] = useState(null);

    useEffect(() => {
        if (!userId || awardedDay !== today) return;
        const frame = requestAnimationFrame(() => {
            if (claimCelebration(userId, awardedDay)) setCelebratedDay(awardedDay);
        });
        return () => cancelAnimationFrame(frame);
    }, [userId, today, awardedDay]);

    if (!celebratedDay || celebratedDay !== today) return null;
    return <p role="status" className="reward-reveal d-flex align-items-center justify-content-center gap-2 fw-bold mb-3">
        <UiIcon name="flame" className="streak-flame streak-flame-lit" />
        Teljesítetted a mai napi sorozatot!
    </p>;
}
