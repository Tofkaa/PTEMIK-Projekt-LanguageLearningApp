package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.CourseSettingsRequest;
import com.languageapp.backend.dto.response.CourseAdminResponse;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.enums.CourseStatus;
import com.languageapp.backend.exception.*;
import com.languageapp.backend.repository.CourseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

/** Short configuration transactions. Provider probes run in CourseAdminService outside this store. */
@Service @RequiredArgsConstructor
public class CourseAdminStore {
    private final CourseRepository courses;
    private final JdbcTemplate jdbc;
    private final CoursePublicationRules publication;
    private final AdminService audit;

    @Transactional(readOnly=true,timeout=10)
    public CourseAdminResponse get(UUID id) { return view(courses.findById(id).orElseThrow(()->new ResourceNotFoundException("A kurzus nem található."))); }

    @Transactional(timeout=15)
    public CourseAdminResponse create(CourseSettingsRequest request,String actor) {
        lock();var course=new Course();course.setStatus(CourseStatus.DRAFT);apply(course,request);courses.saveAndFlush(course);
        audit.logImportAction(actor,"COURSE_CREATED","Kurzus: "+course.getCourseId());return view(course);
    }
    @Transactional(timeout=15)
    public CourseAdminResponse update(UUID id,CourseSettingsRequest request,String actor) {
        lock();var course=locked(id,request.version());
        if (!course.getLanguageCode().equalsIgnoreCase(request.languageCode()) && material(id))
            throw new BadRequestException("Tananyaggal vagy korábbi tanulóval rendelkező kurzus nyelve nem írható át. Hozz létre másik kurzust.");
        apply(course,request);courses.flush();audit.logImportAction(actor,"COURSE_UPDATED","Kurzus: "+id);return view(course);
    }
    @Transactional(timeout=20)
    public CourseAdminResponse status(UUID id,long version,CourseStatus target,String actor) {
        lock();var course=locked(id,version);
        if (target==null) throw new BadRequestException("Válassz kurzusállapotot.");
        if (course.isDefaultCourse() && target!=CourseStatus.PUBLISHED)
            throw new BadRequestException("Előbb jelölj ki másik publikált kurzust alapértelmezettnek.");
        if (target==CourseStatus.ARCHIVED && course.getStatus()==CourseStatus.DRAFT)
            throw new BadRequestException("Piszkozatot publikálás előtt nem szükséges archiválni.");
        if (target==CourseStatus.PUBLISHED) publication.requireReady(course);
        course.setStatus(target);courses.flush();
        if (target==CourseStatus.DISABLED) jdbc.update("update challenges set status='EXPIRED',completed_at=current_timestamp where status in ('DRAFT','PENDING') and lesson_id in (select l.lesson_id from lessons l join lesson_topics t on t.topic_id=l.topic_id where t.course_id=?)",id);
        audit.logImportAction(actor,"COURSE_STATUS_CHANGED","Kurzus: "+id+", állapot: "+target);return view(course);
    }
    @Transactional(timeout=15)
    public CourseAdminResponse makeDefault(UUID id,long version,String actor) {
        lock();var course=locked(id,version);
        if(course.getStatus()!=CourseStatus.PUBLISHED)throw new BadRequestException("Csak publikált kurzus lehet alapértelmezett.");
        jdbc.update("update courses set is_default=false,row_version=row_version+1 where is_default and course_id<>?",id);
        course.setDefaultCourse(true);courses.flush();audit.logImportAction(actor,"COURSE_DEFAULT_CHANGED","Kurzus: "+id);return view(course);
    }
    private void lock(){jdbc.queryForObject("select pg_advisory_xact_lock(72426002)::text",String.class);}
    private Course locked(UUID id,long version){
        var course=courses.findForUpdate(id).orElseThrow(()->new ResourceNotFoundException("A kurzus nem található."));
        if(course.getVersion()!=version)throw new ConflictException("A kurzus közben megváltozott. Töltsd újra, és ellenőrizd a módosításaidat.");
        return course;
    }
    private boolean material(UUID id){return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from lesson_topics where course_id=?) or exists(select 1 from course_enrollments where course_id=?)",Boolean.class,id,id));}
    private CourseAdminResponse view(Course c){return new CourseAdminResponse(c.getCourseId(),c.getVersion(),c.getTitle(),c.getLanguageCode(),c.getLanguageName(),c.getFlagUrl(),c.getStatus(),c.isDefaultCourse(),c.isDictionaryEnabled(),c.translationLanguage(),c.getDictionaryProbeWord(),material(c.getCourseId()));}
    private void apply(Course c,CourseSettingsRequest r){c.setTitle(r.title());c.setLanguageCode(r.languageCode());c.setLanguageName(r.languageName());c.setFlagUrl(r.flagUrl());c.setDictionaryEnabled(r.dictionaryEnabled());c.setDictionaryLanguageCode(r.dictionaryLanguageCode());c.setDictionaryProbeWord(r.dictionaryProbeWord());}
}
