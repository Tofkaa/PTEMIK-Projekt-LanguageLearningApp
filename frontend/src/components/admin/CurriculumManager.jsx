import { topicSearchValues } from '../../utils/listSearchValues';
import CurriculumImporter from './CurriculumImporter';
import { courseDisplayName } from '../../utils/courseDisplay';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import CurriculumChildren from './CurriculumChildren';
import React, { useState } from 'react';
import { Button, Badge, Modal } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import LanguageText from '../LanguageText';
import ExerciseImage from '../ExerciseImage';
import LearningFeedback from '../LearningFeedback';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import WordMatchingPreview from '../exercises/WordMatchingPreview';
import './CurriculumManager.css';



const CurriculumManager = () => {
    const [showImport, setShowImport] = useState(false);
    const [statusBusy, setStatusBusy] = useState(false);
    const [message, setMessage] = useState({ text: '', type: '' });
    
    const [query, setQuery] = useState('');
    const [direction, setDirection] = useState('ASC');
    const list = useCursorList(adminApi.getAllTopics, { q: query, direction }, '', topicSearchValues);
    const { items: topics, setItems: setTopics, isLoading: isLoadingTopics } = list;
    const [expandedTopic, setExpandedTopic] = useState(null);
    const [treeRevision, setTreeRevision] = useState(0);
    const [previewModal, setPreviewModal] = useState({ show: false, exercise: null });

    const fetchTopics = () => { list.reload(); setTreeRevision(value => value + 1); };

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
        <div className="cms-manager">
            <LearningFeedback error={message.type === 'danger' ? message.text : ''}
                feedback={message.type !== 'danger' && message.text ? { type: message.type, msg: message.text } : null} />

            <div className="cms-heading">
                <div><h3 className="h4 fw-bold mb-1">Tananyagok</h3>
                    <p className="text-secondary mb-0">Kurzusok, témakörök és leckék kezelése.</p></div>
                <Button variant="outline-info" size="sm" aria-expanded={showImport} aria-controls="curriculum-import-panel"
                    onClick={() => setShowImport(value => !value)}>Tananyag importálása</Button>
            </div>
            <section id="curriculum-import-panel" hidden={!showImport} aria-label="Tananyag importálása">
            <CurriculumImporter onImported={fetchTopics} />
            </section>
            <ListToolbar list={list} label="Témakörök" query={query} setQuery={setQuery} direction={direction} setDirection={setDirection} disabled={statusBusy} />
            {isLoadingTopics && <p role="status">Tananyagok betöltése…</p>}
            {!list.pending && topics.length === 0 && <p className="cms-empty">Nincs a keresésnek megfelelő témakör.</p>}
            {Object.entries(topics.reduce((groups, topic) => {
                (groups[topic.courseId || topic.courseCode] ||= []).push(topic); return groups;
            }, {})).map(([code, courseTopics]) => <section key={code} className="cms-course" aria-label={`${courseDisplayName(courseTopics[0])} kurzus`}>
                <div className="cms-course-heading"><h4 className="h5 mb-0">
                    {courseDisplayName(courseTopics[0])}</h4>
                    <span className="text-secondary small">{courseTopics.length} témakör ezen az oldalon</span></div>
                <div className="cms-topics">
                    {courseTopics.map(topic => <div key={topic.topicId} className={`cms-topic ${!topic.active ? 'cms-inactive' : ''}`}>
                        <div className="cms-topic-heading">
                            <h5 className="cms-title"><Button variant="link" className="cms-expand" aria-label={topic.topicName}
                                aria-expanded={expandedTopic === topic.topicId} aria-controls={`topic-${topic.topicId}`}
                                onClick={() => setExpandedTopic(expandedTopic === topic.topicId ? null : topic.topicId)}>
                                <span className="cms-chevron" aria-hidden="true">{expandedTopic === topic.topicId ? '⌄' : '›'}</span>{topic.topicName}</Button></h5>
                            <div className="cms-actions"><Badge bg={topic.active ? 'success' : 'danger'}>{topic.active ? 'Aktív' : 'Felfüggesztve'}</Badge>
                                <Button variant={topic.active ? 'outline-danger' : 'outline-success'} size="sm" aria-disabled={statusBusy}
                                    aria-label={`${topic.active ? 'Témakör Felfüggesztése' : 'Témakör Visszaállítása'}: ${topic.topicName}`}
                                    onClick={() => handleStatusToggle(topic.topicId, 'Témakör', topic.topicName, topic.active)}>{topic.active ? 'Felfüggesztés' : 'Visszaállítás'}</Button></div>
                        </div>
                        {expandedTopic === topic.topicId && <div id={`topic-${topic.topicId}`} className="cms-topic-body">
                            <CurriculumChildren kind="lessons" id={topic.topicId} revision={treeRevision} onStatus={handleStatusToggle} onPreview={handleShowPreview} disabled={statusBusy} />
                        </div>}
                    </div>)}
                </div>
            </section>)}
            <ListNavigation list={list} label="Témakörök" disabled={statusBusy} />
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

                            {previewModal.exercise.type === 'WORD_MATCHING'
                                ? <WordMatchingPreview board={previewModal.exercise.content?.matching}
                                    pairs={previewModal.exercise.correctAnswer?.pairs} />
                                : previewModal.exercise.correctAnswer && (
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


        </div>
    );
};

export default CurriculumManager;
