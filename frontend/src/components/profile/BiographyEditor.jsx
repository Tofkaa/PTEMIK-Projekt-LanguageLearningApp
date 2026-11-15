import TimedSuccessFeedback from '../TimedSuccessFeedback';
import { useRef, useState } from 'react';
import { Alert, Button, Form } from 'react-bootstrap';
import api from '../../services/api';

export default function BiographyEditor({ biography, onSaved }) {
    const [text, setText] = useState(biography.text);
    const [visibility, setVisibility] = useState(biography.visibility);
    const count = [...text].length;
    const [saving, setSaving] = useState(false);
    const submitButton = useRef(null);
    const [feedback, setFeedback] = useState(null);
    async function save(event) {
        event.preventDefault();
        if (saving || count > 160) return;
        setSaving(true);
        setFeedback(null);
        try {
            await api.put('/rewards/biography', { text, visibility }, { skipGlobalError: true });
            setFeedback({ message: 'A bemutatkozást mentettük.' });
            onSaved?.({ text: text.trim(), visibility });
        } catch (error) {
            setFeedback({ error: true, message: error.response?.data?.message || 'A bemutatkozás mentése sikertelen.' });
        } finally {
            setSaving(false);
        }
    }
    return <Form id="reward-biography-editor" className="my-3 p-3 border rounded bg-body text-start" onSubmit={save}>
        <fieldset disabled={saving}>
            <legend className="h5">Bemutatkozás szerkesztése</legend>
            <Form.Group controlId="reward-biography">
                <Form.Label>Bemutatkozás</Form.Label>
                <Form.Control type="text" value={text} onChange={event => setText(event.target.value)}
                    aria-describedby="reward-biography-length" />
                <Form.Text id="reward-biography-length">{count} / 160 karakter</Form.Text>
            </Form.Group>
            <Form.Group controlId="reward-biography-visibility" className="my-3">
                <Form.Label>Láthatóság</Form.Label>
                <Form.Select value={visibility} onChange={event => setVisibility(event.target.value)}>
                    <option value="HIDDEN">Rejtett</option>
                    <option value="FRIENDS">Csak barátok</option>
                    <option value="PROFILE">Mindenki, aki megnyithatja a profilomat</option>
                </Form.Select>
            </Form.Group>
            <Button ref={submitButton} type="submit" variant="info" disabled={count > 160}>Bemutatkozás mentése</Button>
        </fieldset>
        {feedback?.error && <Alert className="mt-3 mb-0" variant="danger" role="alert">{feedback.message}</Alert>}
        <TimedSuccessFeedback message={feedback && !feedback.error ? { id: feedback.message, text: feedback.message } : null}
            focusTarget={submitButton} onDismiss={() => setFeedback(null)} />
    </Form>;
}
