const labels = {
    DAILY: 'Napi tanulás', LESSON: 'Első önálló lecketeljesítés', MASTERY: 'Lecke-mastery',
    COURSE: 'Kurzus befejezése', LESSONS_10: '10 önálló lecke', DAYS_7: '7 egymást követő RP-s tanulási nap',
    DAYS_30: '30 egymást követő RP-s tanulási nap', WORDS_25: '25 elsajátított tananyagi szó',
};

export default function RewardBreakdown({ credits, awards, challenge = false }) {
    const achievementCredits = (awards ?? []).filter(award => award.rewardPoints > 0);
    if (!credits && !achievementCredits.length) return null;
    const total = (credits ?? []).reduce((sum, credit) => sum + credit.points, 0)
        + achievementCredits.reduce((sum, award) => sum + award.rewardPoints, 0);
    return <section className="border rounded p-3 mt-3 text-start" aria-label="Jutalompontok">
        <h3 className="h6 mb-1">Jutalompontok <strong className="ms-2">+{total} RP</strong></h3>
        {total > 0 && <ul className="mb-0">
            {credits?.map(({ source, points }) => <li key={source}>{labels[source] ?? source} · +{points} RP</li>)}
            {achievementCredits.map(award => <li key={award.userAchievementId}>Kitüntetés · {award.name} · +{award.rewardPoints} RP</li>)}
        </ul>}
        {challenge && <p className="small mb-0">A kihívás közvetlen jutalompontja 0 RP. Az itt elért új kitüntetésekért járhat bónusz.</p>}
    </section>;
}
