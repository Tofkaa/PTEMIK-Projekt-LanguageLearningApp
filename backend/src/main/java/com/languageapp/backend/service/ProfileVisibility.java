package com.languageapp.backend.service;

import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.Role;

public final class ProfileVisibility {
    private ProfileVisibility() { }

    public static String tag(User subject, User viewer) {
        return tag(subject, viewer, false);
    }

    // Classroom callers establish ownership before enabling the teacher exception.
    public static String tag(User subject, User viewer, boolean ownsClassroom) {
        boolean teacher = ownsClassroom && viewer != null && viewer.getRole() == Role.TEACHER;
        return !subject.isHideUserTag() || canSeeOwnOrAdmin(subject, viewer) || teacher
                ? subject.getUserTag() : null;
    }

    public static String friendCode(User subject, User viewer) {
        return !subject.isHideFriendCode() || canSeeOwnOrAdmin(subject, viewer)
                ? subject.getFriendCode() : null;
    }

    private static boolean canSeeOwnOrAdmin(User subject, User viewer) {
        return viewer != null && (viewer.getRole() == Role.ADMIN || subject.getUserId().equals(viewer.getUserId()));
    }
}
