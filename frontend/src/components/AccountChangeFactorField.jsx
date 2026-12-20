import { Form } from 'react-bootstrap';

export default function AccountChangeFactorField({ id, value, onChange, busy }) {
    return <Form.Group className="mb-3" controlId={id}>
        <Form.Label>Hitelesítő alkalmazás kódja vagy mentőkód</Form.Label>
        <Form.Control
            type="text"
            autoComplete="one-time-code"
            autoCapitalize="off"
            spellCheck={false}
            maxLength={20}
            value={value}
            onChange={event => onChange(event.target.value)}
            aria-describedby={id + '-help'}
            readOnly={busy}
            required
        />
        <Form.Text id={id + '-help'}>
            Adj meg egy friss hatjegyű kódot a hitelesítő alkalmazásból, vagy egy még fel nem használt mentőkódot.
        </Form.Text>
    </Form.Group>;
}
