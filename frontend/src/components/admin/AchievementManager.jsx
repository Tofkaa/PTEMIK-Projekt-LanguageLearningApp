import { safeError } from '../../utils/safeError';
import React, { useState, useEffect } from 'react';
import { Card, Form, Button, Spinner, Table, Badge } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import LearningFeedback from '../LearningFeedback';

const criteriaLabels = {
    FIRST_LESSON: 'Első lecke', LESSON_COUNT: 'Elvégzett leckék', LESSON_MASTERY: 'Lecke-mastery',
    TOPIC_MASTERY: 'Témakör-mastery', XP_MILESTONE: 'XP-mérföldkő', PERFECT_SCORE: 'Hibátlan lecke',
    SOCIAL_FRIENDS: 'Barátok', SOCIAL_DUELS: 'Kihívások', STREAK_DAYS: 'Napi sorozat',
    VOCAB_COUNT: 'Szókártyák', MASTERED_VOCAB_COUNT: 'Elsajátított szókártyák',
};

const AchievementManager = () => {
    const [selectedFile, setSelectedFile] = useState(null);
    const [isLoading, setIsLoading] = useState(false);
    const [message, setMessage] = useState({ text: '', type: '' });
    const [achievements, setAchievements] = useState([]);
    const [isLoadingAch, setIsLoadingAch] = useState(true);
    const [statusBusy, setStatusBusy] = useState(false);
    const [query, setQuery] = useState('');
    const [category, setCategory] = useState('');
    const categories = [...new Set(achievements.map(award => award.criteria?.type).filter(Boolean))];
    const visibleAchievements = achievements.filter(award => (!category || award.criteria?.type === category)
        && (award.name.toLocaleLowerCase('hu').includes(query.trim().toLocaleLowerCase('hu'))
            || award.achievementId?.toLowerCase() === query.trim().toLowerCase()));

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
        } catch (error) {
            console.error("Hiba a kitüntetések lekérésekor:", safeError(error));
            setAchievements([]);
            setMessage({ text: 'Nem sikerült betölteni a kitüntetéseket. Próbáld újra az oldal frissítésével!', type: 'danger' });
        } finally {
            setIsLoadingAch(false);
        }
    };

    const handleFileChange = (e) => {
        const file = e.target.files[0];
        if (file && file.type === "application/json") {
            setSelectedFile(file); setMessage({ text: '', type: '' });
        } else {
            setSelectedFile(null); setMessage({ text: 'Csak .json fájlt!', type: 'danger' });
        }
    };

    const handleUpload = async () => {
        if (!selectedFile || isLoading) return;
        setIsLoading(true); setMessage({ text: '', type: '' });
        const reader = new FileReader();
        reader.onload = async (e) => {
            try {
                const jsonData = JSON.parse(e.target.result);
                await adminApi.importAchievements(jsonData);
                setMessage({ text: 'Kitüntetések sikeresen importálva!', type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
                setSelectedFile(null);
                document.getElementById('achievement-upload-input').value = '';
                fetchAchievements(); 
            } catch (error) {
                setMessage({ text: error.response?.data?.message || 'Hiba az importálás során. Ellenőrizd a JSON-fájlt!', type: 'danger' });
            } finally { setIsLoading(false); }
        };
        reader.onerror = () => {
            setMessage({ text: 'Nem sikerült elolvasni a fájlt. Válaszd ki újra, és próbáld meg ismét!', type: 'danger' });
            setIsLoading(false);
        };
        reader.readAsText(selectedFile);
    };

    const handleStatusToggle = async (id, name, currentStatus) => {
        if (statusBusy) return;
        const nextStatus = !currentStatus;
        if (window.confirm(`Biztosan ${nextStatus ? 'visszaállítod' : 'felfüggeszted'} ezt a kitüntetést? (${name})`)) {
            setStatusBusy(true);
            try {
                await adminApi.toggleAchievementStatus(id, nextStatus);
                setMessage({ text: 'Kitüntetés státusza frissítve!', type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
                
                setAchievements(prev => prev.map(ach => 
                    ach.achievementId === id ? { ...ach, active: nextStatus } : ach
                ));
            } catch (error) {
                setMessage({ text: 'Hiba a művelet során.', type: 'danger' , error});
            } finally {
                setStatusBusy(false);
            }
        }
    };

    return (
        <div>
            <LearningFeedback onDismiss={() => setMessage({ text: '', type: '' })} error={message.type === 'danger' ? message.text : ''}
                feedback={message.type === 'success' ? { type: 'success', msg: message.text } : null} />

            <Card className="bg-dark border-secondary shadow-lg mb-4 rounded-4">
                <Card.Body className="p-4">
                    <h3 className="h5 text-info fw-bold mb-3">Kitüntetések JSON Importálása</h3>
                    <Form.Group className="mb-4" controlId="achievement-upload-input">
                        <Form.Label>Kitüntetések JSON-fájlja</Form.Label>
                        <Form.Control type="file" accept=".json" disabled={isLoading} onChange={handleFileChange} className="bg-dark text-light border-secondary rounded-3" />
                    </Form.Group>
                    <Button variant="info" className="fw-bold px-4 text-dark rounded-pill" onClick={handleUpload} aria-disabled={!selectedFile || isLoading} aria-busy={isLoading}>
                        {isLoading && <Spinner as="span" animation="border" size="sm" aria-hidden="true" className="me-2"/>}Kitüntetések Feltöltése
                    </Button>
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
                        {categories.map(type => <option key={type} value={type}>{criteriaLabels[type] || type}</option>)}
                    </Form.Select>
                </Form.Group>
            </div>
            {isLoadingAch ? (
                <div role="status" className="text-center py-4"><Spinner animation="border" variant="info" aria-hidden="true" /> Kitüntetések betöltése…</div>
            ) : visibleAchievements.length === 0 ? (
                <p className="text-secondary">{achievements.length ? 'Nincs a szűrésnek megfelelő kitüntetés.' : 'Még nincsenek kitüntetések a rendszerben.'}</p>
            ) : (
                <div role="region" tabIndex={0} aria-label="Kitüntetések, görgethető táblázat" className="table-responsive rounded-4 border border-secondary">
                    <Table hover variant="dark" className="admin-data-table achievement-admin-table m-0 align-middle">
                        <caption className="visually-hidden">Menedzselt kitüntetések és státuszműveleteik</caption>
                        <thead className="bg-black bg-opacity-25">
                            <tr className="text-secondary">
                                <th scope="col" className="py-3 px-4">Ikon & Név</th>
                                <th scope="col" className="py-3">Leírás</th>
                                <th scope="col" className="py-3">Kategória</th>
                                <th scope="col" className="text-end py-3 px-4">Művelet</th>
                            </tr>
                        </thead>
                        <tbody>
                            {visibleAchievements.map(ach => (
                                <tr key={ach.achievementId} className={!ach.active ? 'bg-danger bg-opacity-10' : ''}>
                                    <td className="px-4">
                                        <span aria-hidden="true" className="fs-4 me-3">{ach.iconUrl}</span>
                                        <span className="fw-bold text-light">{ach.name}</span>
                                        {!ach.active && <Badge bg="danger" className="ms-2">Felfüggesztve</Badge>}
                                    </td>
                                    <td className="text-secondary small">{ach.description}</td>
                                    <td><Badge bg="secondary" pill className="px-3 py-2">{criteriaLabels[ach.criteria?.type] || ach.criteria?.type}</Badge></td>
                                    <td className="text-end px-4">
                                        <Button
                                            aria-label={`${ach.active ? 'Felfüggesztés' : 'Visszaállítás'}: ${ach.name}`}
                                            aria-disabled={statusBusy}
                                            variant={ach.active ? "outline-danger" : "outline-success"} 
                                            size="sm" 
                                            className="rounded-pill px-3 fw-bold d-flex align-items-center gap-2 ms-auto text-nowrap"
                                            onClick={() => handleStatusToggle(ach.achievementId, ach.name, ach.active)}
                                        >
                                            <span aria-hidden="true">{ach.active ? '🛑' : '♻️'}</span> {ach.active ? 'Felfüggesztés' : 'Visszaállítás'}
                                        </Button>
                                    </td>
                                </tr>
                            ))}
                        </tbody>
                    </Table>
                </div>
            )}
        </div>
    );
};

export default AchievementManager;
