import { courseSearchValues } from '../../utils/listSearchValues';
import { useState } from 'react';
import { Alert, Badge, Button, Form, Modal, Row, Col } from 'react-bootstrap';
import useCursorList from '../../hooks/useCursorList';
import { courseApi } from '../../services/courseApi';
import { COURSE_STATUS_NAMES } from '../../utils/courseStatus';
import { safeImageUrl } from '../../utils/contentUrl';
import ListNavigation from '../ListNavigation';
import LearningFeedback from '../LearningFeedback';

const empty = { version: 0, title: '', languageCode: '', languageName: '', flagUrl: '',
    dictionaryEnabled: false, dictionaryLanguageCode: '', dictionaryProbeWord: '' };
const fields = Object.keys(empty);
const formOf = course => Object.fromEntries(fields.map(field => [field, course[field] ?? empty[field]]));

/** Course configuration and lifecycle; curriculum stays in the existing CMS. */
export default function CourseManager() {
    const [query, setQuery] = useState('');
    const [state, setState] = useState('ALL');
    const list = useCursorList(courseApi.adminList, { q: query, state }, '', courseSearchValues);
    const [editor, setEditor] = useState(null);
    const [original, setOriginal] = useState(null);
    const [action, setAction] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [notice, setNotice] = useState('');
    const [probe, setProbe] = useState(null);

    const changed = () => {
        list.reload();
        window.dispatchEvent(new Event('course-catalog-updated'));
        window.dispatchEvent(new Event('adminActionOccurred'));
    };
    const failed = err => setError(err.response?.data?.message || 'A művelet nem sikerült. A beállításaid megmaradtak; próbáld újra.');
    const edit = async row => {
        setError(''); setNotice(''); setProbe(null);
        if (!row) { setOriginal(null); setEditor({ ...empty }); return; }
        setBusy(true);
        try { const { data } = await courseApi.get(row.courseId); setOriginal(data); setEditor(formOf(data)); }
        catch (err) { failed(err); }
        finally { setBusy(false); }
    };
    const field = (key, value) => { setEditor(previous => ({ ...previous, [key]: value })); setProbe(null); };
    const dirty = !!original && JSON.stringify(editor) !== JSON.stringify(formOf(original));
    const save = async event => {
        event.preventDefault(); if (busy) return;
        setError('');
        if (editor.flagUrl && !safeImageUrl(editor.flagUrl)) { setError('Ez a képforrás nem támogatott. Használj az alkalmazásban elérhető helyi vagy támogatott HTTPS-képet.'); return; }
        setBusy(true);
        try {
            if (original) await courseApi.update(original.courseId, editor);
            else await courseApi.create(editor);
            setEditor(null); setNotice(original ? 'A kurzus beállításait mentettük.' : 'A kurzus piszkozatként létrejött. Tananyagot a Tananyag CMS-ben tölthetsz fel.'); changed();
        } catch (err) { failed(err); }
        finally { setBusy(false); }
    };
    const tryDictionary = async () => {
        if (busy || !original || dirty) return;
        setBusy(true); setError(''); setProbe(null);
        try { const { data } = await courseApi.probe(original.courseId, original.version); setProbe(data); }
        catch (err) { failed(err); }
        finally { setBusy(false); }
    };
    const perform = async () => {
        if (busy || !action) return;
        setBusy(true); setError('');
        try {
            if (action.target === 'DEFAULT') await courseApi.makeDefault(action.course.courseId, action.course.version);
            else await courseApi.status(action.course.courseId, action.course.version, action.target);
            setAction(null); setNotice('A kurzus állapotát frissítettük.'); changed();
        } catch (err) { failed(err); }
        finally { setBusy(false); }
    };
    const ask = (course, target) => { setError(''); setNotice(''); setAction({ course, target }); };
    const errors = <LearningFeedback error={error} />;
    return <>
        <div className="d-flex justify-content-between align-items-center gap-3 mb-3">
            <h3 className="h5 mb-0">Kurzusok</h3>
            <Button onClick={() => edit(null)} disabled={busy}>Új kurzus</Button>
        </div>
        <LearningFeedback feedback={notice ? { type: 'success', msg: notice } : null} onDismiss={() => setNotice('')} />
        {!editor && !action && errors}
        <Row className="mb-3 g-2">
            <Col md={8}><Form.Control type="search" aria-label="Kurzusok keresése" placeholder="Név vagy teljes UUID…" value={query} onChange={event => setQuery(event.target.value)} /></Col>
            <Col md={4}><Form.Select aria-label="Kurzusállapot szűrése" value={state} onChange={event => setState(event.target.value)}>
                <option value="ALL">Minden állapot</option>
                {Object.entries(COURSE_STATUS_NAMES).map(([code, name]) => <option key={code} value={code}>{name}</option>)}
            </Form.Select></Col>
        </Row>
        <ListNavigation list={list} label="Kurzusok" position="top" />
        {!list.pending && !list.error && !list.items.length && <p>Nincs megjeleníthető kurzus.</p>}
        {list.visibleItems.map(course => <section key={course.courseId} className="border border-secondary rounded p-3 mb-3" aria-label={course.title}>
            <div className="d-flex align-items-center gap-2 flex-wrap">
                {safeImageUrl(course.flagUrl) && <img alt="" referrerPolicy="no-referrer" src={safeImageUrl(course.flagUrl)} width="32" height="24" />}
                <h4 className="h6 mb-0">{course.title}</h4>
                <Badge bg={course.status === 'PUBLISHED' ? 'success' : 'secondary'}>{COURSE_STATUS_NAMES[course.status]}</Badge>
                {course.defaultCourse && <Badge bg="info" text="dark">Alapértelmezett</Badge>}
            </div>
            <p className="small text-body-secondary my-2">{course.languageName} ({course.languageCode}) · Külső szótár: {course.dictionaryEnabled ? 'bekapcsolva' : 'kikapcsolva'}</p>
            <div className="d-flex flex-wrap gap-2">
                <Button size="sm" variant="outline-info" disabled={busy || list.pending} onClick={() => edit(course)} aria-label={`Szerkesztés: ${course.title}`}>Szerkesztés</Button>
                {course.status !== 'PUBLISHED' && <Button size="sm" variant="outline-success" disabled={busy || list.pending} onClick={() => ask(course, 'PUBLISHED')} aria-label={`Publikálás: ${course.title}`}>Publikálás</Button>}
                {course.status === 'PUBLISHED' && !course.defaultCourse && <Button size="sm" variant="outline-info" disabled={busy || list.pending} onClick={() => ask(course, 'DEFAULT')} aria-label={`Alapértelmezetté tétel: ${course.title}`}>Alapértelmezetté tétel</Button>}
                {course.status === 'PUBLISHED' && <Button size="sm" variant="outline-warning" disabled={busy || list.pending || course.defaultCourse} onClick={() => ask(course, 'ARCHIVED')} aria-label={`Archiválás: ${course.title}`}>Archiválás</Button>}
                {['ARCHIVED', 'DISABLED'].includes(course.status) && <Button size="sm" variant="outline-secondary" disabled={busy || list.pending} onClick={() => ask(course, 'DRAFT')} aria-label={`Visszaállítás piszkozatnak: ${course.title}`}>Piszkozatnak visszaállítás</Button>}
                {course.status !== 'DISABLED' && <Button size="sm" variant="outline-danger" disabled={busy || list.pending || course.defaultCourse} onClick={() => ask(course, 'DISABLED')} aria-label={`Letiltás: ${course.title}`}>Letiltás</Button>}
            </div>
            {course.defaultCourse && <p className="small mb-0 mt-2">Archiválás vagy letiltás előtt jelölj ki másik alapértelmezett kurzust.</p>}
        </section>)}
        <ListNavigation list={list} label="Kurzusok" />

        <Modal show={!!editor} onHide={() => { if (!busy) { setEditor(null); setError(''); } }} aria-labelledby="course-editor-title" size="lg">
            <Modal.Header closeButton={!busy}><Modal.Title id="course-editor-title">{original ? 'Kurzus szerkesztése' : 'Új kurzus'}</Modal.Title></Modal.Header>
            <Form onSubmit={save}><Modal.Body>
                {editor && <>
                    {errors}
                    <p className="small">Magyar közvetítő nyelvű, latin betűs tananyaghoz. Az új kurzus piszkozatként jön létre.</p>
                    {[
                        ['title', 'Kurzus címe', 150], ['languageCode', 'Tanult nyelv kódja', 64],
                        ['languageName', 'Tanult nyelv magyar neve', 50], ['flagUrl', 'Zászlókép címe (opcionális)', 4096],
                    ].map(([key, label, maximum]) => <Form.Group key={key} controlId={`course-${key}`} className="mb-3">
                        <Form.Label>{label}</Form.Label>
                        <Form.Control value={editor[key]} maxLength={maximum} required={key !== 'flagUrl'} disabled={busy || key === 'languageCode' && original?.languageLocked}
                            onChange={event => field(key, event.target.value)} />
                    </Form.Group>)}
                    {original?.languageLocked && <p className="small">A célnyelv tananyag vagy korábbi tanuló mellett már nem írható át; másik célnyelvhez hozz létre új kurzust.</p>}
                    <Form.Check id="course-dictionary-enabled" type="switch" className="mb-3" label="Külső szótár engedélyezése" checked={editor.dictionaryEnabled} disabled={busy} onChange={event => field('dictionaryEnabled', event.target.checked)} />
                    {editor.dictionaryEnabled && <>
                        <Form.Group controlId="course-dictionary-language" className="mb-3"><Form.Label>Szótár forrásnyelvének kódja</Form.Label>
                            <Form.Control value={editor.dictionaryLanguageCode} maxLength={64} disabled={busy} placeholder="Üresen a tanult nyelv alapnyelve" onChange={event => field('dictionaryLanguageCode', event.target.value)} />
                        </Form.Group>
                        <Form.Group controlId="course-dictionary-word" className="mb-3"><Form.Label>Szótárpróba szava</Form.Label>
                            <Form.Control value={editor.dictionaryProbeWord} maxLength={100} disabled={busy} onChange={event => field('dictionaryProbeWord', event.target.value)} />
                            <Form.Text>Adj meg egy gyakori szót a kurzus nyelvén. Publikálás előtt sikeres próbahívás szükséges.</Form.Text>
                        </Form.Group>
                        <Button type="button" variant="outline-info" onClick={tryDictionary} disabled={busy || !original || dirty}>Szótár kipróbálása</Button>
                        {(!original || dirty) && <p className="small mt-2">A szótárpróba előtt mentsd a beállításokat.</p>}
                        {original?.status === 'PUBLISHED' && <p className="small mt-2">Publikált kurzusnál a szótár bekapcsolása vagy forrásnyelvének módosítása mentéskor is próbahívást indít.</p>}
                        {probe && <Alert className="mt-3" variant="success" role="status">Próba sikeres: <span lang={editor.languageCode}>{probe.word}</span> → <span lang="hu">{probe.translation}</span></Alert>}
                    </>}
                </>}
            </Modal.Body><Modal.Footer>
                <Button variant="secondary" disabled={busy} onClick={() => { setEditor(null); setError(''); }}>Mégse</Button>
                <Button type="submit" disabled={busy} aria-busy={busy}>{busy ? 'Mentés…' : 'Mentés'}</Button>
            </Modal.Footer></Form>
        </Modal>
        <Modal show={!!action} onHide={() => { if (!busy) { setAction(null); setError(''); } }} aria-labelledby="course-action-title">
            <Modal.Header closeButton={!busy}><Modal.Title id="course-action-title">Kurzusállapot módosítása</Modal.Title></Modal.Header>
            <Modal.Body>{action && <>
                {errors}<p><strong>{action.course.title}</strong> → {action.target === 'DEFAULT' ? 'Alapértelmezett kurzus' : COURSE_STATUS_NAMES[action.target]}</p>
                {action.target === 'PUBLISHED' && <p>A rendszer ellenőrzi az aktív tananyagot és bekapcsolt külső szótár esetén próbahívást végez.</p>}
                {action.target === 'ARCHIVED' && <p>Új tanuló nem választhatja, a korábbi tanulók folytathatják.</p>}
                {action.target === 'DISABLED' && <p>Új tanulás nem indulhat. A megkezdett dolgozatok befejezhetők, a korábbi eredmények megmaradnak. A nyitott kihívások jutalom nélkül lezárulnak.</p>}
                {action.target === 'DRAFT' && <p>A kurzus tanulásra nem lesz elérhető. Korábbi eredményei megmaradnak.</p>}
            </>}</Modal.Body><Modal.Footer>
                <Button variant="secondary" disabled={busy} onClick={() => { setAction(null); setError(''); }}>Mégse</Button>
                <Button disabled={busy} aria-busy={busy} onClick={perform}>{busy ? 'Folyamatban…' : 'Módosítás végrehajtása'}</Button>
            </Modal.Footer>
        </Modal>
    </>;
}
