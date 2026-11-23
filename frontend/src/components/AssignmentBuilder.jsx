import UiIcon from './UiIcon';
import { useState } from 'react';
import { Button, Row, Col, ListGroup, Modal, Form, Spinner } from 'react-bootstrap';
import { assignmentApi } from '../services/assignmentApi';
import { lessonApi } from '../services/lessonApi';
import { formatToUtcForServer } from '../utils/dateUtils';
import { safeError } from '../utils/safeError';
import WordMatchingPreview from './exercises/WordMatchingPreview';
import { exerciseTypeLabel } from '../utils/exerciseTypeLabel';
import AssignmentInitialTiming from './AssignmentInitialTiming';
import LearningFeedback from './LearningFeedback';

/** Teacher assignment creation state, selection and submission lifecycle. */
export default function AssignmentBuilder({ classroomId, classroomCourseId, acceptedMembers, onCreated }) {
    const [isAssignmentModalOpen, setIsAssignmentModalOpen] = useState(false);
    const [initialTiming, setInitialTiming] = useState({});
    const [assignmentError, setAssignmentError] = useState('');

    const [lessons, setLessons] = useState([]);
    const [selectedLessonId, setSelectedLessonId] = useState('');
    const [availableExercises, setAvailableExercises] = useState([]);

    const [selectedExercisesData, setSelectedExercisesData] = useState([]);
    const [assignmentMode, setAssignmentMode] = useState('TEST');

    /**
     * @typedef {Object} AssignmentFormState
     * Represents the configuration payload for creating a new assignment.
     */
    const [assignmentForm, setAssignmentForm] = useState({
        title: '',
        description: '',
        hasFeedback: false,
        allowDictionary: true,
        isTest: false,
        isRandomized: true,
        allowRetries: false,
        allowLateSubmission: false,
        maxAttempts: '',
        timeLimitMinutes: '',
        availableFrom: '',
        availableUntil: '',
        exerciseIds: [],
        generationMode: 'FIXED',
        questionCount: '',
    });

    const [previewExerciseId, setPreviewExerciseId] = useState(null);
    const [isSubmitting, setIsSubmitting] = useState(false);
    const openAssignmentModal = async () => {
        if (!classroomCourseId) {
            setAssignmentError('Az osztályterem kurzusa nem tölthető be. Frissítsd az oldalt.');
            return;
        }
        try {
            const res = await lessonApi.getAllLessonsForChallenge(classroomCourseId);
            setLessons(res.data);
            setIsAssignmentModalOpen(true);
        } catch (error) {
            console.error('Hiba a leckék betöltésekor:', safeError(error));
            setAssignmentError('Nem sikerült betölteni az osztályterem leckéit. Próbáld újra.');
        }
    };

    const handleLessonChange = async e => {
        const lessonId = e.target.value;
        setSelectedLessonId(lessonId);
        if (lessonId) {
            try {
                const res = await lessonApi.getLessonExercises(lessonId);
                setAvailableExercises(res.data);
            } catch (error) {
                console.error('Hiba a feladatok betöltésekor:', safeError(error));
            }
        } else {
            setAvailableExercises([]);
        }
    };

    /**
     * Toggles the selection state of a specific exercise within the creation modal.
     *
     * @param {Object} exercise - The exercise data object.
     */
    const toggleExerciseSelection = exercise => {
        const exerciseId = exercise.exerciseId;
        const isSelected = assignmentForm.exerciseIds.includes(exerciseId);

        if (isSelected) {
            setAssignmentForm(prev => ({ ...prev, exerciseIds: prev.exerciseIds.filter(id => id !== exerciseId) }));
            setSelectedExercisesData(prev => prev.filter(ex => ex.id !== exerciseId));
        } else {
            setAssignmentForm(prev => ({ ...prev, exerciseIds: [...prev.exerciseIds, exerciseId] }));
            setSelectedExercisesData(prev => [
                ...prev,
                { id: exerciseId, title: exercise.content?.question || exercise.type },
            ]);
        }
    };

    /**
     * Selects all exercises available in the currently selected lesson.
     */
    const handleSelectAllExercises = () => {
        const newIds = [];
        const newData = [];

        availableExercises.forEach(ex => {
            if (!assignmentForm.exerciseIds.includes(ex.exerciseId)) {
                newIds.push(ex.exerciseId);
                newData.push({ id: ex.exerciseId, title: ex.content?.question || ex.type });
            }
        });

        if (newIds.length > 0) {
            setAssignmentForm(prev => ({ ...prev, exerciseIds: [...prev.exerciseIds, ...newIds] }));
            setSelectedExercisesData(prev => [...prev, ...newData]);
        }
    };

    const removeFromSummary = id => {
        setAssignmentForm(prev => ({ ...prev, exerciseIds: prev.exerciseIds.filter(exId => exId !== id) }));
        setSelectedExercisesData(prev => prev.filter(ex => ex.id !== id));
    };

    const togglePreview = exerciseId => {
        setPreviewExerciseId(prev => (prev === exerciseId ? null : exerciseId));
    };

    /**
     * Constructs the payload and submits the new assignment to the backend API.
     * Formats local dates to UTC to prevent cross-timezone execution blocks.
     */
    const handleAssignmentSubmit = async e => {
        e.preventDefault();
        if (isSubmitting) return;
        setIsSubmitting(true);
        setAssignmentError('');

        try {
            const payload = {
                title: assignmentForm.title,
                description: assignmentForm.description,
                isTest: assignmentMode === 'TEST',
                hasFeedback: assignmentMode === 'TEST' ? assignmentForm.hasFeedback : true,
                allowDictionary: assignmentMode === 'TEST' ? assignmentForm.allowDictionary : true,
                allowLateSubmission: assignmentMode === 'TEST' ? assignmentForm.allowLateSubmission : true,
                randomized: assignmentForm.isRandomized,
                allowRetries:
                    assignmentMode === 'TEST' ? assignmentForm.hasFeedback && assignmentForm.allowRetries : true,
                maxAttempts:
                    assignmentMode === 'TEST' && assignmentForm.maxAttempts
                        ? parseInt(assignmentForm.maxAttempts)
                        : null,
                timeLimitMinutes: assignmentForm.timeLimitMinutes ? parseInt(assignmentForm.timeLimitMinutes) : null,

                availableFrom: formatToUtcForServer(assignmentForm.availableFrom),
                availableUntil: formatToUtcForServer(assignmentForm.availableUntil),
                accommodations: Object.entries(initialTiming).map(([userId, timing]) => ({
                    userId,
                    extraMinutes: timing.unlimited ? 0 : Number(timing.extraMinutes),
                    unlimited: timing.unlimited,
                    availableUntilOverride: formatToUtcForServer(timing.availableUntilOverride),
                })),

                exerciseIds: assignmentForm.exerciseIds,

                generationMode: assignmentForm.generationMode,
                questionCount:
                    assignmentForm.generationMode === 'RANDOM_SUBSET' && assignmentForm.questionCount
                        ? parseInt(assignmentForm.questionCount)
                        : null,
            };

            await assignmentApi.createAssignment(classroomId, payload);
            setIsAssignmentModalOpen(false);
            setInitialTiming({});
            setAssignmentForm({
                title: '',
                description: '',
                hasFeedback: false,
                isTest: false,
                isRandomized: true,
                allowDictionary: true,
                allowLateSubmission: false,
                allowRetries: false,
                maxAttempts: '',
                timeLimitMinutes: '',
                availableFrom: '',
                availableUntil: '',
                exerciseIds: [],
                generationMode: 'FIXED',
                questionCount: '',
            });
            setSelectedExercisesData([]);
            setAssignmentMode('TEST');
            setSelectedLessonId('');
            setAvailableExercises([]);
            onCreated();
        } catch (error) {
            console.error('Hiba a feladat kiosztásakor:', safeError(error));
            setAssignmentError(
                error.response?.data?.message ||
                    (error instanceof RangeError
                        ? error.message
                        : 'Hiba történt a mentés során. A beállításaid megmaradtak; próbáld újra.')
            );
        } finally {
            setIsSubmitting(false);
        }
    };

    return (
        <>
            <Button variant="primary" className="fw-bold px-4 shadow-sm" onClick={openAssignmentModal}>
                + Új Feladat / Teszt Kiírása
            </Button>
            {!isAssignmentModalOpen && <LearningFeedback error={assignmentError} />}
            <Modal
                show={isAssignmentModalOpen}
                aria-labelledby="assignment-builder-title"
                onHide={() => {
                    if (!isSubmitting) setIsAssignmentModalOpen(false);
                }}
                size="xl"
                centered
            >
                <Modal.Header closeButton closeLabel="Ablak bezárása">
                    <Modal.Title as="h2" id="assignment-builder-title" className="h4 fw-bold app-accent-text">
                        Feladat / Tananyag Összeállítása
                    </Modal.Title>
                </Modal.Header>
                <Form onSubmit={handleAssignmentSubmit}>
                    <Modal.Body>
                        <Row>
                            {/* LEFT: BASICS */}
                            <Col lg={4}>
                                <div className="p-3 border rounded mb-3">
                                    <Form.Label className="text-info fw-bold mb-2">Cél:</Form.Label>
                                    <Form.Check
                                        id="assignment-mode-test"
                                        type="radio"
                                        label="Szigorú Teszt"
                                        name="amode"
                                        checked={assignmentMode === 'TEST'}
                                        onChange={() => setAssignmentMode('TEST')}
                                        className="text-danger fw-bold mb-1"
                                    />
                                    <Form.Check
                                        id="assignment-mode-practice"
                                        type="radio"
                                        label="Tananyag / Gyakorló"
                                        name="amode"
                                        checked={assignmentMode === 'PRACTICE'}
                                        onChange={() => setAssignmentMode('PRACTICE')}
                                        className="text-success fw-bold mb-3"
                                    />

                                    <Form.Group controlId="assignment-title" className="mb-3">
                                        <Form.Label className="small fw-bold">Cím</Form.Label>
                                        <Form.Control
                                            type="text"
                                            required
                                            value={assignmentForm.title}
                                            onChange={e =>
                                                setAssignmentForm({ ...assignmentForm, title: e.target.value })
                                            }
                                        />
                                    </Form.Group>
                                    <Form.Group controlId="assignment-description" className="mb-3">
                                        <Form.Label className="small fw-bold">Leírás</Form.Label>
                                        <Form.Control
                                            as="textarea"
                                            rows={2}
                                            value={assignmentForm.description}
                                            onChange={e =>
                                                setAssignmentForm({ ...assignmentForm, description: e.target.value })
                                            }
                                        />
                                    </Form.Group>
                                    <Form.Group controlId="assignment-duration" className="mb-3">
                                        <Form.Label className="small fw-bold">Idő (perc)</Form.Label>
                                        <div className="d-flex gap-2">
                                            <Form.Control
                                                type="number"
                                                min="1"
                                                value={assignmentForm.timeLimitMinutes}
                                                onChange={e => {
                                                    const val = e.target.value.replace(/\D/g, '');
                                                    setAssignmentForm({ ...assignmentForm, timeLimitMinutes: val });
                                                }}
                                            />
                                            <Button
                                                type="button"
                                                variant="outline-secondary"
                                                aria-label="Idő csökkentése 1 perccel"
                                                disabled={
                                                    isSubmitting ||
                                                    !assignmentForm.timeLimitMinutes ||
                                                    Number(assignmentForm.timeLimitMinutes) <= 1
                                                }
                                                onClick={() =>
                                                    setAssignmentForm(previous => ({
                                                        ...previous,
                                                        timeLimitMinutes: String(
                                                            Math.max(1, Number(previous.timeLimitMinutes) - 1)
                                                        ),
                                                    }))
                                                }
                                            >
                                                −
                                            </Button>
                                            <Button
                                                type="button"
                                                variant="outline-secondary"
                                                aria-label="Idő növelése 1 perccel"
                                                disabled={isSubmitting}
                                                onClick={() =>
                                                    setAssignmentForm(previous => ({
                                                        ...previous,
                                                        timeLimitMinutes: String(
                                                            Number(previous.timeLimitMinutes || 0) + 1
                                                        ),
                                                    }))
                                                }
                                            >
                                                +
                                            </Button>
                                        </div>
                                    </Form.Group>

                                    {assignmentMode === 'TEST' && (
                                        <Form.Group controlId="assignment-attempts" className="mb-3">
                                            <Form.Label className="small text-warning fw-bold">
                                                Maximum próbálkozás (Újraírás)
                                            </Form.Label>
                                            <Form.Control
                                                type="number"
                                                min="1"
                                                placeholder="Üresen hagyva korlátlan"
                                                value={assignmentForm.maxAttempts || ''}
                                                onChange={e => {
                                                    const val = e.target.value.replace(/\D/g, '');
                                                    setAssignmentForm({ ...assignmentForm, maxAttempts: val });
                                                }}
                                            />
                                        </Form.Group>
                                    )}

                                    <div className="small border-top pt-2 mt-2 mb-2">
                                        <Form.Label className="text-warning fw-bold mb-2">
                                            Kérdések kiosztása a diákoknak:
                                        </Form.Label>

                                        <Form.Check
                                            type="radio"
                                            id="assignment-generation-fixed"
                                            label="Minden kijelölt feladatot megkapnak"
                                            name="genMode"
                                            checked={assignmentForm.generationMode === 'FIXED'}
                                            onChange={() =>
                                                setAssignmentForm({ ...assignmentForm, generationMode: 'FIXED' })
                                            }
                                            className="mb-2"
                                        />

                                        <Form.Check
                                            type="radio"
                                            id="assignment-generation-random"
                                            label="Véletlenszerű sorsolás a kijelöltekből (Anti-Cheat)"
                                            name="genMode"
                                            checked={assignmentForm.generationMode === 'RANDOM_SUBSET'}
                                            onChange={() =>
                                                setAssignmentForm({
                                                    ...assignmentForm,
                                                    generationMode: 'RANDOM_SUBSET',
                                                })
                                            }
                                            className="mb-2 text-info"
                                        />

                                        {assignmentForm.generationMode === 'RANDOM_SUBSET' && (
                                            <Form.Group
                                                controlId="assignment-question-count"
                                                className="mt-2 ms-3 p-2 bg-secondary bg-opacity-10 rounded border border-info"
                                            >
                                                <Form.Label className="small text-info fw-bold">
                                                    Hány kérdést kapjon 1 diák?
                                                </Form.Label>
                                                <Form.Control
                                                    type="number"
                                                    min="1"
                                                    max={assignmentForm.exerciseIds.length || 1}
                                                    placeholder={`Max: ${assignmentForm.exerciseIds.length} db`}
                                                    value={assignmentForm.questionCount}
                                                    onChange={e => {
                                                        const val = e.target.value.replace(/\D/g, '');
                                                        setAssignmentForm({ ...assignmentForm, questionCount: val });
                                                    }}
                                                />
                                                <div className="small mt-1 opacity-75">
                                                    A rendszer {assignmentForm.exerciseIds.length} db kijelölt kérdésből
                                                    fog véletlenszerűen sorsolni ennyit minden diáknak.
                                                </div>
                                            </Form.Group>
                                        )}
                                    </div>

                                    {assignmentMode === 'TEST' && (
                                        <div className="small border-top pt-2">
                                            <Form.Check
                                                id="assignment-feedback"
                                                type="switch"
                                                label="Azonnali visszajelzés"
                                                className="mb-1"
                                                checked={assignmentForm.hasFeedback}
                                                onChange={e =>
                                                    setAssignmentForm({
                                                        ...assignmentForm,
                                                        hasFeedback: e.target.checked,
                                                        allowRetries: e.target.checked && assignmentForm.allowRetries,
                                                    })
                                                }
                                            />

                                            <Form.Check
                                                id="assignment-dictionary"
                                                type="switch"
                                                label="Megoldási segédletek engedélyezése"
                                                className="mb-1"
                                                aria-describedby="assignment-aids-help"
                                                checked={assignmentForm.allowDictionary}
                                                onChange={e =>
                                                    setAssignmentForm({
                                                        ...assignmentForm,
                                                        allowDictionary: e.target.checked,
                                                    })
                                                }
                                            />
                                            <p id="assignment-aids-help" className="text-secondary small mt-1">
                                                A szótárra, a tippekre és a hangos feladatok szöveges alternatívájára
                                                vonatkozik.
                                            </p>

                                            <Form.Check
                                                id="assignment-randomized"
                                                type="switch"
                                                label="Kevert sorrend"
                                                className="mb-1"
                                                checked={assignmentForm.isRandomized}
                                                onChange={e =>
                                                    setAssignmentForm({
                                                        ...assignmentForm,
                                                        isRandomized: e.target.checked,
                                                    })
                                                }
                                            />

                                            <Form.Check
                                                id="assignment-retries"
                                                type="switch"
                                                label="Második esély a hibás válaszoknál"
                                                checked={assignmentForm.hasFeedback && assignmentForm.allowRetries}
                                                disabled={!assignmentForm.hasFeedback}
                                                aria-describedby="assignment-retries-help"
                                                onChange={e =>
                                                    setAssignmentForm({
                                                        ...assignmentForm,
                                                        allowRetries: e.target.checked,
                                                    })
                                                }
                                            />
                                            <p id="assignment-retries-help" className="text-secondary small mt-1">
                                                Második esély csak azonnali visszajelzéssel használható. A beadás előtti
                                                áttekintőben csak azonnali visszajelzés nélkül javíthatók a válaszok.
                                            </p>

                                            {assignmentForm.timeLimitMinutes > 0 && (
                                                <Form.Check
                                                    id="assignment-late"
                                                    type="switch"
                                                    label="Késedelmes beadás engedélyezése"
                                                    className="mt-2"
                                                    checked={assignmentForm.allowLateSubmission}
                                                    onChange={e =>
                                                        setAssignmentForm({
                                                            ...assignmentForm,
                                                            allowLateSubmission: e.target.checked,
                                                        })
                                                    }
                                                />
                                            )}
                                        </div>
                                    )}
                                </div>
                            </Col>

                            {/* MIDDLE: SELECTION */}
                            <Col lg={4} className="border-start">
                                <Form.Label htmlFor="assignment-source-lesson" className="fw-bold text-info">
                                    Válogatás Forrásból
                                </Form.Label>
                                <Form.Select
                                    id="assignment-source-lesson"
                                    className="mb-3"
                                    value={selectedLessonId}
                                    onChange={handleLessonChange}
                                >
                                    <option value="">-- Válassz leckét --</option>
                                    {lessons.map(l => (
                                        <option key={l.lessonId} value={l.lessonId}>
                                            [{l.orderIndex ? `${l.orderIndex}. lecke` : ''}] {l.title}
                                        </option>
                                    ))}
                                </Form.Select>
                                {availableExercises.length > 0 && (
                                    <>
                                        <Button
                                            variant="outline-info"
                                            size="sm"
                                            className="w-100 mb-2"
                                            onClick={handleSelectAllExercises}
                                        >
                                            Összes kijelölése (ebből a leckéből)
                                        </Button>
                                        <div
                                            style={{ maxHeight: '350px', overflowY: 'auto' }}
                                            className="pe-2 custom-scrollbar"
                                        >
                                            {availableExercises.map(ex => (
                                                <div key={ex.exerciseId} className="border-bottom py-2">
                                                    <div className="d-flex justify-content-between align-items-center">
                                                        <Form.Check
                                                            id={`ex-${ex.exerciseId}`}
                                                            label={
                                                                <span className="small d-flex align-items-center gap-2">
                                                                    {ex.difficulty === 'EASY' && (
                                                                        <span
                                                                            className="badge bg-success"
                                                                            style={{ fontSize: '0.65rem' }}
                                                                        >
                                                                            EASY
                                                                        </span>
                                                                    )}
                                                                    {ex.difficulty === 'MEDIUM' && (
                                                                        <span
                                                                            className="badge bg-warning text-dark"
                                                                            style={{ fontSize: '0.65rem' }}
                                                                        >
                                                                            MEDIUM
                                                                        </span>
                                                                    )}
                                                                    {ex.difficulty === 'HARD' && (
                                                                        <span
                                                                            className="badge bg-danger"
                                                                            style={{ fontSize: '0.65rem' }}
                                                                        >
                                                                            HARD
                                                                        </span>
                                                                    )}
                                                                    <span>{ex.content?.question || ex.type}</span>
                                                                </span>
                                                            }
                                                            checked={assignmentForm.exerciseIds.includes(ex.exerciseId)}
                                                            onChange={() => toggleExerciseSelection(ex)}
                                                        />
                                                        <Button
                                                            variant="link"
                                                            size="sm"
                                                            className="text-info p-0"
                                                            aria-label={`Feladat előnézete: ${ex.content?.question || ex.type}`}
                                                            aria-expanded={previewExerciseId === ex.exerciseId}
                                                            onClick={() => togglePreview(ex.exerciseId)}
                                                        >
                                                            <UiIcon name="eye" />
                                                        </Button>
                                                    </div>
                                                    {previewExerciseId === ex.exerciseId && (
                                                        <div className="mt-1 p-2 bg-secondary bg-opacity-10 rounded border border-info small">
                                                            <strong>Típus:</strong> {exerciseTypeLabel(ex.type)}
                                                            <br />
                                                            {ex.type === 'WORD_MATCHING' && (
                                                                <WordMatchingPreview board={ex.content?.matching} />
                                                            )}
                                                            {ex.content?.options && (
                                                                <div>
                                                                    <strong>Opciók:</strong>{' '}
                                                                    {ex.content.options.join(', ')}
                                                                </div>
                                                            )}
                                                        </div>
                                                    )}
                                                </div>
                                            ))}
                                        </div>
                                    </>
                                )}
                            </Col>

                            {/* RIGHT: SUMMARY */}
                            <Col lg={4} className="border-start">
                                <h3 className="h6 fw-bold text-success mb-3">
                                    Kiválasztott tartalom ({selectedExercisesData.length} db)
                                </h3>
                                <div
                                    style={{ maxHeight: '450px', overflowY: 'auto' }}
                                    className="pe-2 custom-scrollbar"
                                >
                                    {selectedExercisesData.length === 0 ? (
                                        <p className="small opacity-75">Még nem választottál feladatot.</p>
                                    ) : (
                                        <ListGroup variant="flush">
                                            {selectedExercisesData.map((ex, index) => (
                                                <ListGroup.Item
                                                    key={ex.id}
                                                    className="d-flex justify-content-between align-items-center p-2 bg-transparent"
                                                >
                                                    <div className="small flex-grow-1 pe-2">
                                                        {index + 1}. {ex.title}
                                                    </div>
                                                    <Button
                                                        variant="outline-danger"
                                                        size="sm"
                                                        className="border-0"
                                                        aria-label={`Feladat eltávolítása: ${ex.title}`}
                                                        onClick={() => removeFromSummary(ex.id)}
                                                    >
                                                        <span aria-hidden="true">✕</span>
                                                    </Button>
                                                </ListGroup.Item>
                                            ))}
                                        </ListGroup>
                                    )}
                                </div>
                            </Col>
                        </Row>

                        <Row className="mt-4 border-top pt-3 small">
                            <Col md={6}>
                                <Form.Group controlId="assignment-available-from">
                                    <Form.Label className="fw-bold opacity-75">Elérhető:</Form.Label>
                                    <Form.Control
                                        type="datetime-local"
                                        value={assignmentForm.availableFrom}
                                        onChange={e =>
                                            setAssignmentForm({ ...assignmentForm, availableFrom: e.target.value })
                                        }
                                    />
                                </Form.Group>
                            </Col>
                            <Col md={6}>
                                <Form.Group controlId="assignment-available-until">
                                    <Form.Label className="fw-bold opacity-75">Határidő:</Form.Label>
                                    <Form.Control
                                        type="datetime-local"
                                        value={assignmentForm.availableUntil}
                                        onChange={e =>
                                            setAssignmentForm({ ...assignmentForm, availableUntil: e.target.value })
                                        }
                                    />
                                </Form.Group>
                            </Col>
                        </Row>
                        <AssignmentInitialTiming
                            students={acceptedMembers}
                            value={initialTiming}
                            onChange={setInitialTiming}
                            timeLimitMinutes={assignmentForm.timeLimitMinutes}
                            saving={isSubmitting}
                        />
                        <LearningFeedback error={assignmentError} />
                    </Modal.Body>
                    <Modal.Footer>
                        <Button
                            variant="outline-secondary"
                            disabled={isSubmitting}
                            onClick={() => setIsAssignmentModalOpen(false)}
                        >
                            Mégse
                        </Button>
                        <Button
                            variant="primary"
                            type="submit"
                            className="fw-bold px-4"
                            disabled={assignmentForm.exerciseIds.length === 0 || isSubmitting}
                        >
                            {isSubmitting ? (
                                <>
                                    <Spinner size="sm" animation="border" className="me-2" /> Mentés...
                                </>
                            ) : assignmentMode === 'TEST' ? (
                                'Dolgozat Kiosztása'
                            ) : (
                                'Tananyag Publikálása'
                            )}
                        </Button>
                    </Modal.Footer>
                </Form>
            </Modal>
        </>
    );
}
