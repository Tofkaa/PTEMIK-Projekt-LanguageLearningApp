import { courseSearchValues } from '../../utils/listSearchValues';
import { useCallback, useState } from 'react';
import { Alert, Badge, Button, Form, Modal, Row, Col } from 'react-bootstrap';
import useCursorList from '../../hooks/useCursorList';
import { courseApi } from '../../services/courseApi';
import { adminApi } from '../../services/adminApi';
import { COURSE_STATUS_NAMES } from '../../utils/courseStatus';
import { safeImageUrl } from '../../utils/contentUrl';
import ListNavigation from '../ListNavigation';
import AdminContentFeedback from './AdminContentFeedback';
import CoursePackageImport from './CoursePackageImport';
import CourseLanguageFilter from '../CourseLanguageFilter';
import CurriculumManager from './CurriculumManager';
import { downloadAdminJson } from './adminContentFiles';

const empty = {
    version: 0,
    title: '',
    description: '',
    languageCode: '',
    languageName: '',
    flagUrl: '',
    dictionaryEnabled: false,
    dictionaryLanguageCode: '',
    dictionaryProbeWord: '',
};
const fields = Object.keys(empty);
const formOf = course => Object.fromEntries(fields.map(field => [field, course[field] ?? empty[field]]));

/** Course catalog, lifecycle and entry point to the selected curriculum. */
export default function CourseManager() {
    const [query, setQuery] = useState('');
    const [state, setState] = useState('ALL');
    const [language, setLanguage] = useState('');
    const list = useCursorList(courseApi.adminList, { q: query, state, language: language || undefined }, '', courseSearchValues);
    const [editor, setEditor] = useState(null);
    const [original, setOriginal] = useState(null);
    const [action, setAction] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [notice, setNotice] = useState('');
    const [probe, setProbe] = useState(null);
    const [selectedCourse, setSelectedCourse] = useState(null);
    const [showImport, setShowImport] = useState(false);
    const dismiss = useCallback(() => {
        setError('');
        setNotice('');
    }, []);

    const changed = () => {
        list.reload();
        window.dispatchEvent(new Event('course-catalog-updated'));
        window.dispatchEvent(new Event('adminActionOccurred'));
    };
    const failed = err =>
        setError(err.response?.data?.message || 'A művelet nem sikerült. A beállításaid megmaradtak; próbáld újra.');
    const edit = async row => {
        setError('');
        setNotice('');
        setProbe(null);
        if (!row) {
            setOriginal(null);
            setEditor({ ...empty });
            return;
        }
        setBusy(true);
        try {
            const { data } = await courseApi.get(row.courseId);
            setOriginal(data);
            setEditor(formOf(data));
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const field = (key, value) => {
        setEditor(previous => ({ ...previous, [key]: value }));
        setProbe(null);
    };
    const dirty = !!original && JSON.stringify(editor) !== JSON.stringify(formOf(original));
    const save = async event => {
        event.preventDefault();
        if (busy) return;
        setError('');
        if (editor.flagUrl && !safeImageUrl(editor.flagUrl)) {
            setError(
                'Ez a képforrás nem támogatott. Használj az alkalmazásban elérhető helyi vagy támogatott HTTPS-képet.'
            );
            return;
        }
        setBusy(true);
        try {
            const { data } = original
                ? await courseApi.update(original.courseId, editor)
                : await courseApi.create(editor);
            if (!original || selectedCourse?.courseId === data.courseId) setSelectedCourse(data);
            if (original) {
                setOriginal(data);
                setEditor(formOf(data));
                setProbe(null);
            } else {
                setEditor(null);
            }
            setNotice(original ? 'A kurzus beállításait mentettük.' : 'A kurzus piszkozatként létrejött.');
            changed();
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const tryDictionary = async () => {
        if (busy || !original || dirty) return;
        setBusy(true);
        setError('');
        setProbe(null);
        try {
            const { data } = await courseApi.probe(original.courseId, original.version);
            setProbe(data);
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const perform = async () => {
        if (busy || !action) return;
        setBusy(true);
        setError('');
        try {
            const { data } =
                action.target === 'DEFAULT'
                    ? await courseApi.makeDefault(action.course.courseId, action.course.version)
                    : await courseApi.status(action.course.courseId, action.course.version, action.target);
            if (selectedCourse?.courseId === data.courseId) setSelectedCourse(data);
            setAction(null);
            setNotice('A kurzus állapotát frissítettük.');
            changed();
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const ask = (course, target) => {
        setError('');
        setNotice('');
        setAction({ course, target });
    };
    const exportPackage = async (course, draft) => {
        if (busy) return;
        setBusy(true);
        dismiss();
        try {
            const { data } = course
                ? await adminApi.exportCoursePackage(course.courseId)
                : { data: { schemaVersion: 1, level: 'COURSE', topics: [] } };
            const file = draft ? { ...data, course: { ...draft, version: 0 } } : data;
            const { data: preview } = await adminApi.previewCoursePackage(file);
            downloadAdminJson(file, 'kurzus-v1.json');
            setNotice(`${preview.title}: elkészült az importálható JSON.`);
        } catch (err) {
            failed(err);
        } finally {
            setBusy(false);
        }
    };
    const imported = course => {
        setSelectedCourse(course);
        setShowImport(false);
        setNotice('A kurzuscsomag piszkozatként létrejött.');
        changed();
    };
    return (
        <>
            <AdminContentFeedback
                success={editor || action ? '' : notice}
                error={editor || action ? '' : error}
                onDismiss={dismiss}
            />
            {selectedCourse ? (
                <div className="admin-editor-actions mb-3">
                    <Button
                        variant="outline-secondary"
                        size="sm"
                        disabled={busy}
                        onClick={() => {
                            setSelectedCourse(null);
                            dismiss();
                        }}
                    >
                        Vissza a kurzusokhoz
                    </Button>
                </div>
            ) : (
                <>
                    <div className="admin-editor-actions mb-3">
                        <h3 className="h5 mb-0 me-auto">Kurzusok</h3>
                        <Button onClick={() => edit(null)} disabled={busy}>
                            Új kurzus
                        </Button>
                        <Button
                            variant="outline-info"
                            aria-expanded={showImport}
                            aria-controls="course-package-panel"
                            onClick={() => setShowImport(value => !value)}
                        >
                            Új kurzus JSON-ból
                        </Button>
                    </div>
                    <div id="course-package-panel" hidden={!showImport}>
                        <CoursePackageImport onImported={imported} />
                    </div>
                    <Row className="mb-3 g-2">
                        <Col md={6}>
                            <Form.Control
                                type="search"
                                aria-label="Kurzusok keresése"
                                placeholder="Név vagy teljes UUID…"
                                value={query}
                                onChange={event => setQuery(event.target.value)}
                            />
                        </Col>
                        <Col md={3}>
                            <Form.Select
                                aria-label="Kurzusállapot szűrése"
                                value={state}
                                onChange={event => setState(event.target.value)}
                            >
                                <option value="ALL">Minden állapot</option>
                                {Object.entries(COURSE_STATUS_NAMES).map(([code, name]) => (
                                    <option key={code} value={code}>
                                        {name}
                                    </option>
                                ))}
                            </Form.Select>
                        </Col>
                        <Col md={3}>
                            <CourseLanguageFilter value={language} onChange={setLanguage} admin />
                        </Col>
                    </Row>
                    <ListNavigation list={list} label="Kurzusok" position="top" />
                    {!list.pending && !list.error && !list.items.length && <p>Nincs megjeleníthető kurzus.</p>}
                </>
            )}
            {(selectedCourse ? [selectedCourse] : list.visibleItems).map(course => (
                <section
                    key={course.courseId}
                    className="border border-secondary rounded p-3 mb-3"
                    aria-label={course.title}
                >
                    <div className="d-flex align-items-center gap-2 flex-wrap">
                        {safeImageUrl(course.flagUrl) && (
                            <img
                                alt=""
                                referrerPolicy="no-referrer"
                                src={safeImageUrl(course.flagUrl)}
                                width="32"
                                height="24"
                            />
                        )}
                        <h4 className="h6 mb-0">{course.title}</h4>
                        <Badge bg={course.status === 'PUBLISHED' ? 'success' : 'secondary'}>
                            {COURSE_STATUS_NAMES[course.status]}
                        </Badge>
                        {course.defaultCourse && (
                            <Badge bg="info" text="dark">
                                Alapértelmezett
                            </Badge>
                        )}
                    </div>
                    <p className="small text-body-secondary my-2">
                        {course.languageName} ({course.languageCode}{') · Külső szótár: '}
                        {course.dictionaryEnabled ? 'bekapcsolva' : 'kikapcsolva'}
                    </p>
                    <div className="d-flex flex-wrap gap-2">
                        {!selectedCourse && (
                            <Button
                                size="sm"
                                variant="info"
                                disabled={busy || list.pending}
                                aria-label={`Tananyag megnyitása: ${course.title}`}
                                onClick={() => {
                                    setSelectedCourse(course);
                                    setShowImport(false);
                                    dismiss();
                                }}
                            >
                                Tananyag megnyitása
                            </Button>
                        )}
                        <Button
                            size="sm"
                            variant="outline-info"
                            disabled={busy || list.pending}
                            onClick={() => edit(course)}
                            aria-label={`Szerkesztés: ${course.title}`}
                        >
                            Szerkesztés
                        </Button>
                        {course.status !== 'PUBLISHED' && (
                            <Button
                                size="sm"
                                variant="outline-success"
                                disabled={busy || list.pending}
                                onClick={() => ask(course, 'PUBLISHED')}
                                aria-label={`Publikálás: ${course.title}`}
                            >
                                Publikálás
                            </Button>
                        )}
                        {course.status === 'PUBLISHED' && !course.defaultCourse && (
                            <Button
                                size="sm"
                                variant="outline-info"
                                disabled={busy || list.pending}
                                onClick={() => ask(course, 'DEFAULT')}
                                aria-label={`Alapértelmezetté tétel: ${course.title}`}
                            >
                                Alapértelmezetté tétel
                            </Button>
                        )}
                        {course.status === 'PUBLISHED' && (
                            <Button
                                size="sm"
                                variant="outline-warning"
                                disabled={busy || list.pending || course.defaultCourse}
                                onClick={() => ask(course, 'ARCHIVED')}
                                aria-label={`Archiválás: ${course.title}`}
                            >
                                Archiválás
                            </Button>
                        )}
                        {['ARCHIVED', 'DISABLED'].includes(course.status) && (
                            <Button
                                size="sm"
                                variant="outline-secondary"
                                disabled={busy || list.pending}
                                onClick={() => ask(course, 'DRAFT')}
                                aria-label={`Visszaállítás piszkozatnak: ${course.title}`}
                            >
                                Piszkozatnak visszaállítás
                            </Button>
                        )}
                        {course.status !== 'DISABLED' && (
                            <Button
                                size="sm"
                                variant="outline-danger"
                                disabled={busy || list.pending || course.defaultCourse}
                                onClick={() => ask(course, 'DISABLED')}
                                aria-label={`Letiltás: ${course.title}`}
                            >
                                Letiltás
                            </Button>
                        )}
                        <Button
                            size="sm"
                            variant="outline-secondary"
                            disabled={busy}
                            onClick={() => exportPackage(course)}
                        >
                            Kurzuscsomag letöltése
                        </Button>
                    </div>
                    {course.defaultCourse && (
                        <p className="small mb-0 mt-2">
                            Archiválás vagy letiltás előtt jelölj ki másik alapértelmezett kurzust.
                        </p>
                    )}
                </section>
            ))}
            {selectedCourse ? (
                <CurriculumManager key={selectedCourse.courseId} course={selectedCourse} />
            ) : (
                <ListNavigation list={list} label="Kurzusok" />
            )}

            <Modal
                show={!!editor}
                onHide={() => {
                    if (!busy) {
                        setEditor(null);
                        setError('');
                    }
                }}
                aria-labelledby="course-editor-title"
                size="lg"
            >
                <Modal.Header closeButton={!busy}>
                    <Modal.Title id="course-editor-title">{original ? 'Kurzus szerkesztése' : 'Új kurzus'}</Modal.Title>
                </Modal.Header>
                <Form onSubmit={save}>
                    <Modal.Body>
                        {editor && (
                            <>
                                <AdminContentFeedback error={error} success={notice} onDismiss={dismiss} />
                                <p className="small">
                                    Magyar közvetítő nyelvű, latin betűs tananyaghoz. Az új kurzus piszkozatként jön
                                    létre.
                                </p>
                                {[
                                    ['title', 'Kurzus címe', 150],
                                    ['languageCode', 'Tanult nyelv kódja', 64],
                                    ['languageName', 'Tanult nyelv magyar neve', 50],
                                    ['flagUrl', 'Zászlókép címe (opcionális)', 4096],
                                ].map(([key, label, maximum]) => (
                                    <Form.Group key={key} controlId={`course-${key}`} className="mb-3">
                                        <Form.Label>{label}</Form.Label>
                                        <Form.Control
                                            value={editor[key]}
                                            maxLength={maximum}
                                            required={key !== 'flagUrl'}
                                            disabled={busy || (key === 'languageCode' && original?.languageLocked)}
                                            onChange={event => field(key, event.target.value)}
                                        />
                                    </Form.Group>
                                ))}
                                <Form.Group controlId="course-description" className="mb-3">
                                    <Form.Label>Kurzusbemutató (opcionális)</Form.Label>
                                    <Form.Control
                                        as="textarea"
                                        rows={4}
                                        maxLength={2000}
                                        value={editor.description}
                                        disabled={busy}
                                        onChange={event => field('description', event.target.value)}
                                    />
                                    <Form.Text>A tanulók ezt olvassák beiratkozás előtt.</Form.Text>
                                </Form.Group>
                                {original?.languageLocked && (
                                    <p className="small">
                                        A célnyelv tananyag vagy korábbi tanuló mellett már nem írható át; másik
                                        célnyelvhez hozz létre új kurzust.
                                    </p>
                                )}
                                <Form.Check
                                    id="course-dictionary-enabled"
                                    type="switch"
                                    className="mb-3"
                                    label="Külső szótár engedélyezése"
                                    checked={editor.dictionaryEnabled}
                                    disabled={busy}
                                    onChange={event => field('dictionaryEnabled', event.target.checked)}
                                />
                                {editor.dictionaryEnabled && (
                                    <>
                                        <Form.Group controlId="course-dictionary-language" className="mb-3">
                                            <Form.Label>Szótár forrásnyelvének kódja</Form.Label>
                                            <Form.Control
                                                value={editor.dictionaryLanguageCode}
                                                maxLength={64}
                                                disabled={busy}
                                                placeholder="Üresen a tanult nyelv alapnyelve"
                                                onChange={event => field('dictionaryLanguageCode', event.target.value)}
                                            />
                                        </Form.Group>
                                        <Form.Group controlId="course-dictionary-word" className="mb-3">
                                            <Form.Label>Szótárpróba szava</Form.Label>
                                            <Form.Control
                                                value={editor.dictionaryProbeWord}
                                                maxLength={100}
                                                disabled={busy}
                                                onChange={event => field('dictionaryProbeWord', event.target.value)}
                                            />
                                            <Form.Text>
                                                Adj meg egy gyakori szót a kurzus nyelvén. Publikálás előtt sikeres
                                                próbahívás szükséges.
                                            </Form.Text>
                                        </Form.Group>
                                        <Button
                                            type="button"
                                            variant="outline-info"
                                            onClick={tryDictionary}
                                            disabled={busy || !original || dirty}
                                        >
                                            Szótár kipróbálása
                                        </Button>
                                        {(!original || dirty) && (
                                            <p className="small mt-2">A szótárpróba előtt mentsd a beállításokat.</p>
                                        )}
                                        {original?.status === 'PUBLISHED' && (
                                            <p className="small mt-2">
                                                Publikált kurzusnál a szótár bekapcsolása vagy forrásnyelvének
                                                módosítása mentéskor is próbahívást indít.
                                            </p>
                                        )}
                                        {probe && (
                                            <Alert className="mt-3" variant="success" role="status">
                                                Próba sikeres: <span lang={editor.languageCode}>{probe.word}</span>{' → '}
                                                <span lang="hu">{probe.translation}</span>
                                            </Alert>
                                        )}
                                    </>
                                )}
                            </>
                        )}
                    </Modal.Body>
                    <Modal.Footer>
                        <Button
                            variant="secondary"
                            disabled={busy}
                            onClick={() => {
                                setEditor(null);
                                dismiss();
                            }}
                        >
                            {original && !dirty ? 'Bezárás' : 'Mégse'}
                        </Button>
                        <Button
                            type="button"
                            variant="outline-info"
                            disabled={busy}
                            onClick={() => exportPackage(original, editor)}
                        >
                            JSON letöltése
                        </Button>
                        <Button type="submit" disabled={busy} aria-busy={busy}>
                            {busy ? 'Mentés…' : 'Mentés'}
                        </Button>
                    </Modal.Footer>
                </Form>
            </Modal>
            <Modal
                show={!!action}
                onHide={() => {
                    if (!busy) {
                        setAction(null);
                        setError('');
                    }
                }}
                aria-labelledby="course-action-title"
            >
                <Modal.Header closeButton={!busy}>
                    <Modal.Title id="course-action-title">Kurzusállapot módosítása</Modal.Title>
                </Modal.Header>
                <Modal.Body>
                    {action && (
                        <>
                            <AdminContentFeedback error={error} onDismiss={dismiss} />
                            <p>
                                <strong>{action.course.title}</strong>{' → '}
                                {action.target === 'DEFAULT'
                                    ? 'Alapértelmezett kurzus'
                                    : COURSE_STATUS_NAMES[action.target]}
                            </p>
                            {action.target === 'PUBLISHED' && (
                                <p>
                                    A rendszer ellenőrzi az aktív tananyagot és bekapcsolt külső szótár esetén
                                    próbahívást végez.
                                </p>
                            )}
                            {action.target === 'ARCHIVED' && (
                                <p>Új tanuló nem választhatja, a korábbi tanulók folytathatják.</p>
                            )}
                            {action.target === 'DISABLED' && (
                                <p>
                                    Új tanulás nem indulhat. A megkezdett dolgozatok befejezhetők, a korábbi eredmények
                                    megmaradnak. A nyitott kihívások jutalom nélkül lezárulnak.
                                </p>
                            )}
                            {action.target === 'DRAFT' && (
                                <p>A kurzus tanulásra nem lesz elérhető. Korábbi eredményei megmaradnak.</p>
                            )}
                        </>
                    )}
                </Modal.Body>
                <Modal.Footer>
                    <Button
                        variant="secondary"
                        disabled={busy}
                        onClick={() => {
                            setAction(null);
                            setError('');
                        }}
                    >
                        Mégse
                    </Button>
                    <Button disabled={busy} aria-busy={busy} onClick={perform}>
                        {busy ? 'Folyamatban…' : 'Módosítás végrehajtása'}
                    </Button>
                </Modal.Footer>
            </Modal>
        </>
    );
}
