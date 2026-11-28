package com.languageapp.backend.dto.response;

import java.util.UUID;

/** Public metadata only; no curriculum tree or provider configuration. */
public record CourseResponse(UUID courseId, String title, String languageCode, String languageName,
                             String flagUrl, boolean defaultCourse, com.languageapp.backend.enums.CourseStatus status,
                             boolean dictionaryEnabled, boolean enrolled) {
    public CourseResponse(UUID id,String title,String code,String name,String flag,boolean defaultCourse) {
        this(id,title,code,name,flag,defaultCourse,com.languageapp.backend.enums.CourseStatus.PUBLISHED,true,false);
    }
}
