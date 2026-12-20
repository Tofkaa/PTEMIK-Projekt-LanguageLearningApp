import { useId } from 'react';
import { Form } from 'react-bootstrap';

export default function EditorField({ label, value, onChange, options, multiline, wide, ...props }) {
    const id = useId();
    const control = { ...props, value: value ?? '', onChange: event => onChange(event.target.value) };
    return <Form.Group controlId={id} className={wide ? 'admin-editor-wide' : undefined}>
        <Form.Label>{label}</Form.Label>
        {options ? <Form.Select {...control}>
            {options.map(([code, name]) => <option key={code} value={code}>{name}</option>)}
        </Form.Select> : <Form.Control {...control} as={multiline ? 'textarea' : 'input'} rows={multiline ? 3 : undefined} />}
    </Form.Group>;
}
