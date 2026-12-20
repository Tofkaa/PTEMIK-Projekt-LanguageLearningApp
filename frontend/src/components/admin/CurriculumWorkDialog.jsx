import { useCallback, useEffect, useState } from 'react';
import { Button, Form, Modal } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import AdminContentFeedback from './AdminContentFeedback';
import CurriculumImporter from './CurriculumImporter';
import EditorField from './EditorField';
import ExerciseEditor from './ExerciseEditor';
import { curriculumDocument } from './curriculumDraft';
import { downloadAdminJson } from './adminContentFiles';

const levelLabels = {
    FULL_TOPIC: {
        create: 'Új témakör ebbe a kurzusba',
        edit: 'Témakör szerkesztése',
        name: 'topicName',
        field: 'Témakör neve',
    },
    LESSON: { create: 'Új lecke ebbe a témakörbe', edit: 'Lecke szerkesztése', name: 'title', field: 'Lecke neve' },
    EXERCISE: { create: 'Új feladat ebbe a leckébe', edit: 'Feladat szerkesztése' },
};

function ExistingEditor({ scope, onSaved }) {
    const { level, id } = scope;
    const [draft, setDraft] = useState(null);
    const [loaded, setLoaded] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [success, setSuccess] = useState('');
    const dismiss = useCallback(() => {
        setError('');
        setSuccess('');
    }, []);
    const [revision, setRevision] = useState(0);
    const [loadFailed, setLoadFailed] = useState(false);

    useEffect(() => {
        let active = true;
        adminApi
            .getCurriculumEditor(level, id)
            .then(({ data }) => {
                if (active) {
                    setLoaded(data);
                    setDraft(data.document.items[0]);
                }
            })
            .catch(err => {
                if (active) {
                    setLoadFailed(true);
                    setError(err.response?.data?.message || 'A tananyag betöltése sikertelen.');
                }
            });
        return () => {
            active = false;
        };
    }, [level, id, revision]);

    const fields = levelLabels[level];
    const field = (name, value) => {
        dismiss();
        setDraft(previous => ({ ...previous, [name]: value }));
    };
    const document = () =>
        level === 'EXERCISE'
            ? curriculumDocument(level, [draft], loaded.languageCode)
            : {
                  ...loaded.document,
                  items: [
                      {
                          ...draft,
                          ...(level === 'LESSON' && { orderIndex: draft.orderIndex === '' ? null : draft.orderIndex }),
                      },
                  ],
              };
    const execute = async event => {
        event.preventDefault();
        if (busy || !draft) return;
        dismiss();
        try {
            if (event.nativeEvent.submitter?.value === 'export') {
                setBusy(true);
                const payload = document();
                await adminApi.previewImport({
                    level,
                    courseId: scope.courseId,
                    topicId: scope.topicId || null,
                    lessonId: scope.lessonId || null,
                    document: payload,
                });
                downloadAdminJson(payload, 'tananyag-v1.json');
                setSuccess('Elkészült az importálható JSON.');
                return;
            }
            setBusy(true);
            const original = loaded.document.items[0];
            const difficultyOnly =
                level === 'EXERCISE' &&
                draft.content === original.content &&
                draft.correctAnswer === original.correctAnswer &&
                draft.type === original.type &&
                draft.imageUrl === original.imageUrl &&
                draft.audioUrl === original.audioUrl;
            const item = difficultyOnly ? draft : document().items[0];
            await adminApi.saveCurriculumEditor(level, id, {
                version: loaded.version,
                item,
                ...(event.nativeEvent.submitter?.value === 'replace' && { replace: true }),
            });
            onSaved();
        } catch (err) {
            setError(err.response?.data?.message || err.message || 'A művelet nem sikerült.');
        } finally {
            setBusy(false);
        }
    };

    return (
        <>
            <AdminContentFeedback error={error} success={success} onDismiss={dismiss} />
            {!draft &&
                (loadFailed ? (
                    <Button
                        onClick={() => {
                            setLoadFailed(false);
                            dismiss();
                            setRevision(value => value + 1);
                        }}
                    >
                        Betöltés újrapróbálása
                    </Button>
                ) : (
                    <p role="status">Tananyag betöltése…</p>
                ))}
            {draft && (
                <Form onSubmit={execute}>
                    <fieldset disabled={busy} className="admin-editor-block">
                        <legend>{fields.edit}</legend>
                        {level === 'EXERCISE' ? (
                            <>
                                {loaded.referenced && (
                                    <p className="small">
                                        Ezt a feladatot már használja egy kiosztás vagy próba. A nehézség közvetlenül
                                        menthető. A tartalmi változtatáshoz válaszd az új verzió mentését.
                                    </p>
                                )}
                                <ExerciseEditor
                                    value={draft}
                                    language={loaded.languageCode}
                                    onChange={value => {
                                        dismiss();
                                        setDraft(value);
                                    }}
                                />
                            </>
                        ) : (
                            <div className="admin-editor-fields">
                                <EditorField
                                    label={fields.field}
                                    value={draft[fields.name]}
                                    required
                                    maxLength={255}
                                    onChange={value => field(fields.name, value)}
                                />
                                <EditorField
                                    label="Leírás"
                                    value={draft.description}
                                    wide
                                    multiline
                                    maxLength={10000}
                                    onChange={value => field('description', value)}
                                />
                                {level === 'LESSON' && (
                                    <EditorField
                                        label="Sorszám a témakörben"
                                        type="number"
                                        min={0}
                                        max={2147483647}
                                        step={1}
                                        value={draft.orderIndex}
                                        onChange={value => field('orderIndex', value === '' ? null : Number(value))}
                                    />
                                )}
                            </div>
                        )}
                    </fieldset>
                    <p className="small text-body-secondary">
                        A JSON hordozható másolat, amely új tartalomként importálható.
                    </p>
                    <div className="admin-editor-actions">
                        <Button type="submit" value="save" disabled={busy}>
                            Módosítások mentése
                        </Button>
                        {loaded.referenced && (
                            <Button type="submit" value="replace" disabled={busy} variant="outline-warning">
                                Új verzió mentése
                            </Button>
                        )}
                        <Button type="submit" value="export" disabled={busy} variant="outline-info">
                            JSON letöltése
                        </Button>
                    </div>
                </Form>
            )}
        </>
    );
}

