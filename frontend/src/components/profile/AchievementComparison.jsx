import AchievementIcon from '../AchievementIcon';
import { formatToLocalTimestamp } from '../../utils/dateUtils';

function AwardStatus({ label, date, first }) {
    return <div className={'rounded border p-2 h-100 ' + (first ? 'border-info bg-info bg-opacity-10' : 'border-secondary')}>
        <div className="fw-semibold text-break">{label}</div>
        {date ? <time dateTime={date}>{formatToLocalTimestamp(date)}</time>
            : <span className="text-body-secondary">Még nincs meg</span>}
        {first && <div><span className="badge border border-info text-info text-wrap mt-1">Korábban szerezte meg</span></div>}
    </div>;
}

export default function AchievementComparison({ achievements, otherName }) {
    if (!achievements.length) return <p className="text-body-secondary mb-0">Még egyikőtök sem szerzett kitüntetést.</p>;

    return <>
        <p className="text-body-secondary small">
            Te: {achievements.filter(award => award.viewerAchievedAt).length} megszerzett ·{' '}
            {otherName}: {achievements.filter(award => award.otherAchievedAt).length} megszerzett
        </p>
        <ul className="list-unstyled mb-0">
            {achievements.map(award => <li key={award.achievementId} className="border-top border-secondary py-3">
                <h3 className="h6 mb-1"><AchievementIcon value={award.iconUrl} className="me-1" />{award.name}</h3>
                <p className="small text-body-secondary mb-2">{award.description}</p>
                <div className="row g-2">
                    <div className="col-6">
                        <AwardStatus label="Te" date={award.viewerAchievedAt} first={award.first === 'VIEWER'} />
                    </div>
                    <div className="col-6">
                        <AwardStatus label={otherName} date={award.otherAchievedAt} first={award.first === 'OTHER'} />
                    </div>
                </div>
                {award.first === 'TIE' && <p className="small text-body-secondary mb-0 mt-2">Egyszerre szereztétek meg</p>}
            </li>)}
        </ul>
    </>;
}
