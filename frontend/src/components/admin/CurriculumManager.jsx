import UiIcon from '../UiIcon';
import { topicSearchValues } from '../../utils/listSearchValues';
import CurriculumWorkDialog from './CurriculumWorkDialog';
import AdminContentFeedback from './AdminContentFeedback';
import useCursorList from '../../hooks/useCursorList';
import ListNavigation from '../ListNavigation';
import ListToolbar from '../ListToolbar';
import CurriculumChildren from './CurriculumChildren';
import React, { useCallback, useState } from 'react';
import { Button, Badge, Form, Modal } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import LanguageText from '../LanguageText';
import ExerciseImage from '../ExerciseImage';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import WordMatchingPreview from '../exercises/WordMatchingPreview';
import './CurriculumManager.css';

const CurriculumManager = ({ course }) => {
    const [scope, setScope] = useState(null);
    const [statusBusy, setStatusBusy] = useState(false);
    const [message, setMessage] = useState({ text: '', type: '' });

    const [query, setQuery] = useState('');
    const list = useCursorList(
        adminApi.getAllTopics,
        { q: query, courseId: course.courseId },
        course.courseId,
        topicSearchValues
    );
    const { visibleItems: topics, setItems: setTopics, isLoading: isLoadingTopics } = list;
    const [expandedTopic, setExpandedTopic] = useState(null);
    const [treeRevision, setTreeRevision] = useState(0);
    const [previewModal, setPreviewModal] = useState({ show: false, exercise: null });
    const [acceptedAnswers, setAcceptedAnswers] = useState([]);
    const [answerBusy, setAnswerBusy] = useState(false);
    const [answerError, setAnswerError] = useState('');
    const [clipboard, setClipboard] = useState(null);
    const [clipboardBusy, setClipboardBusy] = useState(false);

    const fetchTopics = () => {
        list.reload();
        setTreeRevision(value => value + 1);
    };
    const dismiss = useCallback(() => setMessage({ text: '', type: '' }), []);
    const open = ({ level, id, path = [], topicId, lessonId }) => {
        setScope({
            level,
            id,
            path: [course.title, ...path],
            courseId: course.courseId,
            topicId,
            lessonId,
            languageCode: course.languageCode,
        });
    };
    const saved = () => {
        setScope(null);
        fetchTopics();
        setMessage({ text: 'A tananyag módosításait mentettük.', type: 'success' });
        window.dispatchEvent(new Event('adminActionOccurred'));
        window.dispatchEvent(new Event('course-catalog-updated'));
    };
    const copyOrCut = async (item, mode, lessonId, path) => {
        if (clipboardBusy) return;
        setClipboardBusy(true);
        dismiss();
        try {
            const { data } = await adminApi.getCurriculumEditor('EXERCISE', item.exerciseId);
            if (mode === 'MOVE' && data.referenced) {
                setMessage({
                    type: 'danger',
                    text: 'A feladathoz már tartozik kiosztás vagy próba. Másolással teheted át másik leckébe.',
                });
                return;
            }
            setClipboard({
                exerciseId: item.exerciseId,
                mode,
                version: data.version,
                sourceLessonId: lessonId,
                title: item.question,
                path: path.join(' › '),
            });
        } catch (err) {
            setMessage({
                type: 'danger',
                text: err.response?.data?.message || 'Nem sikerült előkészíteni a feladatot.',
            });
        } finally {
            setClipboardBusy(false);
        }
    };
    const paste = async (targetLessonId, title) => {
        if (!clipboard || clipboardBusy) return;
        setClipboardBusy(true);
        dismiss();
        try {
            await adminApi.transferExercise(clipboard.exerciseId, {
                version: clipboard.version,
                mode: clipboard.mode,
                sourceLessonId: clipboard.sourceLessonId,
                targetLessonId,
            });
            setClipboard(null);
            setMessage({
                type: 'success',
                text:
                    clipboard.mode === 'MOVE'
                        ? `A feladat átkerült ide: ${title}`
                        : `A feladat másolata elkészült itt: ${title}`,
            });
            fetchTopics();
            window.dispatchEvent(new Event('adminActionOccurred'));
            window.dispatchEvent(new Event('course-catalog-updated'));
        } catch (err) {
            setMessage({ type: 'danger', text: err.response?.data?.message || 'A beillesztés nem sikerült.' });
        } finally {
            setClipboardBusy(false);
        }
    };

    const handleStatusToggle = async (id, type, name, currentStatus) => {
        if (statusBusy || list.pending) return;
        const nextStatus = !currentStatus;
        if (
            window.confirm(
                `Biztosan ${nextStatus ? 'visszaállítod' : 'felfüggeszted'} ezt a(z) ${type} elemet? (${name})`
            )
        ) {
            setStatusBusy(true);
            try {
                if (type === 'Témakör') await adminApi.toggleTopicStatus(id, nextStatus);
                if (type === 'Lecke') await adminApi.toggleLessonStatus(id, nextStatus);
                if (type === 'Feladat') await adminApi.toggleExerciseStatus(id, nextStatus);
                if (type === 'Témakör')
                    setTopics(previous => previous.map(t => (t.topicId === id ? { ...t, active: nextStatus } : t)));
                setMessage({ text: `${type} státusza frissítve!`, type: 'success' });
                window.dispatchEvent(new Event('adminActionOccurred'));
                return true;
            } catch (error) {
                setMessage({ text: `Hiba a(z) ${type} módosításakor.`, type: 'danger', error });
            } finally {
                setStatusBusy(false);
            }
        }
    };

    const handleShowPreview = async exercise => {
        try {
            const response = await adminApi.getExercise(exercise.exerciseId);
            setPreviewModal({ show: true, exercise: response.data });
            setAcceptedAnswers(response.data.correctAnswer?.acceptedAnswers || []);
            setAnswerError('');
        } catch {
            setMessage({ text: 'Nem sikerült betölteni az előnézetet. Próbáld újra!', type: 'danger' });
        }
    };
    const saveAnswers = async event => {
        event.preventDefault();
        if (answerBusy || !previewModal.exercise) return;
        setAnswerBusy(true);
        setAnswerError('');
        try {
            const current = previewModal.exercise;
            const { data } = await adminApi.updateTranslationAnswers(current.exerciseId, {
                answer: current.correctAnswer.answer,
                previousAcceptedAnswers: current.correctAnswer.acceptedAnswers || [],
                acceptedAnswers,
            });
            setPreviewModal({ show: true, exercise: data });
            setAcceptedAnswers(data.correctAnswer?.acceptedAnswers || []);
            window.dispatchEvent(new Event('adminActionOccurred'));
            setMessage({ text: 'A feladat további elfogadott válaszait mentettük.', type: 'success' });
        } catch (error) {
            setAnswerError(
                error.response?.data?.message || 'A válaszok mentése nem sikerült. Nyisd meg újra a feladatot.'
            );
        } finally {
            setAnswerBusy(false);
        }
    };

    return (
        <div className="cms-manager">
            <AdminContentFeedback
                onDismiss={dismiss}
                error={message.type === 'danger' ? message.text : ''}
                success={message.type === 'success' ? message.text : ''}
            />

            <div className="cms-heading">
                <div>
                    <h3 className="h5 fw-bold mb-1">Témakörök</h3>
                    <p className="text-body-secondary mb-0">Kurzus › {course.title}</p>
                </div>
                <div className="admin-editor-actions">
                    <Button variant="info" size="sm" onClick={() => open({ level: 'FULL_TOPIC' })}>
                        Új témakör ebbe a kurzusba
                    </Button>
                </div>
            </div>
            {clipboard && (
                <div className="border border-info rounded p-3 mb-3 admin-editor-actions">
                    <p className="mb-0 me-auto">
                        <strong>{clipboard.mode === 'MOVE' ? 'Kivágásra kijelölve' : 'Másolásra kijelölve'}</strong>
                        {clipboard.title && ` · ${clipboard.title}`}
                        <br />
                        <small>{clipboard.path} · A művelethez nyisd meg a célleckét.</small>
                    </p>
                    <Button
                        size="sm"
                        variant="outline-secondary"
                        disabled={clipboardBusy}
                        onClick={() => setClipboard(null)}
                    >
                        Kijelölés törlése
                    </Button>
                </div>
            )}
            {scope && (
                <CurriculumWorkDialog
                    scope={scope}
                    onClose={() => setScope(null)}
                    onSaved={saved}
                    onImported={fetchTopics}
                />
            )}
            <ListToolbar
                list={list}
                label="Témakörök"
                query={query}
                setQuery={setQuery}
                disabled={statusBusy}
                searchLabel="Témakörök keresése név vagy teljes UUID alapján"
                placeholder="Név vagy teljes UUID…"
            />
            {isLoadingTopics && <p role="status">Tananyagok betöltése…</p>}
            {!list.pending && topics.length === 0 && (
                <p className="cms-empty">
                    {query ? 'Nincs a keresésnek megfelelő témakör.' : 'Ehhez a kurzushoz még nincs témakör.'}
                </p>
            )}
            <div className="cms-topics">
                {topics.map(topic => (
                    <div key={topic.topicId} className={`cms-topic ${!topic.active ? 'cms-inactive' : ''}`}>
                        <div className="cms-topic-heading">
                            <h5 className="cms-title">
                                <Button
                                    variant="link"
                                    className="cms-expand"
                                    aria-label={topic.topicName}
                                    aria-expanded={expandedTopic === topic.topicId}
                                    aria-controls={`topic-${topic.topicId}`}
                                    onClick={() =>
                                        setExpandedTopic(expandedTopic === topic.topicId ? null : topic.topicId)
                                    }
                                >
                                    <span className="cms-chevron" aria-hidden="true">
                                        {expandedTopic === topic.topicId ? '⌄' : '›'}
                                    </span>
                                    {topic.topicName}
                                </Button>
                            </h5>
                            <div className="cms-actions">
                                <Badge bg={topic.active ? 'success' : 'danger'}>
                                    {topic.active ? 'Aktív' : 'Felfüggesztve'}
                                </Badge>
                                <Button
                                    variant="outline-info"
                                    size="sm"
                                    onClick={() =>
                                        open({ level: 'FULL_TOPIC', id: topic.topicId, path: [topic.topicName] })
                                    }
                                >
                                    Témakör szerkesztése
                                </Button>
                                <Button
                                    variant={topic.active ? 'outline-danger' : 'outline-success'}
                                    size="sm"
                                    aria-disabled={statusBusy || list.pending}
                                    aria-label={`${topic.active ? 'Témakör Felfüggesztése' : 'Témakör Visszaállítása'}: ${topic.topicName}`}
                                    onClick={() =>
                                        handleStatusToggle(topic.topicId, 'Témakör', topic.topicName, topic.active)
                                    }
                                >
                                    {topic.active ? 'Felfüggesztés' : 'Visszaállítás'}
                                </Button>
                            </div>
                        </div>
                        {expandedTopic === topic.topicId && (
                            <div id={`topic-${topic.topicId}`} className="cms-topic-body">
                                <div className="admin-editor-actions my-3">
                                    <h6 className="mb-0 me-auto">Leckék · {topic.topicName}</h6>
                                    <Button
                                        variant="info"
                                        size="sm"
                                        onClick={() =>
                                            open({ level: 'LESSON', topicId: topic.topicId, path: [topic.topicName] })
                                        }
                                    >
                                        Új lecke ebbe a témakörbe
                                    </Button>
                                </div>
                                <CurriculumChildren
                                    kind="lessons"
                                    id={topic.topicId}
                                    path={[topic.topicName]}
                                    onWork={open}
                                    clipboard={clipboard}
                                    clipboardBusy={clipboardBusy}
                                    onCopyOrCut={copyOrCut}
                                    onPaste={paste}
                                    revision={treeRevision}
                                    onStatus={handleStatusToggle}
                                    onPreview={handleShowPreview}
                                    disabled={statusBusy || list.pending}
                                />
                            </div>
                        )}
                    </div>
                ))}
            </div>
            <ListNavigation list={list} label="Témakörök" disabled={statusBusy} />
            {/* FELADAT ELŐNÉZET MODAL */}
            <Modal
                show={previewModal.show}
                onHide={() => setPreviewModal({ show: false, exercise: null })}
                aria-labelledby="curriculum-preview-title"
                centered
                size="lg"
            >
                <Modal.Header closeButton closeLabel="Előnézet bezárása" className="bg-dark border-secondary">
                    <Modal.Title as="h2" lang="hu" id="curriculum-preview-title" className="h4 app-accent-text fw-bold">
                        <UiIcon name="cards" className="me-1" />
                        {exerciseTypeLabel(previewModal.exercise?.type)} – Előnézet
                    </Modal.Title>
                </Modal.Header>
                <Modal.Body className="bg-dark text-light p-4">
                    {previewModal.exercise && (
                        <div>
                            <h3 className="h4 text-info mb-4">
                                <LanguageText
                                    text={previewModal.exercise.content?.question || 'Nincs megadva szöveges kérdés'}
                                    lang={previewModal.exercise.content?.questionLang || 'hu'}
                                    parts={previewModal.exercise.content?.questionParts}
                                />
                            </h3>

                            <ExerciseImage exercise={previewModal.exercise} maxHeight={180} />
                            {previewModal.exercise.content?.options && (
                                <div className="mb-4">
                                    <strong className="text-secondary text-uppercase small tracking-wide">
                                        Válaszlehetőségek:
                                    </strong>
                                    <div
                                        className="d-flex flex-wrap gap-2 mt-2"
                                        role="group"
                                        tabIndex={0}
                                        lang={previewModal.exercise.content?.answerLang || 'hu'}
                                        aria-label={previewModal.exercise.content.options.join(', ')}
                                    >
                                        {previewModal.exercise.content.options.map((opt, i) => (
                                            <Badge
                                                key={i}
                                                lang={previewModal.exercise.content?.answerLang}
                                                bg="secondary"
                                                className="fs-6 py-2 px-3 fw-normal rounded-pill"
                                            >
                                                {opt}
                                            </Badge>
                                        ))}
                                    </div>
                                </div>
                            )}

                            {previewModal.exercise.type === 'WORD_MATCHING' ? (
                                <WordMatchingPreview
                                    board={previewModal.exercise.content?.matching}
                                    pairs={previewModal.exercise.correctAnswer?.pairs}
                                />
                            ) : (
                                previewModal.exercise.correctAnswer && (
                                    <div className="mt-4 p-3 border border-success rounded-4 bg-success bg-opacity-10 shadow-sm">
                                        <strong className="text-success text-uppercase small d-block mb-1">
                                            Helyes válasz:
                                        </strong>
                                        <span
                                            lang={previewModal.exercise.content?.answerLang}
                                            className="fs-5 fw-bold text-light"
                                        >
                                            {previewModal.exercise.correctAnswer?.answer ||
                                                JSON.stringify(previewModal.exercise.correctAnswer)}
                                        </span>
                                        {previewModal.exercise.type === 'TRANSLATION' &&
                                            previewModal.exercise.correctAnswer?.acceptedAnswers?.length > 0 && (
                                                <div className="small mt-2">
                                                    {'További elfogadott válaszok: '}
                                                    {previewModal.exercise.correctAnswer.acceptedAnswers.join(', ')}
                                                </div>
                                            )}
                                    </div>
                                )
                            )}
                            {previewModal.exercise.type === 'TRANSLATION' && (
                                <Form onSubmit={saveAnswers} className="mt-4 border-top border-secondary pt-3">
                                    <h4 className="h6">További elfogadott válaszok szerkesztése</h4>
                                    <p className="small text-secondary">
                                        Csak ehhez a feladathoz érvényesek. A fő megoldás változatlan marad; a már
                                        megkezdett próbák a korábbi feladatsort használják.
                                    </p>
                                    {answerError && (
                                        <p role="alert" className="text-danger">
                                            {answerError}
                                        </p>
                                    )}
                                    {acceptedAnswers.map((value, index) => (
                                        <div key={index} className="d-flex gap-2 mb-2 align-items-start">
                                            <Form.Control
                                                style={{ minWidth: 0 }}
                                                aria-label={`Elfogadott válasz ${index + 1}`}
                                                required
                                                maxLength={10000}
                                                value={value}
                                                disabled={answerBusy}
                                                onChange={event =>
                                                    setAcceptedAnswers(previous =>
                                                        previous.map((item, i) =>
                                                            i === index ? event.target.value : item
                                                        )
                                                    )
                                                }
                                            />
                                            <Button
                                                type="button"
                                                variant="outline-danger"
                                                className="flex-shrink-0 text-nowrap"
                                                disabled={answerBusy}
                                                aria-label={`Elfogadott válasz ${index + 1} törlése`}
                                                onClick={() =>
                                                    setAcceptedAnswers(previous =>
                                                        previous.filter((_, i) => i !== index)
                                                    )
                                                }
                                            >
                                                Törlés
                                            </Button>
                                        </div>
                                    ))}
                                    <div className="d-flex flex-wrap gap-2">
                                        <Button
                                            type="button"
                                            variant="outline-info"
                                            disabled={answerBusy || acceptedAnswers.length >= 10}
                                            onClick={() => setAcceptedAnswers(previous => [...previous, ''])}
                                        >
                                            Válasz hozzáadása
                                        </Button>
                                        <Button type="submit" variant="info" disabled={answerBusy}>
                                            Elfogadott válaszok mentése
                                        </Button>
                                    </div>
                                </Form>
                            )}
                        </div>
                    )}
                </Modal.Body>
            </Modal>
        </div>
    );
};

export default CurriculumManager;
