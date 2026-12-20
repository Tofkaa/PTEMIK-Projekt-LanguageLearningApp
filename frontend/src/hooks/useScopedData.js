import { useEffect, useState } from 'react';
import axios from 'axios';
import api from '../services/api';

/**
 * Loads one account/course view and hides data from an earlier scope immediately.
 * Include every identity that distinguishes the view in `scope`. Cleanup both
 * aborts the request and rejects a late completion; cancellation alone cannot
 * guarantee that an already resolved response will be ignored.
 */
export default function useScopedData(url, scope, enabled = true, params) {
    const [result, setResult] = useState(null);
    const paramsKey = JSON.stringify(params || null);
    useEffect(() => {
        if (!enabled) return;
        const controller = new AbortController();
        let active = true;
        api.get(url, { signal: controller.signal, ...(paramsKey === 'null' ? {} : { params: JSON.parse(paramsKey) }) }).then(response => {
            if (active) setResult({ scope, url, data: response.data, error: null });
        }).catch(error => {
            if (active && !axios.isCancel(error)) setResult({ scope, url, data: [], error });
        });
        return () => { active = false; controller.abort(); };
    }, [url, scope, enabled, paramsKey]);

    if (!enabled || result?.scope !== scope || result?.url !== url) {
        return { data: [], isLoading: enabled, error: null };
    }
    return { data: result.data, isLoading: false, error: result.error };
}
