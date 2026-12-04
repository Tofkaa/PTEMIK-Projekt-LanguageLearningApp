import api from './api';

export const adminApi = {
    // --- FELHASZNÁLÓK ---
    getAllUsers: (params, signal) => api.get('/admin/users', { params, signal }),
    getRoleChangeImpact: (userId, signal) =>
        api.get(`/admin/users/${userId}/role-impact`, { signal, skipGlobalError: true }),
    updateUserRole: (userId, newRole, reason, transition) =>
        api.put(`/admin/users/${userId}/role`, null, { params: { newRole, reason, ...transition } }),
    toggleUserStatus: (userId, isActive, reason) =>
        api.put(`/admin/users/${userId}/status`, null, { params: { isActive, reason } }),

    // --- RENDSZERNAPLÓ ---
    getSystemLogs: (params, signal) => api.get('/admin/logs', { params, signal }),
    getAuditEvents: (params, signal) => api.get('/admin/audit/events', { params, signal }),
    getAuditFilterOptions: signal => api.get('/admin/audit/filter-options', { signal }),
    getAuditDetail: (id, signal) => api.get(`/admin/audit/events/${id}`, { signal }),
    getAuditExportAccess: signal => api.get('/admin/audit/export-access', { signal }),
    exportAudit: params => api.post('/admin/audit/export', null, { params }),

    // --- TANANYAG CMS ---
    getCurriculumImportLimits: () => api.get('/admin/curriculum/import/limits', { skipGlobalError: true }),
    previewImport: data => api.post('/admin/curriculum/import/preview', data, { skipGlobalError: true }),
    commitImport: data => api.post('/admin/curriculum/import/commit', data, { skipGlobalError: true }),
    importTemplate: data => api.post('/admin/curriculum/import/template', data, { skipGlobalError: true }),
    importCurriculum: data => api.post('/admin/curriculum/import', data),
    importLessons: (topicId, data) => api.post(`/admin/curriculum/topic/${topicId}/lesson/import`, data),
    importExercises: (lessonId, data) => api.post(`/admin/curriculum/lesson/${lessonId}/exercise/import`, data),
    getAllTopics: (params, signal) => api.get('/admin/curriculum/topics', { params, signal, skipGlobalError: true }),
    getLessons: (id, params, signal) =>
        api.get(`/admin/curriculum/topic/${id}/lessons`, { params, signal, skipGlobalError: true }),
    getExercises: (id, params, signal) =>
        api.get(`/admin/curriculum/lesson/${id}/exercises`, { params, signal, skipGlobalError: true }),
    getExercise: id => api.get(`/admin/curriculum/exercise/${id}`, { skipGlobalError: true }),
    getCurriculumEditor: (level, id) => api.get(`/admin/curriculum/editor/${level}/${id}`, { skipGlobalError: true }),
    saveCurriculumEditor: (level, id, data) =>
        api.put(`/admin/curriculum/editor/${level}/${id}`, data, { skipGlobalError: true }),
    transferExercise: (id, data) =>
        api.post(`/admin/curriculum/exercise/${id}/transfer`, data, { skipGlobalError: true }),
    exportCoursePackage: id => api.get(`/admin/curriculum/course/${id}/export`, { skipGlobalError: true }),
    previewCoursePackage: data => api.post('/admin/curriculum/course/import/preview', data, { skipGlobalError: true }),
    importCoursePackage: data => api.post('/admin/curriculum/course/import', data, { skipGlobalError: true }),
    updateTranslationAnswers: (id, data) =>
        api.put(`/admin/curriculum/exercise/${id}/accepted-answers`, data, { skipGlobalError: true }),
    toggleTopicStatus: (id, isActive) =>
        api.put(`/admin/curriculum/topic/${id}/status?isActive=${isActive}`, undefined, { skipGlobalError: true }),
    toggleLessonStatus: (id, isActive) =>
        api.put(`/admin/curriculum/lesson/${id}/status?isActive=${isActive}`, undefined, { skipGlobalError: true }),
    toggleExerciseStatus: (id, isActive) =>
        api.put(`/admin/curriculum/exercise/${id}/status?isActive=${isActive}`, undefined, { skipGlobalError: true }),
    // --- KITÜNTETÉSEK ---
    previewAchievements: data => api.post('/admin/achievements/import/preview', data, { skipGlobalError: true }),
    importAchievements: data => api.post('/admin/achievements/import', data, { skipGlobalError: true }),
    getAllAchievements: () => api.get('/admin/achievements', { skipGlobalError: true }),
    editAchievement: (id, data) => api.put(`/admin/achievements/${id}`, data, { skipGlobalError: true }),
    toggleAchievementStatus: (id, isActive) =>
        api.put(`/admin/achievements/${id}/status?isActive=${isActive}`, undefined, { skipGlobalError: true }),
    // --- OSZTÁLYTERMEK ---
    getAllClassrooms: (params, signal) => api.get('/admin/classrooms', { params, signal }),
    toggleClassroomStatus: (id, isActive) => api.put(`/admin/classrooms/${id}/status?isActive=${isActive}`),
    reassignClassroom: (id, params) => api.put(`/admin/classrooms/${id}/teacher`, null, { params }),
};
