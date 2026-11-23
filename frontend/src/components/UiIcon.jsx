import { achievementIcons } from '../utils/achievementIcons';

const paths = {
    chart: 'M4 4v16h16M8 16v-4m4 4V8m4 8v-6',
    school: 'M3 20h18M5 20V9l7-5 7 5v11M10 20v-6h4v6M8 10h.01m8 0h.01',
    globe: 'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0ZM2 12h20M12 2a15 15 0 0 1 0 20 15 15 0 0 1 0-20Z',
    shield: 'M12 22s7-3 7-10V5l-7-3-7 3v7c0 7 7 10 7 10Z',
    contrast: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM12 3v18m0-18a9 9 0 0 1 0 18Z',
    sun: 'M16 12a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM12 2v2m0 16v2M2 12h2m16 0h2M5 5l2 2m10 10 2 2m0-14-2 2M7 17l-2 2',
    moon: 'M20 15a8.5 8.5 0 0 1-11-11 9 9 0 1 0 11 11Z',
    cards: 'M5 4h10a2 2 0 0 1 2 2v12H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2Zm15 4v11a2 2 0 0 1-2 2H7m0-12h6m-6 4h4',
    bolt: 'm13 2-9 12h7l-1 8 10-12h-7l1-8Z',
    refresh: 'M20 7v5h-5m5 0a8 8 0 0 0-14-5L4 9m0 8v-5h5m-5 0a8 8 0 0 0 14 5l2-2',
    arrow: 'M4 12h15m-6-6 6 6-6 6',
    check: 'm5 12 4 4L19 6',
    settings: 'M4 6h16M4 12h16M4 18h16M9 3v6m6 0v6m-4 0v6',
    calendar: 'M4 6h16v15H4ZM8 3v5m8-5v5M4 11h16',
    clock: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM12 7v5l3 2',
    clockTimer: 'M9 2h6m-3 0v3m6 2 2-2m0 8a8 8 0 1 1-16 0 8 8 0 0 1 16 0Zm-8-5v5l3 2',
    close: 'm6 6 12 12M18 6 6 18',
    warning: 'M12 3 22 20H2ZM12 9v5m0 3h.01',
    trash: 'M3 6h18M9 6V3h6v3M6 6l1 15h10l1-15m-8 4v7m4-7v7',
    eye: 'M2 12s3-6 10-6 10 6 10 6-3 6-10 6-10-6-10-6Zm13 0a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z',
    list: 'M6 3h12v18H6ZM9 8h6m-6 4h6m-6 4h4',
    bell: 'M5 17h14l-2-3V9a5 5 0 1 0-10 0v5Zm5 3a2 2 0 0 0 4 0',
    search: 'M16 10a6 6 0 1 1-12 0 6 6 0 0 1 12 0Zm-2 5 6 6',
    ban: 'M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM6 6l12 12',
    download: 'M12 3v12m-4-4 4 4 4-4M4 16v4h16v-4',
    mail: 'M3 6h18v12H3Zm0 1 9 6 9-6',
    play: 'm8 5 12 7-12 7Z',
    back: 'M20 12H5m6-6-6 6 6 6',
    lock: 'M5 11h14v10H5Zm3 0V7a4 4 0 0 1 8 0v4m-4 4v2',
    edit: 'm4 16-1 5 5-1L20 8l-4-4L4 16Zm10-10 4 4',
    person: 'M16 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a5 5 0 0 1 5-5h6a5 5 0 0 1 5 5v2',
    student: 'm2 9 10-5 10 5-10 5L2 9Zm4 2v5c3 3 9 3 12 0v-5m4-2v7',
    teacher: 'M9 3h12v13h-7M14 8h4m-4 4h2M8 9a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0ZM2 21v-5a3 3 0 0 1 3-3h1l3 3 3-4',
    trendDown: 'm3 6 6 6 4-4 7 9m-6 0h6v-6',
};

export default function UiIcon({ name, className }) {
    return <svg aria-hidden="true" focusable="false" className={className} width="1em" height="1em"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
        <path d={paths[name] || achievementIcons[name]?.path} />
    </svg>;
}
