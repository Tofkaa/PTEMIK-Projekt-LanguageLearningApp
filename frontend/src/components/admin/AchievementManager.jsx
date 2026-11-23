import UiIcon from '../UiIcon';
import AchievementIcon from '../AchievementIcon';
import { safeError } from '../../utils/safeError';
import React, { useState, useEffect, useCallback, useRef } from 'react';
import { Card, Form, Button, Spinner, Table, Badge, Modal } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import AdminContentFeedback from './AdminContentFeedback';
import AchievementDraftEditor from './AchievementDraftEditor';
import AchievementImportPreview from './AchievementImportPreview';
import { readJsonFile, validateJsonFile } from './adminContentFiles';

const criteriaLabels = {
    FIRST_LESSON: 'Első lecke',
    LESSON_COUNT: 'Elvégzett leckék',
    LESSON_MASTERY: 'Lecke-mastery',
    TOPIC_MASTERY: 'Témakör-mastery',
    XP_MILESTONE: 'XP-mérföldkő',
    PERFECT_SCORE: 'Hibátlan lecke',
    SOCIAL_FRIENDS: 'Barátok száma',
    SOCIAL_DUELS: 'Megnyert kihívások',
    STREAK_DAYS: 'Napi sorozat hossza',
    VOCAB_COUNT: 'Szókártyák',
    MASTERED_VOCAB_COUNT: 'Elsajátított szókártyák',
};

