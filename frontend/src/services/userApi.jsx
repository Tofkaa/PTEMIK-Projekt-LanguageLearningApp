import api from './api';

export const userApi = {
    getProfile: () => api.get('/users/me'),
    
    changeActiveCourse: (courseId, expectedRevision, intentId) => api.patch('/users/me/active-course', null, {
        params: { courseId, expectedRevision, intentId }, timeout: 15000,
    }),
};
