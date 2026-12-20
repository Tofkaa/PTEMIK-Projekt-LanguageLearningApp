import { useEffect, useRef, useState } from 'react';
import { Alert } from 'react-bootstrap';
import './AdminContentEditor.css';

export default function AdminContentFeedback({ error, success, onDismiss }) {
    const [focused, setFocused] = useState(false);
    const returnFocus = useRef(null);
    const message = error || success;
    useEffect(() => {
        if (!message || focused) return;
        const timeout = setTimeout(onDismiss, error ? 14000 : 7000);
        return () => clearTimeout(timeout);
    }, [message, error, focused, onDismiss]);

    const handleFocus = event => {
        returnFocus.current = event.relatedTarget;
        setFocused(true);
    };
    const dismiss = () => {
        if (focused && returnFocus.current?.isConnected) returnFocus.current.focus({ preventScroll: true });
        setFocused(false);
        onDismiss();
    };
    return <div className="admin-content-feedback">
        <div role={error ? 'alert' : undefined} aria-live="assertive" aria-atomic="true">
            {error && <Alert role="presentation" variant="danger" dismissible onClose={dismiss}
                closeLabel="Hibaüzenet bezárása" onFocus={handleFocus} onBlur={() => setFocused(false)}>{error}</Alert>}
        </div>
        <div role={success ? 'status' : undefined} aria-live="polite" aria-atomic="true">
            {success && <Alert role="presentation" variant="success" dismissible onClose={dismiss}
                closeLabel="Sikerüzenet bezárása" onFocus={handleFocus} onBlur={() => setFocused(false)}>{success}</Alert>}
        </div>
    </div>;
}