const AchievementManager = () => {
    const [showEditor, setShowEditor] = useState(false);
    const uploadInput = useRef(null);
    const uploadButton = useRef(null);
    const editorButton = useRef(null);
    const dismiss = useCallback(() => setMessage({ text: '', type: '' }), []);
    const [selectedFile, setSelectedFile] = useState(null);
    const [isLoading, setIsLoading] = useState(false);
    const [editing, setEditing] = useState(null);
    const [copyOf, setCopyOf] = useState(null);
    const [draftDirty, setDraftDirty] = useState(false);
    const [preview, setPreview] = useState(null);
    const [draftRevision, setDraftRevision] = useState(0);
    const [message, setMessage] = useState({ text: '', type: '' });
    const [achievements, setAchievements] = useState([]);
    const [isLoadingAch, setIsLoadingAch] = useState(true);
    const [statusBusy, setStatusBusy] = useState(false);
    const [query, setQuery] = useState('');
    const [category, setCategory] = useState('');
    const categories = [...new Set(achievements.map(award => award.criteria?.type).filter(Boolean))];
    const visibleAchievements = achievements.filter(
        award =>
            (!category || award.criteria?.type === category) &&
            (award.name.toLocaleLowerCase('hu').includes(query.trim().toLocaleLowerCase('hu')) ||
                award.achievementId?.toLowerCase() === query.trim().toLowerCase())
    );

    useEffect(() => {
        fetchAchievements();
    }, []);

    const fetchAchievements = async () => {
        setIsLoadingAch(true);
        try {
            const response = await adminApi.getAllAchievements();
            let data = Array.isArray(response.data) ? response.data : [];
            // Lokális ABC rendezés a biztonság kedvéért
            data.sort((a, b) => a.name.localeCompare(b.name));
            setAchievements(data);
            return true;
        } catch (error) {
            console.error('Hiba a kitüntetések lekérésekor:', safeError(error));
            setAchievements([]);
            setMessage({
                text: 'Nem sikerült betölteni a kitüntetéseket. Próbáld újra az oldal frissítésével!',
                type: 'danger',
            });
            return false;
        } finally {
            setIsLoadingAch(false);
        }
    };

    const handleFileChange = event => {
        const file = event.target.files?.[0];
        if (preview?.source === 'file') setPreview(null);
        dismiss();
        try {
            if (file) validateJsonFile(file);
            setSelectedFile(file || null);
        } catch (error) {
            event.target.value = '';
            setSelectedFile(null);
            setMessage({ text: error.message, type: 'danger' });
        }
    };

    const previewImport = async (source, loadItems) => {
        if (isLoading || statusBusy) return;
        setIsLoading(true);
        setPreview(null);
        dismiss();
        try {
            const items = await loadItems();
            const { data: cards } = await adminApi.previewAchievements(items);
            setPreview({ source, items, cards });
        } catch (error) {
            setMessage({
                type: 'danger',
                text: error.response?.data?.message || error.message || 'Az előnézet nem készült el.',
            });
        } finally {
            setIsLoading(false);
        }
    };

    const importAchievements = async () => {
        if (isLoading || statusBusy || !preview) return;
        setIsLoading(true);
        dismiss();
        try {
            await adminApi.importAchievements(preview.items);
            setPreview(null);
            if (preview.source === 'file') {
                setSelectedFile(null);
                if (uploadInput.current) uploadInput.current.value = '';
            } else {
                setCopyOf(null);
                setDraftDirty(false);
                setDraftRevision(revision => revision + 1);
            }
            (preview.source === 'file' ? uploadButton : editorButton).current?.focus();
            window.dispatchEvent(new Event('adminActionOccurred'));
            const refreshed = await fetchAchievements();
            setMessage(
                !refreshed
                    ? { text: 'A kitüntetéseket mentettük, de a lista frissítése nem sikerült.', type: 'danger' }
                    : { text: 'Kitüntetések sikeresen mentve.', type: 'success' }
            );
        } catch (error) {
            if ([400, 409].includes(error.response?.status)) {
                setPreview(null);
                (preview.source === 'file' ? uploadButton : editorButton).current?.focus();
            }
            setMessage({
                text:
                    error.response?.data?.message ||
                    (error.response ? 'A kitüntetések mentése nem sikerült.' : error.message),
                type: 'danger',
            });
        } finally {
            setIsLoading(false);
        }
    };

    const renderPreview = source =>
        preview?.source === source && (
            <AchievementImportPreview
                cards={preview.cards}
                criteriaLabels={criteriaLabels}
                busy={isLoading || statusBusy}
                onConfirm={importAchievements}
            />
        );
    const saveAppearance = async ([{ name, description, iconUrl }]) => {
        if (!editing || isLoading) return;
        setIsLoading(true);
        dismiss();
        try {
            const { data } = await adminApi.editAchievement(editing.achievementId, {
                expected: { name: editing.name, description: editing.description, iconUrl: editing.iconUrl },
                value: {
                    name,
                    description: description || (editing.description === '' ? '' : null),
                    iconUrl: iconUrl || (editing.iconUrl === '' ? '' : null),
                },
            });
            setAchievements(previous =>
                previous
                    .map(item => (item.achievementId === data.achievementId ? data : item))
                    .sort((a, b) => a.name.localeCompare(b.name))
            );
            setEditing(null);
            setMessage({ type: 'success', text: 'A kitüntetés módosításait mentettük.' });
            window.dispatchEvent(new Event('adminActionOccurred'));
        } catch (err) {
            setMessage({
                type: 'danger',
                text: err.response?.data?.message || 'A kitüntetés módosításait nem sikerült menteni.',
            });
        } finally {
            setIsLoading(false);
        }
    };
    const copyAchievement = () => {
        if (
            draftDirty &&
            !window.confirm('A meglévő, mentetlen kitüntetéspiszkozat helyére kerül a másolat. Folytatod?')
        )
            return;
        setCopyOf({ ...editing, name: `${editing.name.slice(0, 242)} – másolat` });
        setDraftDirty(true);
        setDraftRevision(revision => revision + 1);
        setPreview(null);
        setShowEditor(true);
        setEditing(null);
        dismiss();
    };

    const handleStatusToggle = async (id, name, currentStatus) => {
        if (statusBusy || isLoading) return;
        const nextStatus = !currentStatus;
        if (window.confirm(`Biztosan ${nextStatus ? 'visszaállítod' : 'felfüggeszted'} ezt a kitüntetést? (${name})`)) {
            setStatusBusy(true);
            try {
                await adminApi.toggleAchievementStatus(id, nextStatus);
                setMessage({ text: 'Kitüntetés státusza frissítve!', type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));

                setAchievements(prev =>
                    prev.map(ach => (ach.achievementId === id ? { ...ach, active: nextStatus } : ach))
                );
            } catch (error) {
                setMessage({ text: 'Hiba a művelet során.', type: 'danger', error });
            } finally {
                setStatusBusy(false);
            }
        }
    };

    return (
        <div>
            {!editing && (
                <AdminContentFeedback
                    onDismiss={dismiss}
                    error={message.type === 'danger' ? message.text : ''}
                    success={message.type === 'success' ? message.text : ''}
                />
            )}

            <div className="admin-editor-actions mb-3">
                <Button
                    ref={editorButton}
                    variant="info"
                    aria-expanded={showEditor}
                    aria-controls="achievement-editor-panel"
                    onClick={() => {
                        setShowEditor(value => !value);
                        dismiss();
                    }}
                >
                    Vizuális szerkesztő
                </Button>
            </div>
            <section id="achievement-editor-panel" hidden={!showEditor} aria-label="Vizuális kitüntetésszerkesztő">
                <AchievementDraftEditor
                    key={draftRevision}
                    initial={copyOf}
                    busy={isLoading || statusBusy}
                    criteriaLabels={criteriaLabels}
                    onPreview={items => previewImport('visual', () => items)}
                    onDraftChange={() => {
                        setDraftDirty(true);
                        if (preview?.source === 'visual') setPreview(null);
                        dismiss();
                    }}
                    onFeedback={setMessage}
                >
                    {renderPreview('visual')}
                </AchievementDraftEditor>
            </section>

            <Card className="bg-dark border-secondary shadow-lg mb-4 rounded-4">
                <Card.Body className="p-4">
                    <h3 className="h5 text-info fw-bold mb-3">Kitüntetések JSON Importálása</h3>
                    <Form.Group className="mb-4" controlId="achievement-upload-input">
                        <Form.Label>Kitüntetések JSON-fájlja</Form.Label>
                        <Form.Control
                            ref={uploadInput}
                            type="file"
                            accept=".json,application/json"
                            disabled={isLoading}
                            onChange={handleFileChange}
                            className="bg-dark text-light border-secondary rounded-3"
                        />
                    </Form.Group>
                    <Button
                        ref={uploadButton}
                        variant="info"
                        className="fw-bold px-4 text-dark rounded-pill"
                        onClick={() => {
                            if (selectedFile) previewImport('file', () => readJsonFile(selectedFile));
                        }}
                        aria-disabled={!selectedFile || isLoading || statusBusy}
                        aria-busy={isLoading}
                    >
                        JSON ellenőrzése és előnézet
                    </Button>
                    {renderPreview('file')}
                </Card.Body>
            </Card>

            <h3 className="h5 text-light fw-bold mb-3">Menedzselt Kitüntetések</h3>
            <div className="d-flex flex-wrap gap-3 mb-3">
                <Form.Group controlId="achievement-search">
                    <Form.Label>Keresés név vagy teljes UUID szerint</Form.Label>
                    <Form.Control type="search" value={query} onChange={event => setQuery(event.target.value)} />
                </Form.Group>
                <Form.Group controlId="achievement-category">
                    <Form.Label>Kategória</Form.Label>
                    <Form.Select value={category} onChange={event => setCategory(event.target.value)}>
                        <option value="">Minden kategória</option>
                        {categories.map(type => (
                            <option key={type} value={type}>
                                {criteriaLabels[type] || type}
                            </option>
                        ))}
                    </Form.Select>
                </Form.Group>
            </div>
            {isLoadingAch ? (
                <div role="status" className="text-center py-4">
                    <Spinner animation="border" variant="info" aria-hidden="true" /> Kitüntetések betöltése…
                </div>
            ) : visibleAchievements.length === 0 ? (
                <p className="text-secondary">
                    {achievements.length
                        ? 'Nincs a szűrésnek megfelelő kitüntetés.'
                        : 'Még nincsenek kitüntetések a rendszerben.'}
                </p>
            ) : (
                <div
                    role="region"
                    tabIndex={0}
                    aria-label="Kitüntetések, görgethető táblázat"
                    className="table-responsive rounded-4 border border-secondary"
                >
                    <Table hover variant="dark" className="admin-data-table achievement-admin-table m-0 align-middle">
                        <caption className="visually-hidden">Menedzselt kitüntetések és státuszműveleteik</caption>
                        <thead className="bg-black bg-opacity-25">
                            <tr className="text-secondary">
                                <th scope="col" className="py-3 px-4">
                                    Ikon & Név
                                </th>
                                <th scope="col" className="py-3">
                                    Leírás
                                </th>
                                <th scope="col" className="py-3">
                                    Kategória
                                </th>
                                <th scope="col" className="text-end py-3 px-4">
                                    Művelet
                                </th>
                            </tr>
                        </thead>
                        <tbody>
                            {visibleAchievements.map(ach => (
                                <tr key={ach.achievementId} className={!ach.active ? 'bg-danger bg-opacity-10' : ''}>
                                    <td className="px-4">
                                        <AchievementIcon value={ach.iconUrl} className="fs-4 me-3" />
                                        <span className="fw-bold text-light">{ach.name}</span>
                                        {!ach.active && (
                                            <Badge bg="danger" className="ms-2">
                                                Felfüggesztve
                                            </Badge>
                                        )}
                                    </td>
                                    <td className="text-secondary small">{ach.description}</td>
                                    <td>
                                        <Badge bg="secondary" pill className="px-3 py-2">
                                            {criteriaLabels[ach.criteria?.type] || ach.criteria?.type}
                                        </Badge>
                                    </td>
                                    <td className="text-end px-4">
                                        <div className="admin-editor-actions justify-content-end">
                                            <Button
                                                variant="outline-info"
                                                size="sm"
                                                disabled={statusBusy || isLoading}
                                                aria-label={`Szerkesztés: ${ach.name}`}
                                                onClick={() => {
                                                    dismiss();
                                                    setEditing(ach);
                                                }}
                                            >
                                                Szerkesztés
                                            </Button>
                                            <Button
                                                aria-label={`${ach.active ? 'Felfüggesztés' : 'Visszaállítás'}: ${ach.name}`}
                                                aria-disabled={statusBusy || isLoading}
                                                variant={ach.active ? 'outline-danger' : 'outline-success'}
                                                size="sm"
                                                className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto text-nowrap"
                                                onClick={() =>
                                                    handleStatusToggle(ach.achievementId, ach.name, ach.active)
                                                }
                                            >
                                                <UiIcon name={ach.active ? 'ban' : 'refresh'} />{' '}
                                                {ach.active ? 'Felfüggesztés' : 'Visszaállítás'}
                                            </Button>
                                        </div>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </Table>
                </div>
            )}
            {editing && (
                <Modal
                    show
                    size="lg"
                    aria-labelledby="achievement-edit-title"
                    onHide={() => {
                        if (!isLoading) {
                            setEditing(null);
                            dismiss();
                        }
                    }}
                >
                    <Modal.Header closeButton={!isLoading} closeLabel="Szerkesztő bezárása">
                        <Modal.Title id="achievement-edit-title">Kitüntetés szerkesztése</Modal.Title>
                    </Modal.Header>
                    <Modal.Body>
                        <AdminContentFeedback
                            onDismiss={dismiss}
                            error={message.type === 'danger' ? message.text : ''}
                            success={message.type === 'success' ? message.text : ''}
                        />
                        <AchievementDraftEditor
                            initial={editing}
                            editing
                            busy={isLoading}
                            criteriaLabels={criteriaLabels}
                            onPreview={saveAppearance}
                            onDraftChange={dismiss}
                            onFeedback={setMessage}
                        />
                        <Button variant="outline-secondary" disabled={isLoading} onClick={copyAchievement}>
                            Másolat új feltételhez
                        </Button>
                    </Modal.Body>
                </Modal>
            )}
        </div>
    );
};

export default AchievementManager;
