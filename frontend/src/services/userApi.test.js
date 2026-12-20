import { beforeEach, expect, it, vi } from 'vitest';
import api from './api';
import { userApi } from './userApi';

vi.mock('./api', () => ({ default: { patch: vi.fn() } }));
beforeEach(() => vi.clearAllMocks());

it('sends a course UUID independently of its language while retaining revision and intent protection', () => {
    const id = 'b81897d0-321d-4937-83c5-493c2a5abcc0';
    userApi.changeActiveCourse(id, 7, 'intent');
    expect(api.patch).toHaveBeenCalledExactlyOnceWith('/users/me/active-course', null, {
        params: { courseId: id, expectedRevision: 7, intentId: 'intent' }, timeout: 15000,
    });
});
