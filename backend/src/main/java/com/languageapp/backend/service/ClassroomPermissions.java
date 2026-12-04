package com.languageapp.backend.service;

import com.languageapp.backend.entity.Classroom;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.ForbiddenException;

final class ClassroomPermissions {
    private ClassroomPermissions() {}

    static boolean teaches(Classroom room, String email) {
        User teacher = room.getTeacher();
        return teacher != null && teacher.isActive() && teacher.getRole() == Role.TEACHER
                && teacher.getEmail().equals(email);
    }

    static boolean isStudent(User user) {
        return user != null && user.isActive() && user.getRole() == Role.STUDENT;
    }

    static void requireStudent(User user) {
        if (!isStudent(user)) throw new ForbiddenException("Az aktív osztálytermi tagság diák szerepkörhöz kötött.");
    }
}
