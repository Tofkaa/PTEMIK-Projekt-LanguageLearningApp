import api from './api';

export const adminApi = {
    // --- FELHASZNÁLÓK ---
    getAllUsers: (params, signal) => api.get('/admin/users', { params, signal }),
    updateUserRole: (userId, newRole, reason) => api.put(`/admin/users/${userId}/role`, null, { params: { newRole, reason } }),
    toggleUserStatus: (userId, isActive, reason) => api.put(`/admin/users/${userId}/status`, null, { params: { isActive, reason } }),

    // --- RENDSZERNAPLÓ ---
    getSystemLogs: (params, signal) => api.get('/admin/logs', { params, signal }),
    getAuditEvents: (params, signal) => api.get('/admin/audit/events', { params, signal }),
    getAuditFilterOptions: signal => api.get('/admin/audit/filter-options', { signal }),
    getAuditDetail: (id, signal) => api.get(`/admin/audit/events/${id}`, { signal }),
    getAuditExportAccess: signal => api.get('/admin/audit/export-access', { signal }),
    exportAudit: params => api.post('/admin/audit/export', null, { params }),

    // --- TANANYAG CMS ---
    previewImport: data => api.post('/admin/curriculum/import/preview', data),
    commitImport: data => api.post('/admin/curriculum/import/commit', data),
    importTemplate: data => api.post('/admin/curriculum/import/template', data),
    importCurriculum: (data) => api.post('/admin/curriculum/import', data),
    importLessons: (topicId, data) => api.post(`/admin/curriculum/topic/${topicId}/lesson/import`, data),
    importExercises: (lessonId, data) => api.post(`/admin/curriculum/lesson/${lessonId}/exercise/import`, data),
    getAllTopics: (params, signal) => api.get('/admin/curriculum/topics', { params, signal }),
    getLessons: (id, params, signal) => api.get(`/admin/curriculum/topic/${id}/lessons`, { params, signal }),
    getExercises: (id, params, signal) => api.get(`/admin/curriculum/lesson/${id}/exercises`, { params, signal }),
    getExercise: id => api.get(`/admin/curriculum/exercise/${id}`),
    updateTranslationAnswers: (id, data) => api.put(`/admin/curriculum/exercise/${id}/accepted-answers`, data),
    toggleTopicStatus: (id, isActive) => api.put(`/admin/curriculum/topic/${id}/status?isActive=${isActive}`),
    toggleLessonStatus: (id, isActive) => api.put(`/admin/curriculum/lesson/${id}/status?isActive=${isActive}`),
    toggleExerciseStatus: (id, isActive) => api.put(`/admin/curriculum/exercise/${id}/status?isActive=${isActive}`),
    // --- KITÜNTETÉSEK ---
    importAchievements: (data) => api.post('/admin/achievements/import', data),
    getAllAchievements: () => api.get('/admin/achievements'),
    toggleAchievementStatus: (id, isActive) => api.put(`/admin/achievements/${id}/status?isActive=${isActive}`),
    // --- OSZTÁLYTERMEK ---
    getAllClassrooms: (params, signal) => api.get('/admin/classrooms', { params, signal }),
    toggleClassroomStatus: (id, isActive) => api.put(`/admin/classrooms/${id}/status?isActive=${isActive}`)
};
