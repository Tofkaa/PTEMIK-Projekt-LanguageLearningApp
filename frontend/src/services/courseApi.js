import api from './api';

export const courseApi = {
    list: async (params, signal) => api.get('/courses', { params, signal, skipGlobalError: true }),
    adminList: async (params, signal) => api.get('/admin/courses', { params, signal, skipGlobalError: true }),
    get: id => api.get(`/admin/courses/${id}`, { skipGlobalError: true }),
    create: data => api.post('/admin/courses', data, { skipGlobalError: true }),
    update: (id, data) => api.put(`/admin/courses/${id}`, data, { skipGlobalError: true }),
    status: (id, version, status) => api.put(`/admin/courses/${id}/status`, { version, status }, { skipGlobalError: true }),
    makeDefault: (id, version) => api.put(`/admin/courses/${id}/default`, { version }, { skipGlobalError: true }),
    probe: (id, version) => api.post(`/admin/courses/${id}/dictionary-probe`, { version }, { skipGlobalError: true }),
};