export default function CurriculumWorkDialog({ scope, onClose, onSaved, onImported }) {
    const [mode, setMode] = useState('visual');
    if (!scope) return null;
    const labels = levelLabels[scope.level];
    return (
        <Modal show onHide={onClose} size="xl" aria-labelledby="cms-work-title">
            <Modal.Header closeButton closeLabel="Szerkesztő bezárása">
                <Modal.Title id="cms-work-title">{scope.id ? labels.edit : labels.create}</Modal.Title>
            </Modal.Header>
            <Modal.Body>
                <p>
                    Cél: <strong>{scope.path.join(' › ')}</strong>
                </p>
                {scope.id ? (
                    <ExistingEditor scope={scope} onSaved={onSaved} />
                ) : (
                    <>
                        <div className="admin-editor-actions mb-3" aria-label="Tananyag bevitele" role="group">
                            <Button
                                variant={mode === 'visual' ? 'info' : 'outline-info'}
                                aria-pressed={mode === 'visual'}
                                onClick={() => setMode('visual')}
                            >
                                Vizuális szerkesztő
                            </Button>
                            <Button
                                variant={mode === 'file' ? 'info' : 'outline-info'}
                                aria-pressed={mode === 'file'}
                                onClick={() => setMode('file')}
                            >
                                JSON importálása
                            </Button>
                        </div>
                        <section hidden={mode !== 'visual'}>
                            <CurriculumImporter scope={scope} mode="visual" onImported={onImported} />
                        </section>
                        <section hidden={mode !== 'file'}>
                            <CurriculumImporter scope={scope} onImported={onImported} />
                        </section>
                    </>
                )}
            </Modal.Body>
        </Modal>
    );
}
