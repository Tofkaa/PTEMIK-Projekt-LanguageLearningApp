import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { Alert, Button, Card, Form } from 'react-bootstrap';
import LanguageText from '../LanguageText';
import ExerciseAudio from '../ExerciseAudio';
import ExerciseImage from '../ExerciseImage';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import WordMatchingPreview from '../exercises/WordMatchingPreview';
import AdminContentFeedback from './AdminContentFeedback';
import CurriculumDraftEditor from './CurriculumDraftEditor';
import { curriculumDocument, newCurriculumItem } from './curriculumDraft';
import { describeCurriculumError, validateCurriculumFields } from './curriculumFeedback';
import { downloadAdminJson, readJsonFile, validateJsonFile } from './adminContentFiles';
import { adminApi } from '../../services/adminApi';

export default function CurriculumImporter({ onImported, mode = 'file', scope }) {
    const { level, languageCode } = scope;
    const visual = mode === 'visual';
    const [limits, setLimits] = useState(null);
    const [limitsFailed, setLimitsFailed] = useState(false);
    const [limitsAttempt, setLimitsAttempt] = useState(0);
    const [draft, setDraft] = useState(() => [newCurriculumItem(level)]);
    const [firstOrder, setFirstOrder] = useState('');
    const [file, setFile] = useState(null);
    const [preview, setPreview] = useState(null);
    const [savedDocument, setSavedDocument] = useState(null);
    const [busy, setBusy] = useState(false);
    const [problem, setProblem] = useState(null);
    const [success, setSuccess] = useState('');
    const input = useRef(null);
    const formRef = useRef(null);
    const formId = useId();
    const previewButton = useRef(null);
    const dismiss = useCallback(() => {
        setProblem(null);
        setSuccess('');
    }, []);
    const clearPreview = () => {
        setPreview(null);
        setSavedDocument(null);
        dismiss();
    };
    const target = () => ({
        level,
        courseId: scope.courseId,
        topicId: scope.topicId || null,
        lessonId: scope.lessonId || null,
    });
    const failed = err => {
        setSuccess('');
        const message = err.response?.data?.message || err.message || 'A művelet nem sikerült. Próbáld újra.';
        setProblem(describeCurriculumError(message, formRef.current));
    };
    useEffect(() => {
        if (!visual) return;
        let active = true;
        adminApi.getCurriculumImportLimits().then(
            ({ data }) => {
                if (active) setLimits(data);
            },
            () => {
                if (active) setLimitsFailed(true);
            }
        );
        return () => {
            active = false;
        };
    }, [visual, limitsAttempt]);
    useEffect(() => {
        const field = problem?.target;
        if (busy || !field?.isConnected) return;
        for (let parent = field.parentElement; parent; parent = parent.parentElement) {
            if (parent.tagName === 'DETAILS') parent.open = true;
        }
        if (field.willValidate) field.setAttribute('aria-invalid', 'true');
        field.focus();
        return () => field.removeAttribute('aria-invalid');
    }, [busy, problem]);
    const selectFile = event => {
        clearPreview();
        const next = event.target.files?.[0];
        try {
            if (next) validateJsonFile(next);
            setFile(next || null);
        } catch (err) {
            event.target.value = '';
            setFile(null);
            failed(err);
        }
    };
    const check = async () => {
        if (busy || (visual ? !limits : !file)) return;
        clearPreview();
        if (visual) {
            const invalid = validateCurriculumFields(formRef.current);
            if (invalid) {
                setProblem(invalid);
                return;
            }
        }
        setBusy(true);
        try {
            const document = visual
                ? curriculumDocument(level, draft, languageCode, firstOrder)
                : await readJsonFile(file);
            if (visual && new Blob([JSON.stringify(document)]).size > limits.documentBytes) {
                const maxBytes = limits.documentBytes.toLocaleString('hu-HU');
                throw new Error(
                    `A csomag meghaladja a ${maxBytes} bájtos méretkorlátot. Rövidítsd a szövegeket, vagy oszd fel a csomagot.`
                );
            }
            const request = { ...target(), document };
            const { data } = await adminApi.previewImport(request);
            setPreview({ request, data });
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const save = async () => {
        if (busy || !preview) return;
        setBusy(true);
        dismiss();
        try {
            await adminApi.commitImport({ request: preview.request, previewToken: preview.data.previewToken });
            if (visual) setSavedDocument(preview.request.document);
            setSuccess('Tananyag sikeresen importálva!');
            setPreview(null);
            setFile(null);
            if (input.current) input.current.value = '';
            window.dispatchEvent(new Event('adminActionOccurred'));
            window.dispatchEvent(new Event('course-catalog-updated'));
            onImported();
            previewButton.current?.focus();
        } catch (err) {
            failed(err);
            setPreview(null);
            previewButton.current?.focus();
        } finally {
            setBusy(false);
        }
    };
    const download = async (audio = false) => {
        if (busy) return;
        setBusy(true);
        dismiss();
        try {
            const { data } = await adminApi.importTemplate(target());
            if (audio) {
                const addAudio = item => {
                    if (item.type) {
                        item.audioUrl = 'https://res.cloudinary.com/SAJAT_FIOK/video/upload/HANGFAJL.mp3';
                        Object.assign(item.content, {
                            question: 'Hallgasd meg a hangot, és írd le a hallott mondatot!',
                            audioLang: item.content.answerLang,
                            audioTranscript: 'A hang pontos célnyelvi leirata – írd át',
                            audioAlternative: 'Egyenértékű kérdés, amely nem árulja el a választ – írd át',
                            audioAlternativeLang: 'hu',
                        });
                    }
                    (item.lessons || item.exercises || []).forEach(addAudio);
                };
                data.items.forEach(addAudio);
            }
            downloadAdminJson(data, audio ? 'hangos-tananyag-v1.json' : 'tananyag-v1.json');
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const exportDraft = () => {
        try {
            downloadAdminJson(preview?.request.document || savedDocument, 'tananyag-v1.json');
            setProblem(null);
            setSuccess('Elkészült a tananyag JSON-fájlja.');
        } catch (err) {
            failed(err);
        }
    };
    return (
        <Card className="bg-dark border-secondary mb-4">
            <Card.Body>
                <h3 className="h5">{visual ? 'Kitöltés űrlapon' : 'Tananyag importálása'}</h3>
                <AdminContentFeedback error={problem?.message} success={success} onDismiss={dismiss} />
                <p>Az ellenőrzött csomag új elemeket ad a kiválasztott célhoz.</p>
                {visual && limits && (
                    <Form
                        id={formId}
                        ref={formRef}
                        noValidate
                        onSubmit={event => {
                            event.preventDefault();
                            check();
                        }}
                    >
                        <fieldset disabled={busy} className="mb-3">
                            <CurriculumDraftEditor
                                level={level}
                                language={languageCode}
                                items={draft}
                                limits={limits}
                                firstOrder={firstOrder}
                                onFirstOrderChange={next => {
                                    setFirstOrder(next);
                                    clearPreview();
                                }}
                                onItemsChange={next => {
                                    setDraft(next);
                                    clearPreview();
                                }}
                            />
                        </fieldset>
                    </Form>
                )}
                {visual && limitsFailed && (
                    <Alert variant="danger">
                        A szerkesztő korlátait nem sikerült betölteni.{' '}
                        <Button
                            variant="outline-danger"
                            onClick={() => {
                                setLimitsFailed(false);
                                setLimitsAttempt(attempt => attempt + 1);
                            }}
                        >
                            Újrapróbálás
                        </Button>
                    </Alert>
                )}
                {visual && !limits && !limitsFailed && (
                    <p role="status">A szerkesztő korlátainak betöltése…</p>
                )}
                {!visual && (
                    <>
                        <Button variant="outline-info" disabled={busy} onClick={() => download()} className="mb-3">
                            Verziózott JSON-minta letöltése
                        </Button>
                        <Button
                            variant="outline-info"
                            disabled={busy}
                            onClick={() => download(true)}
                            className="mb-3 ms-2"
                        >
                            Hangos JSON-minta letöltése
                        </Button>
                        <p className="small">
                            Hangos feladathoz saját, a Cloudinary felületén feltöltött hangfájl HTTPS-címét add meg
                            (MP3, WAV, OGG vagy M4A). A szöveges alternatíva önálló kérdés legyen. A dolgozatban a tanár
                            engedélyezheti a segédletek között. A leirat csak ellenőrzés után látható a tanulónak.
                        </p>
                        <Form.Group controlId="json-upload-input" className="mb-3">
                            <Form.Label>Tananyag JSON-fájlja</Form.Label>
                            <Form.Control
                                ref={input}
                                type="file"
                                accept=".json,application/json"
                                disabled={busy}
                                onChange={selectFile}
                                aria-describedby="curriculum-import-help"
                            />
                            <Form.Text id="curriculum-import-help">
                                1-es verziójú JSON vagy korábbi listaformátum, legfeljebb 2 MB. A mintában szereplő
                                szövegeket és megoldásokat írd át valódi tananyagra. Minden szöveg nyelvjelölése legyen
                                pontos.
                            </Form.Text>
                        </Form.Group>
                    </>
                )}
                <div className="admin-editor-actions">
                    <Button
                        ref={previewButton}
                        type={visual ? 'submit' : 'button'}
                        form={visual ? formId : undefined}
                        onClick={visual ? undefined : check}
                        aria-disabled={(visual ? !limits : !file) || busy}
                        aria-busy={busy}
                    >
                        {visual ? 'Tananyag ellenőrzése és előnézet' : 'Import ellenőrzése és előnézet'}
                    </Button>
                    {savedDocument && (
                        <Button variant="outline-info" onClick={exportDraft} disabled={busy}>
                            JSON letöltése
                        </Button>
                    )}
                </div>
                {preview && (
                    <section aria-label="Import előnézete" className="mt-3" role="region">
                        <h4 className="h6">
                            Cél: {scope.path.join(' › ')} ({preview.data.languageCode})
                        </h4>
                        {preview.data.legacy && (
                            <Alert variant="info">
                                Korábbi listaformátum. Az új tananyagokhoz a verziózott mintát használd. A tartalmat
                                változatlan szöveggel ellenőrizzük.
                            </Alert>
                        )}
                        <p>
                            {preview.data.topics} témakör, {preview.data.lessons} lecke, {preview.data.exercises}{' feladat kerül hozzáadásra.'}
                        </p>
                        <ul>
                            {preview.data.titles.map((title, index) => (
                                <li key={index}>
                                    {preview.request.level === 'EXERCISE' ? exerciseTypeLabel(title) : title}
                                </li>
                            ))}
                        </ul>
                        {(preview.data.sampleExercises || []).length > 0 && (
                            <details className="mb-3">
                                <summary>Feladatminták megtekintése (az első legfeljebb 5 feladat)</summary>
                                {preview.data.sampleExercises.map((exercise, index) => (
                                    <article key={index} className="border rounded p-3 my-2">
                                        <h5 className="h6">
                                            {index + 1}. {exerciseTypeLabel(exercise.type)}
                                        </h5>
                                        <p>
                                            <LanguageText
                                                text={exercise.content.question}
                                                lang={exercise.content.questionLang}
                                                parts={exercise.content.questionParts}
                                            />
                                        </p>
                                        <ExerciseAudio
                                            exercise={exercise}
                                            transcript={exercise.content.audioTranscript}
                                        />
                                        <ExerciseImage exercise={exercise} />
                                        {exercise.type === 'IMAGE_SELECT' && (
                                            <div className="admin-editor-fields admin-editor-preview-images mb-3">
                                                {exercise.content.imageOptions?.map(image => (
                                                    <div key={image.id}>
                                                        <span>{image.id}. kép</span>
                                                        <ExerciseImage
                                                            exercise={{
                                                                imageUrl: image.url,
                                                                content: { imageAlt: image.alt },
                                                            }}
                                                        />
                                                    </div>
                                                ))}
                                            </div>
                                        )}
                                        {Array.isArray(exercise.content.options) && (
                                            <ul lang={exercise.content.answerLang}>
                                                {exercise.content.options.map((option, i) => (
                                                    <li key={i}>{option}</li>
                                                ))}
                                            </ul>
                                        )}
                                        {exercise.type === 'WORD_MATCHING' ? (
                                            <WordMatchingPreview
                                                pairs={exercise.correctAnswer?.pairs}
                                                wordLang={preview.data.languageCode}
                                            />
                                        ) : (
                                            <p>
                                                {'Mintamegoldás: '}
                                                <span lang={exercise.content.answerLang}>
                                                    {exercise.correctAnswer?.answer}
                                                </span>
                                            </p>
                                        )}
                                        {exercise.content.hint && (
                                            <p>
                                                {'Tipp: '}
                                                <LanguageText
                                                    text={exercise.content.hint}
                                                    lang="hu"
                                                    parts={exercise.content.hintParts}
                                                />
                                            </p>
                                        )}
                                    </article>
                                ))}
                            </details>
                        )}
                        <p>
                            Az előnézet 15 percig érvényes. Az importcél vagy a tartalom módosítása új ellenőrzést
                            igényel.
                        </p>
                        <div className="admin-editor-actions">
                            <Button onClick={save} disabled={busy} aria-busy={busy}>
                                Ellenőrzött tananyag importálása
                            </Button>
                            {visual && (
                                <Button variant="outline-info" onClick={exportDraft} disabled={busy}>
                                    JSON letöltése
                                </Button>
                            )}
                        </div>
                    </section>
                )}
            </Card.Body>
        </Card>
    );
}
