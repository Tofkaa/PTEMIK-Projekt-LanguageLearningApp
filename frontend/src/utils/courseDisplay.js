import { languageName } from './courseText';

export function courseDisplayName(course) {
    return course.courseName || course.title || languageName(course.courseCode || course.languageCode);
}
