import { useState } from 'react';
import { Button, Form } from 'react-bootstrap';
import api from '../../services/api';
import AccessibleCode from '../AccessibleCode';
import LearningFeedback from '../LearningFeedback';

export function HiddenIdentifierLabel({ hidden }) {
    return hidden ? <small className="d-block text-body-secondary">Mások elől elrejtve</small> : null;
}

export default function ProfileVisibilitySettings({ user, setUser }) {
    const [hideUserTag, setHideUserTag] = useState(Boolean(user.hideUserTag));
    const [hideFriendCode, setHideFriendCode] = useState(Boolean(user.hideFriendCode));
    const [saving, setSaving] = useState(false);
    const [feedback, setFeedback] = useState(null);
    const changed = hideUserTag !== Boolean(user.hideUserTag) || hideFriendCode !== Boolean(user.hideFriendCode);

    async function save(event) {
        event.preventDefault();
        if (saving || !changed) return;
        setSaving(true);
        setFeedback(null);
        try {
            await api.put('/users/me/profile-visibility', { hideUserTag, hideFriendCode }, { skipGlobalError: true });
            setUser(current => current?.userId === user.userId ? { ...current, hideUserTag, hideFriendCode } : current);
            setFeedback({ type: 'success', msg: 'A profil láthatósága elmentve.' });
        } catch {
            setFeedback({ type: 'danger', msg: 'A láthatósági beállításokat nem sikerült menteni.' });
        } finally {
            setSaving(false);
        }
    }

    return <Form onSubmit={save} className="border-top border-secondary pt-4" aria-labelledby="profile-visibility-title">
        <h2 id="profile-visibility-title" className="h5 text-info">Profil láthatósága</h2>
        <p id="profile-visibility-help" className="text-body-secondary">
            A saját azonosítóidat bármikor megnézheted és továbbadhatod. A rendszergazdák mindkettőt látják.
            A tanár az általa kezelt osztályteremben a tagodat láthatja.
        </p>
        <fieldset disabled={saving} aria-describedby="profile-visibility-help">
            <div className="mb-3">
                <div>Tag: <span className="text-info">#{user.userTag}</span></div>
                <HiddenIdentifierLabel hidden={user.hideUserTag} />
                <Form.Check type="switch" id="hide-user-tag" label="Tagem elrejtése" checked={hideUserTag}
                    onChange={event => setHideUserTag(event.target.checked)} />
            </div>
            <div className="mb-3">
                <div>Barátkód: <AccessibleCode code={user.friendCode} /></div>
                <HiddenIdentifierLabel hidden={user.hideFriendCode} />
                <Form.Check type="switch" id="hide-friend-code" label="Barátkódom elrejtése" checked={hideFriendCode}
                    onChange={event => setHideFriendCode(event.target.checked)} />
            </div>
            <Button type="submit" variant="info" disabled={!changed} aria-busy={saving}>Láthatóság mentése</Button>
        </fieldset>
        <LearningFeedback label="Profil láthatósága" error={feedback?.type === 'danger' ? feedback.msg : ''}
            feedback={feedback?.type === 'success' ? feedback : null} />
    </Form>;
}
