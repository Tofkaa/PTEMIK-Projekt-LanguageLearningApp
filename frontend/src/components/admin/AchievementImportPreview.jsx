import AchievementIcon from '../AchievementIcon';
import { Button } from 'react-bootstrap';

export default function AchievementImportPreview({ cards, criteriaLabels, busy, onConfirm }) {
    return <section aria-label="Kitüntetések előnézete" className="mt-3">
        <h4 className="h6">Kitüntetések előnézete</h4>
        <ul className="admin-editor-fields list-unstyled">
            {cards.map(card => <li key={card.name} className="achievement-import-preview-card border rounded p-3">
                <p className="fw-bold mb-1">
                    {card.iconUrl && <AchievementIcon value={card.iconUrl} className="me-1" />}{card.name}
                </p>
                {card.description && <p className="mb-2">{card.description}</p>}
                <p className="mb-1">{criteriaLabels[card.criteria.type]}
                    {card.criteria.target != null && ` · ${card.criteria.target.toLocaleString('hu-HU')}`}</p>
                <p className="mb-0">{card.rewardPoints} RP megszerzéskor</p>
                {!card.active && <p className="mb-0">Inaktív</p>}
            </li>)}
        </ul>
        <div className="admin-editor-actions">
            <Button onClick={onConfirm} aria-disabled={busy} aria-busy={busy}>Ellenőrzött kitüntetések mentése</Button>
        </div>
    </section>;
}
