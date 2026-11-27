import { useEffect, useState } from 'react';
import { Form } from 'react-bootstrap';
import api from '../services/api';

export default function CourseLanguageFilter({ value, onChange, admin, includeEnrolled, disabled, scope = '' }) {
    const [catalog, setCatalog] = useState(null);
    const url = admin ? '/admin/courses/languages' : '/courses/languages';
    const key = JSON.stringify([url, scope, includeEnrolled]);

    useEffect(() => {
        let controller;
        const load = async () => {
            controller?.abort();
            const request = new AbortController();
            controller = request;
            try {
                const response = await api.get(url, {
                    params: includeEnrolled ? { includeEnrolled: true } : undefined,
                    signal: request.signal,
                    skipGlobalError: true,
                });
                if (!request.signal.aborted) {
                    const options = Array.isArray(response?.data) ? response.data.filter(item => item?.code && item?.name) : [];
                    setCatalog({ key, options });
                }
            } catch {
                if (!request.signal.aborted) setCatalog({ key, options: [] });
            }
        };
        void load();
        window.addEventListener('course-catalog-updated', load);
        return () => {
            window.removeEventListener('course-catalog-updated', load);
            controller?.abort();
        };
    }, [url, key, includeEnrolled]);

    const options = catalog?.key === key ? catalog.options : [];
    if (!options.length && !value) return null;

    return (
        <Form.Select aria-label="Kurzus szűrése nyelv szerint" value={value} disabled={disabled}
            onChange={event => onChange(event.target.value)}>
            <option value="">Minden nyelv</option>
            {value && !options.some(option => option.code === value) && <option value={value}>{value}</option>}
            {options.map(option => <option key={option.code} value={option.code}>{option.name}</option>)}
        </Form.Select>
    );
}
