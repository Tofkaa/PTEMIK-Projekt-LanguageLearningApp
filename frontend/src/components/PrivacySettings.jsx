import UiIcon from './UiIcon';
import { useState } from 'react';
import { Form, Button, Spinner, Modal } from 'react-bootstrap';
import { useAuth } from '../context/AuthContext.jsx';
import { useNavigate } from 'react-router-dom';
import api from '../services/api.jsx';
import LearningFeedback from './LearningFeedback';
import { safeError } from '../utils/safeError';

export default function PrivacySettings() {
    const { user, logout } = useAuth();
    const isAdminUser = ['ADMIN', 'ROLE_ADMIN'].includes(user?.role);
    const isOAuthUser = user?.authProvider && user.authProvider !== 'LOCAL';
    const navigate = useNavigate();
    const [isExporting, setIsExporting] = useState(false);
    const [exportError, setExportError] = useState('');

    const [showDeleteModal, setShowDeleteModal] = useState(false);
    const [isDeleting, setIsDeleting] = useState(false);
    const [deletePassword, setDeletePassword] = useState('');
    const [deleteConfirmed, setDeleteConfirmed] = useState(false);
    const [deleteMessage, setDeleteMessage] = useState({ type: '', text: '' });

    // --- GDPR: DATA EXPORT ---
    const handleExportData = async () => {
        setIsExporting(true);
        setExportError('');
        try {
            const response = await api.get('/users/me/export');

            // 1. JSON formatting
            const dataStr = JSON.stringify(response.data, null, 2);

            // 2. Blob creation in memory
            const blob = new Blob([dataStr], { type: 'application/json' });
            const url = window.URL.createObjectURL(blob);

            // 3. Click to download
            const link = document.createElement('a');
            link.href = url;
            link.download = `my_languageapp_data_${user.name.replace(/\s+/g, '_')}.json`;
            document.body.appendChild(link);
            link.click();

            // 4. Cleanup
            document.body.removeChild(link);
            window.URL.revokeObjectURL(url);
        } catch (error) {
            console.error('Adat letöltés hiba:', safeError(error));
            setExportError(error.response?.data?.message || 'Nem sikerült letölteni az adatokat. Próbáld újra később.');
        } finally {
            setIsExporting(false);
        }
    };

    // --- GDPR: SOFT DELETE ---
    const handleRequestOAuthDeletion = async () => {
        if (isDeleting) return;
        setIsDeleting(true);
        setDeleteMessage({ type: '', text: '' });
        try {
            const { data } = await api.post('/users/me/deletion/request');
            setDeleteMessage({
                type: 'info',
                text: `A jóváhagyó levél küldését elindítottuk a(z) ${data.email} címre. A kézbesítés eltarthat egy ideig. A linket ebben a böngészőprofilban nyisd meg, és addig ne jelentkezz ki.`,
            });
        } catch (error) {
            setDeleteMessage({
                type: 'danger',
                text: error.response?.data?.message || 'A jóváhagyó link kérése nem sikerült. Próbáld újra később.',
            });
        } finally {
            setIsDeleting(false);
        }
    };

    const handleDeleteAccount = async () => {
        if (isDeleting) return;
        if (isOAuthUser || !deletePassword || !deleteConfirmed) {
            setDeleteMessage({
                type: 'danger',
                text: 'Add meg a jelenlegi jelszavadat, és erősítsd meg a törlési szándékodat a jelölőnégyzettel.',
            });
            return;
        }

        setIsDeleting(true);
        setDeleteMessage({ type: '', text: '' });

        try {
            await api.delete('/users/me', { data: { password: deletePassword, confirmed: deleteConfirmed } });
            setShowDeleteModal(false);
            await logout(true);
        } catch (error) {
            console.error('Fiók törlése hiba:', safeError(error));
            const errorMsg =
                error.response?.data?.message || error.response?.data || 'Hiba történt a fióktörlés során.';
            setDeleteMessage({
                type: 'danger',
                text: typeof errorMsg === 'string' ? errorMsg : 'Hibás megerősítés vagy hálózati hiba.',
            });
        } finally {
            setIsDeleting(false);
        }
    };

    return (
        <>
            <LearningFeedback error={exportError} onDismiss={() => setExportError('')} />
            <h2 className="h5 fw-bold text-info mb-3">
                <UiIcon name="shield" className="me-1" />
                Adatvédelmi Beállítások
            </h2>
            <p className="text-secondary small mb-4">
                Itt letöltheted a saját adataid másolatát, vagy kezdeményezheted a fiókod törlését. További adatvédelmi
                kérelmekhez az adatkezelési tájékoztató ad útmutatást.
            </p>

            {/* Legal docs */}
            <div className="mb-4 pb-4 border-bottom border-secondary">
                <h3 className="h6 text-light fw-bold">Jogi dokumentumok</h3>
                <p className="text-secondary small mb-3">
                    Bármikor újraolvashatod a szolgáltatás használatára vonatkozó szabályzatokat.
                </p>
                <div className="d-flex gap-3 flex-wrap">
                    <Button
                        variant="outline-secondary"
                        size="sm"
                        className="fw-bold text-light"
                        onClick={() => navigate('/terms')}
                    >
                        <UiIcon name="list" /> Általános Szerződési Feltételek
                    </Button>
                    <Button
                        variant="outline-secondary"
                        size="sm"
                        className="fw-bold text-light"
                        onClick={() => navigate('/privacy')}
                    >
                        <UiIcon name="lock" /> Adatkezelési Tájékoztató
                    </Button>
                </div>
            </div>

            <div className="mb-5 pb-4 border-bottom border-secondary">
                <h3 className="h6 text-light fw-bold">Adataim Letöltése</h3>
                <p className="text-secondary small">
                    A JSON a profilodat, tanulási előzményeidet, szótáradat, kapcsolataidat és saját osztálytermi
                    adataidat tartalmazza. Más diák munkája, belépési titkok és még nem közölt vizsgaértékelés nem kerül
                    bele. A letöltés legfeljebb 10 000 rekord és 10 MiB; nagyobb exporthoz az üzemeltetőtől kérj
                    segítséget.
                </p>
                <Button
                    variant="outline-info"
                    className="fw-bold px-4"
                    onClick={handleExportData}
                    disabled={isExporting}
                >
                    {isExporting ? (
                        <>
                            <Spinner size="sm" className="me-2" />
                            Letöltés folyamatban...
                        </>
                    ) : (
                        <>
                            <UiIcon name="download" /> Adat letöltése (.json)
                        </>
                    )}
                </Button>
            </div>

            <div>
                <h3 className="h6 text-danger fw-bold">Fiók Törlése</h3>
                <p className="text-secondary small">
                    {'A profilazonosítóid, szótárad, privát válaszaid, piszkozataid és belépési tokenjeid törlődnek. A feltöltött profilkép eltávolítását háttérben, szükség esetén ismételve kérjük. A közös eredménytörténet és a megosztott tanári tartalom a neved és e-mail-címed helyett belső azonosítóhoz kapcsolva megmarad; a saját osztálytermeid archiválódnak. A biztonsági mentések és a szolgáltatói másolatok megőrzése külön üzemeltetési szabály alá esik. '}
                    <strong className="text-light">Ez a művelet nem vonható vissza!</strong>
                </p>
                {isAdminUser && (
                    <p id="admin-account-delete-help" className="text-warning">
                        Adminisztrátori fiókod törléséhez előbb egy másik admin módosítsa a jogosultságodat.
                    </p>
                )}
                <Button
                    disabled={isAdminUser}
                    aria-describedby={isAdminUser ? 'admin-account-delete-help' : undefined}
                    variant="danger"
                    className="fw-bold px-4"
                    onClick={() => {
                        setDeletePassword('');
                        setDeleteConfirmed(false);
                        setDeleteMessage({ type: '', text: '' });
                        setShowDeleteModal(true);
                    }}
                >
                    <UiIcon name="trash" /> Fiók végleges törlése
                </Button>
            </div>
            {/* --- GDPR: ACCOUNT DELETION CONFIRMATION  MODAL --- */}
            <Modal
                show={showDeleteModal}
                onHide={() => !isDeleting && setShowDeleteModal(false)}
                aria-labelledby="account-delete-title"
                centered
                backdrop="static"
                contentClassName="bg-dark text-light border-danger"
            >
                <Modal.Header
                    closeButton
                    closeLabel="Ablak bezárása"
                    className="border-secondary bg-danger bg-opacity-25"
                >
                    <Modal.Title as="h2" id="account-delete-title" className="h4 fw-bold text-danger">
                        <UiIcon name="warning" /> Fiók Törlése
                    </Modal.Title>
                </Modal.Header>
                <Modal.Body className="p-4">
                    <LearningFeedback
                        error={deleteMessage.type === 'danger' ? deleteMessage.text : ''}
                        feedback={deleteMessage.type === 'info' ? { type: 'info', msg: deleteMessage.text } : null}
                    />

                    <p className="fs-5">Biztosan törölni szeretnéd a fiókodat?</p>
                    <p className="text-secondary small">
                        Ez a művelet <strong>VÉGLEGES</strong>{' és nem vonható vissza! Fiókod megszűnik, profiladataid anonimizálódnak.'}
                            {' '}
                            {'A korábbi tanulási eredmények törölt felhasználóhoz kapcsolva megmaradhatnak.'}
                        {!isOAuthUser &&
                            ' A folytatáshoz kérlek, add meg a jelenlegi jelszavadat, és erősítsd meg a törlési szándékodat.'}
                    </p>

                    <Form.Group className="mt-4">
                        {!isOAuthUser ? (
                            <>
                                <Form.Label htmlFor="delete-password" className="text-light opacity-75 small">
                                    Jelszó
                                </Form.Label>
                                <Form.Control
                                    id="delete-password"
                                    type="password"
                                    className="bg-secondary bg-opacity-25 text-light border-danger mb-3"
                                    value={deletePassword}
                                    onChange={e => setDeletePassword(e.target.value)}
                                    disabled={isDeleting}
                                    autoComplete="current-password"
                                />
                                <Form.Check
                                    id="delete-account-confirmation"
                                    type="checkbox"
                                    label="Megértettem a fióktörlés következményeit, és kérem a fiókom törlését."
                                    checked={deleteConfirmed}
                                    onChange={e => setDeleteConfirmed(e.target.checked)}
                                    disabled={isDeleting}
                                />
                            </>
                        ) : (
                            <>
                                <p>
                                    {user.authProvider} fiókodhoz jóváhagyó linket küldünk a már rögzített
                                    e-mail-címedre: <strong>{user.email}</strong>.
                                </p>
                                <p className="small text-secondary">
                                    A link 15 percig érvényes. A levél kérése és a link megnyitása még nem töröl fiókot.
                                    Ugyanebben a böngészőprofilban megnyitva külön áttekintés, megerősítő jelölőnégyzet
                                    és végső törlésgomb következik. Új belépés után új link szükséges.
                                </p>
                            </>
                        )}
                    </Form.Group>
                </Modal.Body>
                <Modal.Footer className="border-secondary">
                    <Button variant="outline-secondary" onClick={() => setShowDeleteModal(false)} disabled={isDeleting}>
                        Mégse
                    </Button>
                    <Button
                        variant="danger"
                        className="fw-bold px-4"
                        onClick={isOAuthUser ? handleRequestOAuthDeletion : handleDeleteAccount}
                        disabled={isDeleting || (!isOAuthUser && (!deletePassword || !deleteConfirmed))}
                    >
                        {isDeleting ? (
                            <>
                                <Spinner size="sm" className="me-2" aria-hidden="true" />
                                {isOAuthUser ? 'Kérés folyamatban...' : 'Törlés folyamatban...'}
                            </>
                        ) : isOAuthUser ? (
                            'Jóváhagyó link kérése'
                        ) : (
                            'Igen, törlöm a fiókom!'
                        )}
                    </Button>
                </Modal.Footer>
            </Modal>
        </>
    );
}
