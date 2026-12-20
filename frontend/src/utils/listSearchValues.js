// Keep these fields aligned with ListReadService.search on the backend.
export const courseSearchValues = row => [row.title, row.languageName, row.languageCode];
export const topicSearchValues = row => [row.topicName, row.courseCode];
export const lessonSearchValues = row => [row.title];
export const exerciseSearchValues = row => [row.type, row.difficulty, row.question];
