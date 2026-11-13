const budapestDay = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Europe/Budapest' });

export function streakDay(timestamp = Date.now()) {
    return budapestDay.format(timestamp);
}

export function streakDisplay(status, fallbackDays, now) {
    if (!status) return { days: fallbackDays || 0, completedToday: false };
    const today = streakDay(now);
    const yesterday = new Date(today + 'T00:00:00Z');
    yesterday.setUTCDate(yesterday.getUTCDate() - 1);
    const completedToday = status.lastActivityDay === today;
    const active = completedToday || status.lastActivityDay === yesterday.toISOString().slice(0, 10);
    return { days: active ? status.days : 0, completedToday };
}
