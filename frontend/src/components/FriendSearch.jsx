import InvitationShare from './InvitationShare';
import { useId, useState } from 'react';
import { Form, Button, Badge } from 'react-bootstrap';
import api from '../services/api';
import { useAuth } from '../context/AuthContext';
import LearningFeedback from './LearningFeedback';
import AccessibleCode from './AccessibleCode';

const FriendSearch = () => {
    const { user } = useAuth();
    const identifierId = useId();
    const [identifier, setIdentifier] = useState('');
    const [status, setStatus] = useState({ type: '', message: '' }); // type: 'success' vagy 'danger'
    const [loading, setLoading] = useState(false);

    const handleSearch = async e => {
        e.preventDefault();
        if (!identifier.trim() || loading) return;

        setLoading(true);
        setStatus({ type: '', message: '' }); // Korábbi üzenetek törlése

        try {
            const response = await api.post('/friendships/request', { targetIdentifier: identifier.trim() });
            // Ha sikeres, zöld üzenetet mutatunk és kiürítjük a mezőt
            setStatus({ type: 'success', message: response.data.message || 'Kérelem elküldve!' });
            setIdentifier('');
        } catch (err) {
            // A Backendünk által dobott BadRequestException magyar üzenetének kiolvasása
            const errorMsg = err.response?.data?.message || 'Hiba történt a küldés során.';
            setStatus({ type: 'danger', message: errorMsg });
        } finally {
            setLoading(false);
        }
    };

    return (
        <div className="p-3 p-md-4 bg-dark bg-opacity-50 rounded border border-secondary shadow-sm">
            {/* ÚJ RÉSZ: Saját azonosítók kijelzése */}
            {user && (
                <div className="mb-4 p-3 bg-secondary bg-opacity-25 rounded border border-secondary d-flex flex-wrap gap-3 justify-content-between align-items-center">
                    <div>
                        <small className="text-light d-block fw-bold mb-1">
                            A te azonosítóid (ezt oszd meg másokkal):
                        </small>
                        <div className="fs-5">
                            <span className="text-light fw-bold">{user.name}</span>
                            <span className="text-info">#{user.userTag}</span>
                        </div>
                    </div>
                    <div>
                        <small className="text-light d-block fw-bold mb-1">Barátkód:</small>
                        <Badge
                            bg="warning"
                            text="dark"
                            className="community-code fs-6 font-monospace px-3 py-2 shadow-sm"
                        >
                            <AccessibleCode code={user.friendCode} />
                        </Badge>
                    </div>
                </div>
            )}
            <InvitationShare targetName={user?.name} />
            <h2 className="h5 text-light mb-2">Hozzáadás azonosító alapján</h2>
            <p id={`${identifierId}-help`} className="text-light small mb-4">
                Keress név alapján (pl. <strong className="text-info">Username#1234</strong>{') vagy barátkóddal (pl. '}
                <strong className="text-info">
                    <AccessibleCode code="A7B-9X2" />
                </strong>
                ).
            </p>

            {/* Visszajelző üzenet (Sikeres küldés vagy Hiba) */}
            <LearningFeedback
                error={status.type === 'danger' ? status.message : ''}
                feedback={status.type === 'success' ? { type: 'success', msg: status.message } : null}
            />

            <Form onSubmit={handleSearch}>
                <Form.Label htmlFor={identifierId}>Név és azonosító vagy barátkód</Form.Label>
                <div className="community-search-entry mb-3">
                    <Form.Control
                        id={identifierId}
                        aria-describedby={`${identifierId}-help`}
                        placeholder="Név#Tag vagy Barátkód..."
                        value={identifier}
                        onChange={e => setIdentifier(e.target.value)}
                        className="bg-secondary text-light border-secondary"
                        readOnly={loading}
                    />
                    <Button
                        variant="primary"
                        type="submit"
                        disabled={loading || !identifier.trim()}
                        aria-busy={loading}
                        className="px-4 fw-bold"
                    >
                        Kérelem Küldése
                    </Button>
                </div>
            </Form>
        </div>
    );
};

export default FriendSearch;
