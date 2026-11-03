import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import CurriculumChildren from './CurriculumChildren';
import React, { useState } from 'react';
import { Card, Form, Button, Spinner, Badge, Modal, Row, Col } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import LanguageText from '../LanguageText';
import ExerciseImage from '../ExerciseImage';
import LearningFeedback from '../LearningFeedback';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';

const AVAILABLE_COURSES = {
    'en': { name: 'Angol', flag: '🇬🇧' },
    'es': { name: 'Spanyol', flag: '🇪🇸' },
    'de': { name: 'Német', flag: '🇩🇪' }
};

const CurriculumManager = () => {
    const [selectedFile, setSelectedFile] = useState(null);
    const [isLoading, setIsLoading] = useState(false);
    const [statusBusy, setStatusBusy] = useState(false);
    const [message, setMessage] = useState({ text: '', type: '' });
    
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('ASC');
    const list = useCursorList(adminApi.getAllTopics, { q: query, direction });
    const { items: topics, setItems: setTopics, isLoading: isLoadingTopics } = list;
    const [expandedTopic, setExpandedTopic] = useState(null);
    const [treeRevision, setTreeRevision] = useState(0);
    const [previewModal, setPreviewModal] = useState({ show: false, exercise: null });

    const [importLevel, setImportLevel] = useState('FULL_TOPIC');
    const [targetTopicId, setTargetTopicId] = useState('');
    const [targetTopicLabel, setTargetTopicLabel] = useState('');
    const [targetLessonId, setTargetLessonId] = useState('');
    
    const [importCourseCode, setImportCourseCode] = useState('en');

    const fetchTopics = () => { list.reload(); setTreeRevision(value => value + 1); };

    const handleFileChange = (e) => {
        const file = e.target.files[0];
        if (file && file.type === "application/json") {
            setSelectedFile(file); setMessage({ text: '', type: '' });
        } else {
            setSelectedFile(null); setMessage({ text: 'Kérlek, csak érvényes .json fájlt tölts fel!', type: 'danger' });
        }
    };

    const handleUpload = async () => {
        if (!selectedFile || isLoading) return;

        if (importLevel === 'LESSON' && !targetTopicId) {
            setMessage({ text: 'Kérlek válaszd ki a cél Témakört!', type: 'warning' });
            return;
        }
        if (importLevel === 'EXERCISE' && !targetLessonId) {
            setMessage({ text: 'Kérlek válaszd ki a cél Leckét!', type: 'warning' });
            return;
        }

        setIsLoading(true); setMessage({ text: '', type: '' });
        const reader = new FileReader();
        reader.onload = async (e) => {
            try {
                let jsonData = JSON.parse(e.target.result);
                
                if (importLevel === 'FULL_TOPIC') {
                    if (Array.isArray(jsonData)) {
                        jsonData = jsonData.map(topic => ({ ...topic, courseCode: importCourseCode }));
                    } else {
                        jsonData.courseCode = importCourseCode;
                    }
                    await adminApi.importCurriculum(jsonData);
                } else if (importLevel === 'LESSON') {
                    await adminApi.importLessons(targetTopicId, jsonData);
                } else if (importLevel === 'EXERCISE') {
                    await adminApi.importExercises(targetLessonId, jsonData);
                }

                setMessage({ text: 'Tananyag sikeresen importálva!', type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
                setSelectedFile(null);
                document.getElementById('json-upload-input').value = '';
               
                setImportLevel('FULL_TOPIC');
                setTargetTopicId('');
                setTargetLessonId('');
                
                fetchTopics();
            } catch (error) {
                setMessage({ text: error.response?.data?.message || 'Hiba az importálás során. Ellenőrizd a JSON formátumát!', type: 'danger' });
            } finally { setIsLoading(false); }
        };
        reader.onerror = () => {
            setMessage({ text: 'Nem sikerült elolvasni a fájlt. Válaszd ki újra, és próbáld meg ismét!', type: 'danger' });
            setIsLoading(false);
        };
        reader.readAsText(selectedFile);
    };

    const handleStatusToggle = async (id, type, name, currentStatus) => {
        if (statusBusy) return;
        const nextStatus = !currentStatus;
        if (window.confirm(`Biztosan ${nextStatus ? 'visszaállítod' : 'felfüggeszted'} ezt a(z) ${type} elemet? (${name})`)) {
            setStatusBusy(true);
            try {
                if (type === 'Témakör') await adminApi.toggleTopicStatus(id, nextStatus);
                if (type === 'Lecke') await adminApi.toggleLessonStatus(id, nextStatus);
                if (type === 'Feladat') await adminApi.toggleExerciseStatus(id, nextStatus);
                if (type === 'Témakör') setTopics(previous => previous.map(t => t.topicId === id ? { ...t, active: nextStatus } : t));
                setMessage({ text: `${type} státusza frissítve!`, type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
                return true;
            } catch (error) {
                setMessage({ text: `Hiba a(z) ${type} módosításakor.`, type: 'danger', error});
            } finally {
                setStatusBusy(false);
            }
        }
    };

    const handleShowPreview = async exercise => {
        try {
            const response = await adminApi.getExercise(exercise.exerciseId);
            setPreviewModal({ show: true, exercise: response.data });
        } catch { setMessage({ text: 'Nem sikerült betölteni az előnézetet. Próbáld újra!', type: 'danger' }); }
    };

    return (
        <div>
            <LearningFeedback error={message.type === 'danger' ? message.text : ''}
                feedback={message.type !== 'danger' && message.text ? { type: message.type, msg: message.text } : null} />

            <ListToolbar list={list} label="Témakörök" query={query} setQuery={setQuery} direction={direction} setDirection={setDirection} disabled={isLoading || statusBusy} />
            <p>A témakör keresése és lapozása az importálás célválasztóját is szűri.</p>
            <Card className="bg-dark border-secondary shadow-lg mb-4 rounded-4">
                <Card.Body className="p-4">
                    <h3 className="h5 text-info fw-bold mb-4">Tananyag JSON Importálása</h3>
                    
                    <Row className="mb-4">
                        <Col md={3}>
                            <Form.Group controlId="curriculum-import-level">
                                <Form.Label className="text-secondary small fw-bold">Mit szeretnél importálni?</Form.Label>
                                <Form.Select 
                                    className="bg-dark text-light border-secondary shadow-sm"
                                    value={importLevel}
                                    disabled={isLoading}
                                    onChange={(e) => {
                                        const nextLevel = e.currentTarget.value;
                                        if (!['FULL_TOPIC', 'LESSON', 'EXERCISE'].includes(nextLevel) || nextLevel === importLevel) return;
                                        setImportLevel(nextLevel);
                                        setTargetTopicId('');
                                        setTargetLessonId('');
                                    }}
                                >
                                    <option value="FULL_TOPIC">Új Témakör (Teljes struktúra)</option>
                                    <option value="LESSON">Új Lecke (Meglévő témakörbe)</option>
                                    <option value="EXERCISE">Új Feladatok (Meglévő leckéhez)</option>
                                </Form.Select>
                            </Form.Group>
                        </Col>

                        {/* Csak Témakör esetén bekérjük a Nyelvet */}
                        {importLevel === 'FULL_TOPIC' && (
                            <Col md={3}>
                                <Form.Group controlId="curriculum-import-course">
                                    <Form.Label className="text-secondary small fw-bold">Nyelv (Kurzus)</Form.Label>
                                    <Form.Select 
                                        className="bg-dark text-light border-secondary shadow-sm"
                                        value={importCourseCode}
                                        disabled={isLoading}
                                        onChange={(e) => setImportCourseCode(e.target.value)}
                                    >
                                        {Object.entries(AVAILABLE_COURSES).map(([code, data]) => (
                                            <option key={code} value={code}>
                                                {data.flag} {data.name}
                                            </option>
                                        ))}
                                    </Form.Select>
                                </Form.Group>
                            </Col>
                        )}

                        {/* Csak akkor mutatjuk, ha Leckét VAGY Feladatot importál */}
                        {(importLevel === 'LESSON' || importLevel === 'EXERCISE') && (
                            <Col md={4}>
                                <Form.Group controlId="curriculum-import-topic">
                                    <Form.Label className="text-secondary small fw-bold">Cél Témakör</Form.Label>
                                    <Form.Select 
                                        className="bg-dark text-light border-secondary shadow-sm"
                                        value={targetTopicId}
                                        disabled={isLoading}
                                        onChange={(e) => {
                                            setTargetTopicId(e.target.value);
                                            setTargetTopicLabel(e.target.selectedOptions[0]?.textContent || '');
                                            setTargetLessonId(''); // Reset lecke ha témakört vált
                                        }}
                                    >
                                        <option value="">-- Válassz Témakört --</option>
                                        {targetTopicId && !topics.some(t => t.topicId === targetTopicId) && <option value={targetTopicId}>{targetTopicLabel} (másik oldalon)</option>}
                                        {topics.map(t => (
                                            <option key={t.topicId} value={t.topicId}>
                                                [{AVAILABLE_COURSES[t.courseCode || 'en']?.flag}] {t.topicName}
                                            </option>
                                        ))}
                                    </Form.Select>
                                </Form.Group>
                            </Col>
                        )}

                        {/* Csak akkor mutatjuk, ha Feladatot importál */}
                        {importLevel === 'EXERCISE' && (
                            <Col md={4}>
                                <Form.Group controlId="curriculum-import-lesson">
                                    <Form.Label className="text-secondary small fw-bold">Cél Lecke</Form.Label>
                                    <CurriculumChildren kind="lesson-picker" id={targetTopicId} value={targetLessonId} onSelect={setTargetLessonId} disabled={isLoading} />
                                </Form.Group>
                            </Col>
                        )}
                    </Row>

                    <Form.Group className="mb-4" controlId="json-upload-input">
                        <Form.Label>Tananyag JSON-fájlja</Form.Label>
                        <Form.Control type="file" accept=".json" disabled={isLoading} aria-describedby="curriculum-import-help" onChange={handleFileChange} className="bg-dark text-light border-secondary rounded-3" />
                        <Form.Text id="curriculum-import-help" className="text-secondary">
                            {importLevel === 'FULL_TOPIC' && "Tölts fel egy JSON array-t, ami TopicImportRequest objektumokat tartalmaz."}
                            {importLevel === 'LESSON' && "Tölts fel egy JSON array-t, ami LessonImportRequest objektumokat tartalmaz."}
                            {importLevel === 'EXERCISE' && "Tölts fel egy JSON array-t, ami ExerciseImportRequest objektumokat tartalmaz."}
                        </Form.Text>
                    </Form.Group>

                    <Button variant="info" className="fw-bold px-4 text-dark rounded-pill" onClick={handleUpload} aria-disabled={!selectedFile || isLoading} aria-busy={isLoading}>
                        {isLoading && <Spinner as="span" animation="border" size="sm" aria-hidden="true" className="me-2"/>}Kiválasztott JSON Importálása
                    </Button>
                </Card.Body>
            </Card>

            <h3 className="h4 text-light fw-bold mb-4">Meglévő Tananyagok (Kezelés)</h3>
            
            {isLoadingTopics && <p role="status">Tananyagok betöltése…</p>}
            {topics.map(topic => <Card key={topic.topicId} className="bg-dark border-secondary mb-3">
                <Card.Header className="d-flex flex-wrap gap-3 align-items-center">
                    <h5><Button variant="outline-info" aria-label={topic.topicName} aria-expanded={expandedTopic === topic.topicId} onClick={() => setExpandedTopic(expandedTopic === topic.topicId ? null : topic.topicId)}>{topic.topicName}</Button></h5><span>{AVAILABLE_COURSES[topic.courseCode]?.name || topic.courseCode}</span>
                    <Badge bg={topic.active ? 'success' : 'danger'}>{topic.active ? 'Aktív' : 'Felfüggesztve'}</Badge>
                    <Button variant="outline-warning" aria-disabled={statusBusy} onClick={() => handleStatusToggle(topic.topicId, 'Témakör', topic.topicName, topic.active)}>{topic.active ? 'Témakör Felfüggesztése' : 'Témakör Visszaállítása'}: {topic.topicName}</Button>
                </Card.Header>
                {expandedTopic === topic.topicId && <Card.Body><CurriculumChildren kind="lessons" id={topic.topicId} revision={treeRevision} onStatus={handleStatusToggle} onPreview={handleShowPreview} disabled={statusBusy} /></Card.Body>}
            </Card>)}

            <ListNavigation list={list} label="Témakörök" disabled={isLoading || statusBusy} />
            {/* FELADAT ELŐNÉZET MODAL */}
            <Modal show={previewModal.show} onHide={() => setPreviewModal({ show: false, exercise: null })} aria-labelledby="curriculum-preview-title" centered size="lg">
                <Modal.Header closeButton closeLabel="Előnézet bezárása" className="bg-dark border-secondary">
                    <Modal.Title as="h2" lang="hu" id="curriculum-preview-title" className="h4 app-accent-text fw-bold">
                        <span aria-hidden="true">🧩 </span>{exerciseTypeLabel(previewModal.exercise?.type)} – Előnézet
                    </Modal.Title>
                </Modal.Header>
                <Modal.Body className="bg-dark text-light p-4">
                    {previewModal.exercise && (
                        <div>
                            <h3 className="h4 text-info mb-4">
                                <LanguageText text={previewModal.exercise.content?.question || 'Nincs megadva szöveges kérdés'}
                                    lang={previewModal.exercise.content?.questionLang || 'hu'} parts={previewModal.exercise.content?.questionParts} />
                            </h3>
                            
                            <ExerciseImage exercise={previewModal.exercise} maxHeight={180} />
                            {previewModal.exercise.content?.options && (
                                <div className="mb-4">
                                    <strong className="text-secondary text-uppercase small tracking-wide">Válaszlehetőségek:</strong>
                                    <div className="d-flex flex-wrap gap-2 mt-2" role="group" tabIndex={0}
                                        lang={previewModal.exercise.content?.answerLang || 'hu'}
                                        aria-label={previewModal.exercise.content.options.join(', ')}>
                                        {previewModal.exercise.content.options.map((opt, i) => (
                                            <Badge key={i} lang={previewModal.exercise.content?.answerLang} bg="secondary" className="fs-6 py-2 px-3 fw-normal rounded-pill">
                                                {opt}
                                            </Badge>
                                        ))}
                                    </div>
                                </div>
                            )}

                            {previewModal.exercise.correctAnswer && (
                                <div className="mt-4 p-3 border border-success rounded-4 bg-success bg-opacity-10 shadow-sm">
                                    <strong className="text-success text-uppercase small d-block mb-1">Helyes válasz:</strong>
                                    <span lang={previewModal.exercise.content?.answerLang} className="fs-5 fw-bold text-light">
                                        {previewModal.exercise.correctAnswer?.answer || JSON.stringify(previewModal.exercise.correctAnswer)}
                                    </span>
                                </div>
                            )}
                        </div>
                    )}
                </Modal.Body>
            </Modal>

            <style>{`
                .custom-dark-accordion .accordion-button { background-color: var(--bs-dark); color: white; border-radius: 12px; }
                .custom-dark-accordion .accordion-button:not(.collapsed) { background-color: #2b3035; color: var(--bs-info); box-shadow: inset 0 -1px 0 rgba(255,255,255,0.1); }
                .custom-dark-accordion .accordion-button::after { filter: invert(1) grayscale(100%) brightness(200%); }
                .hover-scale:hover { transform: scale(1.02); }
            `}</style>
        </div>
    );
};

export default CurriculumManager;
