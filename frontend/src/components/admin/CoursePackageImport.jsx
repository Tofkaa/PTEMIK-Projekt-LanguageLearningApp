import { useCallback, useState } from 'react';
import { Button, Form } from 'react-bootstrap';
import { adminApi } from '../../services/adminApi';
import AdminContentFeedback from './AdminContentFeedback';
import { readJsonFile, validateJsonFile } from './adminContentFiles';

export default function CoursePackageImport({ onImported }) {
    const [selected, setSelected] = useState(null);
    const [preview, setPreview] = useState(null);
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const dismiss = useCallback(() => setError(''), []);
    const change = event => {
        const file = event.target.files?.[0];
        setPreview(null);
        setSelected(null);
        dismiss();
        try { if (file) { validateJsonFile(file); setSelected(file); } }
        catch (err) { event.target.value = ''; setError(err.message); }
    };
    const submit = async ({ save }) => {
        if (busy || !selected || (save && !preview)) return;
        setBusy(true);
        dismiss();
        try {
            if (save) {
                const { data } = await adminApi.importCoursePackage(preview.document);
                onImported(data);
            } else {
                const document = await readJsonFile(selected);
                const { data } = await adminApi.previewCoursePackage(document);
                setPreview({ document, data });
            }
        } catch (err) {
            setPreview(null);
            setError(err.response?.data?.message || err.message || 'A művelet nem sikerült.');
        } finally { setBusy(false); }
    };
    return <section aria-label="Új kurzus létrehozása JSON-ból" className="admin-editor-block">
        <AdminContentFeedback error={error} onDismiss={dismiss} />
        <Form.Group controlId="course-package" className="mb-3">
            <Form.Label>Kurzuscsomag JSON-fájlja</Form.Label>
            <Form.Control type="file" accept=".json,application/json" disabled={busy} onChange={change} />
            <Form.Text>1-es verziójú COURSE csomag, legfeljebb 2 MB. A kurzus piszkozatként jön létre.</Form.Text>
        </Form.Group>
        <Button size="sm" disabled={!selected || busy} onClick={() => submit({ save: false })}>Kurzuscsomag ellenőrzése</Button>
        {preview && <section aria-label="Kurzuscsomag előnézete" className="mt-3">
            <p><strong>{preview.data.title}</strong> ({preview.data.languageCode})</p>
            <p>{preview.data.topics} témakör, {preview.data.lessons} lecke, {preview.data.exercises} feladat</p>
            <Button size="sm" disabled={busy} onClick={() => submit({ save: true })}>Piszkozat létrehozása a csomagból</Button>
        </section>}
    </section>;
}
