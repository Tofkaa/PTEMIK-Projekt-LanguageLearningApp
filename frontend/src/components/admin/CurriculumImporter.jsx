import { useRef, useState } from 'react';
import { Alert, Button, Card, Form, Row, Col } from 'react-bootstrap';
import CoursePicker from '../CoursePicker';
import CurriculumChildren from './CurriculumChildren';
import LanguageText from '../LanguageText';
import ExerciseAudio from '../ExerciseAudio';
import ExerciseImage from '../ExerciseImage';
import { exerciseTypeLabel } from '../../utils/exerciseTypeLabel';
import WordMatchingPreview from '../exercises/WordMatchingPreview';
import LearningFeedback from '../LearningFeedback';
import { adminApi } from '../../services/adminApi';

export default function CurriculumImporter({ onImported }) {
    const [level, setLevel] = useState('FULL_TOPIC');
    const [courseId, setCourseId] = useState('');
    const [topicId, setTopicId] = useState('');
    const [topicLabel, setTopicLabel] = useState('');
    const [lessonId, setLessonId] = useState('');
    const [file, setFile] = useState(null);
    const [preview, setPreview] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const [success, setSuccess] = useState('');
    const input = useRef(null);
    const previewButton = useRef(null);
    const clearPreview = () => { setPreview(null); setError(''); setSuccess(''); };
    const target = () => ({ level, courseId: level === 'FULL_TOPIC' ? courseId || null : null,
        topicId: level === 'LESSON' ? topicId || null : null, lessonId: level === 'EXERCISE' ? lessonId || null : null });
    const ready = level === 'FULL_TOPIC' ? !!courseId : level === 'LESSON' ? !!topicId : !!lessonId;
    const failed = err => setError(err.response?.data?.message || err.message || 'A művelet nem sikerült. Próbáld újra.');
    const selectFile = event => {
        clearPreview(); const next = event.target.files?.[0];
        if (next && (!next.name.toLowerCase().endsWith('.json') || next.size > 2_000_000)) {
            setFile(null); setError('Legfeljebb 2 MB méretű .json fájlt válassz.'); return;
        }
        setFile(next || null);
    };
    const read = selected => new Promise((resolve, reject) => {
        const reader = new FileReader(); reader.onload = () => {
            try { resolve(JSON.parse(reader.result)); } catch { reject(new Error('A fájl nem érvényes JSON.')); }
        }; reader.onerror = () => reject(new Error('Nem sikerült elolvasni a fájlt. Válaszd ki újra.')); reader.readAsText(selected);
    });
    const check = async () => {
        if (busy || !file) return;
        if (!ready) { setError('Válaszd ki az import célját.'); return; }
        setBusy(true); clearPreview();
        try {
            const request = { ...target(), document: await read(file) };
            const { data } = await adminApi.previewImport(request); setPreview({ request, data });
        } catch (err) { failed(err); }
        finally { setBusy(false); }
    };
    const save = async () => {
        if (busy || !preview) return;
        setBusy(true); setError('');
        try {
            await adminApi.commitImport({ request: preview.request, previewToken: preview.data.previewToken });
            setSuccess('Tananyag sikeresen importálva!'); setPreview(null); setFile(null); if (input.current) input.current.value = '';
            window.dispatchEvent(new Event('adminActionOccurred')); window.dispatchEvent(new Event('course-catalog-updated')); onImported();
            previewButton.current?.focus();
        } catch (err) { failed(err); setPreview(null); previewButton.current?.focus(); }
        finally { setBusy(false); }
    };
    const download = async (audio = false) => {
        if (busy || !ready) return; setBusy(true); setError('');
        try {
            const { data } = await adminApi.importTemplate(target());
            if (audio) {
                const addAudio = item => {
                    if (item.type) {
                        item.audioUrl = 'https://res.cloudinary.com/SAJAT_FIOK/video/upload/HANGFAJL.mp3';
                        Object.assign(item.content, { question: 'Hallgasd meg a hangot, és írd le a hallott mondatot!',
                            audioLang: item.content.answerLang, audioTranscript: 'A hang pontos célnyelvi leirata – írd át',
                            audioAlternative: 'Egyenértékű kérdés, amely nem árulja el a választ – írd át',
                            audioAlternativeLang: 'hu', audioAlternativeInAssignments: false });
                    }
                    (item.lessons || item.exercises || []).forEach(addAudio);
                };
                data.items.forEach(addAudio);
            }
            const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }));
            const link = document.createElement('a'); link.href = url; link.download = audio ? 'hangos-tananyag-v1.json' : 'tananyag-v1.json'; link.click(); URL.revokeObjectURL(url);
        } catch (err) { failed(err); } finally { setBusy(false); }
    };
    return <Card className="bg-dark border-secondary mb-4"><Card.Body>
        <h3 className="h5">Tananyag importálása</h3>
        <LearningFeedback error={error} feedback={success ? { type: 'success', msg: success } : null}
            onDismiss={() => { setError(''); setSuccess(''); }} />
        <p>Az import új elemeket ad hozzá. A meglévő tananyagot és tanulói eredményeket megőrzi. Előbb ellenőrizd az előnézetet, majd külön mentsd a tananyagot.</p>
        <Row className="g-3 mb-3"><Col md={4}><Form.Group controlId="curriculum-import-level">
            <Form.Label>Mit szeretnél importálni?</Form.Label>
            <Form.Select value={level} disabled={busy} onChange={e => { if (!['FULL_TOPIC', 'LESSON', 'EXERCISE'].includes(e.target.value) || e.target.value === level) return; setLevel(e.target.value); setTopicId(''); setLessonId(''); clearPreview(); }}>
                <option value="FULL_TOPIC">Új Témakör (Teljes struktúra)</option><option value="LESSON">Új Lecke (Meglévő témakörbe)</option><option value="EXERCISE">Új Feladatok (Meglévő leckéhez)</option>
            </Form.Select></Form.Group></Col>
            {level === 'FULL_TOPIC' && <Col md={4}><Form.Label htmlFor="curriculum-import-course">Nyelv (Kurzus)</Form.Label>
                <CoursePicker id="curriculum-import-course" admin value={courseId} disabled={busy} onChange={id => { setCourseId(id); clearPreview(); }} /></Col>}
            {level !== 'FULL_TOPIC' && <Col md={4}><Form.Label htmlFor="curriculum-import-topic">Cél Témakör</Form.Label>
                <CurriculumChildren kind="topic-picker" value={topicId} selectedLabel={topicLabel} disabled={busy}
                    onSelect={(id, label) => { setTopicId(id); setTopicLabel(label); setLessonId(''); clearPreview(); }} /></Col>}
            {level === 'EXERCISE' && <Col md={4}><Form.Label htmlFor="curriculum-import-lesson">Cél Lecke</Form.Label>
                <CurriculumChildren kind="lesson-picker" id={topicId} value={lessonId} disabled={busy} onSelect={id => { setLessonId(id); clearPreview(); }} /></Col>}
        </Row>
        <Button variant="outline-info" disabled={busy || !ready} onClick={() => download()} className="mb-3">Verziózott JSON-minta letöltése</Button>
        <Button variant="outline-info" disabled={busy || !ready} onClick={() => download(true)} className="mb-3 ms-2">Hangos JSON-minta letöltése</Button>
        <p className="small">Hangos feladathoz saját Cloudinary-hangfájl HTTPS-címét add meg (MP3, WAV, OGG vagy M4A). A hangot előbb a Cloudinary felületén töltsd fel. A szöveges alternatíva önálló kérdés legyen; dolgozatbeli engedélyezését a mintában külön állíthatod. A leirat csak ellenőrzés után látható a tanulónak.</p>
        <Form.Group controlId="json-upload-input" className="mb-3"><Form.Label>Tananyag JSON-fájlja</Form.Label>
            <Form.Control ref={input} type="file" accept=".json,application/json" disabled={busy} onChange={selectFile} aria-describedby="curriculum-import-help" />
            <Form.Text id="curriculum-import-help">1-es verziójú JSON vagy korábbi listaformátum, legfeljebb 2 MB. A mintában szereplő szövegeket és megoldásokat írd át valódi tananyagra. Minden szöveg nyelvjelölése legyen pontos.</Form.Text>
        </Form.Group>
        <Button ref={previewButton} onClick={check} aria-disabled={!file || busy} aria-busy={busy}>Import ellenőrzése és előnézet</Button>
        {preview && <section aria-label="Import előnézete" className="mt-3" role="region">
            <h4 className="h6">Cél: {preview.data.courseTitle} ({preview.data.languageCode})</h4>
            {preview.data.legacy && <Alert variant="info">Korábbi listaformátum. Az új tananyagokhoz a verziózott mintát használd. A tartalmat változatlan szöveggel ellenőrizzük.</Alert>}
            <p>{preview.data.topics} témakör, {preview.data.lessons} lecke, {preview.data.exercises} feladat kerül hozzáadásra.</p>
            <ul>{preview.data.titles.map((title, index) => <li key={index}>{preview.request.level === 'EXERCISE'
                ? exerciseTypeLabel(title) : title}</li>)}</ul>
            {(preview.data.sampleExercises || []).length > 0 && <details className="mb-3"><summary>Feladatminták megtekintése (az első legfeljebb 5 feladat)</summary>
                {preview.data.sampleExercises.map((exercise, index) => <article key={index} className="border rounded p-3 my-2">
                    <h5 className="h6">{index + 1}. {exerciseTypeLabel(exercise.type)}</h5>
                    <p><LanguageText text={exercise.content.question} lang={exercise.content.questionLang} parts={exercise.content.questionParts} /></p>
                    <ExerciseAudio exercise={exercise} transcript={exercise.content.audioTranscript} />
                    <ExerciseImage exercise={exercise} />
                    {Array.isArray(exercise.content.options) && <ul lang={exercise.content.answerLang}>{exercise.content.options.map((option, i) => <li key={i}>{option}</li>)}</ul>}
                    {exercise.type === 'WORD_MATCHING'
                        ? <WordMatchingPreview pairs={exercise.correctAnswer?.pairs} wordLang={preview.data.languageCode} />
                        : <p>Mintamegoldás: <span lang={exercise.content.answerLang}>{exercise.correctAnswer?.answer}</span></p>}
                    {exercise.content.hint && <p>Tipp: <LanguageText text={exercise.content.hint} lang="hu" parts={exercise.content.hintParts} /></p>}
                </article>)}
            </details>}
            <p>Az előnézet 15 percig érvényes. A fájl vagy az importcél módosítása új ellenőrzést igényel.</p>
            <Button onClick={save} disabled={busy} aria-busy={busy}>Ellenőrzött tananyag importálása</Button>
        </section>}
    </Card.Body></Card>;
}
