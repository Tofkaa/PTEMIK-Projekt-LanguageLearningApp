import { achievementIcon } from '../utils/achievementIcons';

export default function AchievementIcon({ value, className }) {
    const icon = achievementIcon(value);
    if (!icon) return <span aria-hidden="true" className={className}>{value}</span>;
    return <svg aria-hidden="true" focusable="false" className={className} width="1em" height="1em" viewBox="0 0 24 24"
        fill="none" stroke="currentColor" strokeWidth="1.6" strokeLinecap="round" strokeLinejoin="round">
        <path d={icon.path} />
    </svg>;
}
