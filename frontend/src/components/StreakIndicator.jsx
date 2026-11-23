import UiIcon from './UiIcon';

export default function StreakIndicator({ streak, compact = false, className = '' }) {
    const completed = streak?.completedToday === true;
    const status = completed ? 'Ma teljesítve' : 'Ma még nincs teljesítve';
    return <span className={`d-inline-flex align-items-center gap-2 ${className}`}
        tabIndex={compact ? 0 : undefined}>
        <UiIcon name="flame" className={`streak-flame ${completed ? 'streak-flame-lit' : ''}`} />
        <span>
            <span className="fw-bold">{streak?.days || 0} nap</span>
            <span className={compact ? 'streak-navbar-status' : 'd-block small text-body-secondary'}>
                <span className="visually-hidden">{' '}{compact && 'Napi sorozat. '}</span>{status}
            </span>
        </span>
    </span>;
}
