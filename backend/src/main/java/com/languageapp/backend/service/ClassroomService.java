package com.languageapp.backend.service;

import com.languageapp.backend.dto.request.ClassroomCreateRequest;
import com.languageapp.backend.dto.response.ClassroomMemberResponse;
import com.languageapp.backend.dto.response.ClassroomResponse;
import com.languageapp.backend.entity.Classroom;
import com.languageapp.backend.entity.ClassroomMember;
import com.languageapp.backend.entity.Course;
import com.languageapp.backend.entity.User;
import com.languageapp.backend.enums.MembershipStatus;
import com.languageapp.backend.enums.Role;
import com.languageapp.backend.exception.BadRequestException;
import com.languageapp.backend.exception.ForbiddenException;
import com.languageapp.backend.exception.ResourceNotFoundException;
import com.languageapp.backend.repository.ClassroomMemberRepository;
import com.languageapp.backend.repository.ClassroomRepository;
import com.languageapp.backend.repository.CourseRepository;
import com.languageapp.backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;

/**
 * Service handling business logic for virtual classrooms.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClassroomService {
    private final CourseAccess courseAccess;

    private final ClassroomRepository classroomRepository;
    private final ClassroomMemberRepository classroomMemberRepository;
    private final UserRepository userRepository;
    private final CourseRepository courseRepository;
    private final SseService sseService;

    private static final String INVITE_CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final int INVITE_CODE_LENGTH = 8;
    private final SecureRandom secureRandom = new SecureRandom();

    /**
     * Creates a new classroom. Only TEACHER users should access this.
     */
    @Transactional
    public ClassroomResponse createClassroom(ClassroomCreateRequest request, String teacherEmail) {
        User teacher = userRepository.findByEmailForAuthentication(teacherEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Teacher not found."));

        if (!Role.TEACHER.equals(teacher.getRole())) {
            throw new BadRequestException("Csak tanár hozhat létre osztálytermet.");
        }

        if (request.getCourseId() == null && (request.getCourseCode() == null || request.getCourseCode().isBlank()))
            throw new BadRequestException("Válassz kurzust az osztályteremhez.");
        Course targetCourse = CourseSelection.selectable(courseRepository, request.getCourseId(),
                request.getCourseCode());

        courseAccess.requireLearning(teacher.getUserId(), targetCourse.getCourseId(), true);
        Classroom classroom = new Classroom();
        classroom.setName(request.getName());
        classroom.setDescription(request.getDescription());
        classroom.setTeacher(teacher);
        classroom.setCourse(targetCourse);

        String inviteCode;
        do {
            inviteCode = generateInviteCode();
        } while (classroomRepository.existsByInviteCode(inviteCode));

        classroom.setInviteCode(inviteCode);

        Classroom savedClassroom = classroomRepository.save(classroom);
        log.info("classroom.created");

        return mapToResponse(savedClassroom, 0);
    }

    /**
     * Allows a student to request joining a classroom via an invite code.
     */
    @Transactional
    public void joinClassroom(String inviteCode, String studentEmail) {
        User student = userRepository.findByEmail(studentEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found."));

        ConnectionChecks.requireStudent(student);
        Classroom classroom = classroomRepository.findByInviteCodeForJoin(
                        inviteCode.trim().toUpperCase(java.util.Locale.ROOT))
                .orElseThrow(
                        () -> new BadRequestException("Érvénytelen meghívókód. Ellenőrizd a tanárodtól kapott kódot!"));

        if (classroom.getTeacher().getUserId().equals(student.getUserId())) {
            throw new BadRequestException("Saját osztálytermedhez nem küldhetsz csatlakozási kérelmet.");
        }

        if (classroomMemberRepository.existsByClassroom_ClassroomIdAndUser_UserId(classroom.getClassroomId(),
                student.getUserId())) {
            throw new BadRequestException("Már tagja vagy ennek az osztályteremnek, vagy a kérelmed jóváhagyásra vár.");
        }

        requestMembership(classroom, student);
    }

    /**
     * Caller holds the classroom row lock, for both code and invitation paths.
     */
    @Transactional
    public MembershipStatus requestMembership(Classroom classroom, User student) {
        ConnectionChecks.requireStudent(student);
        if (!classroom.isActive() || !classroom.getTeacher().isActive() || !classroom.getTeacher().isVerified()
                || classroom.getTeacher().getRole() != Role.TEACHER)
            throw new BadRequestException("Ez az osztályterem jelenleg nem elérhető.");
        if (classroom.getTeacher().getUserId().equals(student.getUserId()))
            throw new BadRequestException("Saját osztálytermedhez nem küldhetsz csatlakozási kérelmet.");
        var existing = classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(classroom.getClassroomId(),
                student.getUserId());
        if (existing.isPresent()) return existing.get().getStatus();
        courseAccess.requireLearning(student.getUserId(), classroom.getCourse().getCourseId());
        ClassroomMember member = new ClassroomMember();
        member.setClassroom(classroom);
        member.setUser(student);
        member.setStatus(MembershipStatus.PENDING);
        classroomMemberRepository.save(member);
        sseService.sendPingAfterCommit(classroom.getTeacher().getEmail());
        return MembershipStatus.PENDING;
    }

    /**
     * Teacher approves or rejects a student's join request.
     */
    @Transactional
    public void moderateJoinRequest(UUID classroomId, UUID studentId, String teacherEmail, boolean isApproved) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        if (!ClassroomPermissions.teaches(classroom, teacherEmail)) {
            throw new BadRequestException("Nincs jogosultságod ennek az osztályteremnek a kezeléséhez.");
        }

        ClassroomMember member = classroomMemberRepository.findForModerationByClassroom_ClassroomIdAndUser_UserId(classroomId,
                        studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Join request not found."));
        if (member.getStatus() != MembershipStatus.PENDING)
            throw new com.languageapp.backend.exception.ConflictException("A csatlakozási kérelem már nem függőben van.");

        if (isApproved) {
            ClassroomPermissions.requireStudent(member.getUser());
            courseAccess.requireLearning(studentId, classroom.getCourse().getCourseId(), true);
            member.setStatus(MembershipStatus.ACCEPTED);
            classroomMemberRepository.save(member);
            log.info("classroom.member.accepted");
        } else {
            classroomMemberRepository.delete(member);
            log.info("classroom.member.rejected");
        }
    }

    /**
     * Visszaadja egy adott tanár által létrehozott összes osztálytermet.
     */
    @Transactional(readOnly = true)
    public List<ClassroomResponse> getClassroomsForTeacher(String teacherEmail) {
        User teacher = userRepository.findByEmail(teacherEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Teacher not found."));

        return classroomRepository.findAllByTeacher_UserIdOrderByCreatedAtDesc(teacher.getUserId())
                .stream()
                .map(classroom -> {
                    int activeCount = classroomMemberRepository.countByClassroom_ClassroomIdAndStatus(
                            classroom.getClassroomId(), MembershipStatus.ACCEPTED);
                    return mapToResponse(classroom, activeCount);
                })
                .toList();
    }

    /**
     * Returns classrooms where the student is accepted
     */
    @Transactional(readOnly = true)
    public List<ClassroomResponse> getClassroomsForStudent(String studentEmail) {
        User student = userRepository.findByEmail(studentEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found."));
        if (!ClassroomPermissions.isStudent(student)) return List.of();

        return classroomMemberRepository.findAllByUser_UserIdAndStatus(student.getUserId(), MembershipStatus.ACCEPTED)
                .stream()
                .map(member -> {
                    Classroom classroom = member.getClassroom();
                    // Diákoknál is lekérjük az aktív létszámot, hogy lássák, mekkora az osztály
                    int activeCount = classroomMemberRepository.countByClassroom_ClassroomIdAndStatus(
                            classroom.getClassroomId(), MembershipStatus.ACCEPTED);
                    return mapToResponse(classroom, activeCount);
                })
                .toList();
    }

    /**
     * Gets classroom members filtered by status.
     * Both the owner (teacher) and accepted students can access the ACCEPTED list.
     * Only the owner can access the PENDING list.
     */
    @Transactional(readOnly = true)
    public List<ClassroomMemberResponse> getClassroomMembers(UUID classroomId, MembershipStatus status,
            String userEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        User requestingUser = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found."));

        boolean isTeacher = ClassroomPermissions.teaches(classroom, userEmail);

        if (!isTeacher) {
            ClassroomPermissions.requireStudent(requestingUser);

            ClassroomMember member = classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(classroomId,
                            requestingUser.getUserId())
                    .orElse(null);


            if (member == null || member.getStatus() != MembershipStatus.ACCEPTED ||
                    status == MembershipStatus.PENDING) {
                throw new ForbiddenException("Nincs jogosultságod a tagok megtekintéséhez.");
            }
        }

        return classroomMemberRepository.findAllByClassroom_ClassroomIdAndStatus(classroomId, status)
                .stream()
                .map(member -> new com.languageapp.backend.dto.response.ClassroomMemberResponse(
                        member.getClassroomMemberId(),
                        member.getUser().getUserId(),
                        member.getUser().getName(),
                        member.getUser().getEmail(),
                        ProfileVisibility.tag(member.getUser(), requestingUser, isTeacher),
                        member.getStatus(),
                        member.getJoinedAt(),
                        member.getUser().getProfilePictureUrl()
                ))
                .toList();
    }

    /**
     * Get classroom member statistics.
     */
    @Transactional(readOnly = true)
    public List<com.languageapp.backend.dto.projection.ClassroomMemberStatDTO> getClassroomStats(UUID classroomId,
            String teacherEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));

        if (!ClassroomPermissions.teaches(classroom, teacherEmail)) {
            throw new BadRequestException("Nincs jogosultságod az osztályterem statisztikáinak megtekintéséhez.");
        }

        return classroomMemberRepository.getClassroomStats(classroomId);
    }

    /**
     * Removes a student from the classroom (Kick).
     */
    @Transactional
    public void kickStudent(UUID classroomId, UUID studentId, String teacherEmail) {
        Classroom classroom = classroomRepository.findById(classroomId)
                .orElseThrow(() -> new ResourceNotFoundException("Classroom not found."));


        if (!ClassroomPermissions.teaches(classroom, teacherEmail)) {
            throw new BadRequestException("Nincs jogosultságod a művelet végrehajtásához.");
        }

        ClassroomMember member = classroomMemberRepository.findByClassroom_ClassroomIdAndUser_UserId(classroomId,
                        studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student is not a member of this classroom."));

        classroomMemberRepository.delete(member);
        log.info("classroom.member.removed");
    }

    // --- Helper methods ---

    private String generateInviteCode() {
        StringBuilder sb = new StringBuilder(INVITE_CODE_LENGTH);
        for (int i = 0; i < INVITE_CODE_LENGTH; i++) {
            sb.append(INVITE_CODE_CHARS.charAt(secureRandom.nextInt(INVITE_CODE_CHARS.length())));
        }
        return sb.toString();
    }

    private ClassroomResponse mapToResponse(Classroom classroom, int activeMemberCount) {
        return new ClassroomResponse(
                classroom.getClassroomId(),
                classroom.getName(),
                classroom.getDescription(),
                classroom.getInviteCode(),
                classroom.getTeacher().getName(),
                classroom.getCreatedAt(),
                activeMemberCount,
                classroom.getCourse().getCourseId(),
                classroom.getCourse().getLanguageCode(),
                classroom.getCourse().getTitle(),
                classroom.getTeacher().getUserId(),
                classroom.getTeacher().getProfilePictureUrl()
        );
    }


}
