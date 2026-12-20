const itemSelector = '[data-curriculum-item]';
const fieldLabel = field => field?.labels?.[0]?.textContent.trim();

function locationOf(target) {
    const names = [];
    for (let item = target?.closest(itemSelector); item; item = item.parentElement.closest(itemSelector)) {
        names.unshift(item.querySelector(':scope > legend').textContent.trim());
    }
    return names.join(' › ');
}

function feedback(target, message) {
    const location = locationOf(target);
    return { message: location ? `${location} – ${message}` : message, target };
}

export function validateCurriculumFields(form) {
    const field = Array.from(form.elements).find(control => control.willValidate
        && (!control.validity.valid || (control.required && !control.value.trim())));
    if (!field) return null;
    const label = fieldLabel(field);
    if (field.validity.valueMissing || (field.required && !field.value.trim())) {
        const select = field.tagName === 'SELECT';
        return feedback(field, select ? `Válassz értéket a „${label}” mezőben.` : `Töltsd ki a „${label}” mezőt.`);
    }
    return feedback(field, `„${label}” – ${field.validationMessage}`);
}

export function describeCurriculumError(message, form) {
    const match = /^(\$\.items\[\d+\](?:\.(?:lessons|exercises)\[\d+\])*)(?:\.([\w.]+))?:\s*(.+)$/s.exec(message);
    if (!match || !form) return { message };
    const [, path, fieldPath, detail] = match;
    const item = form.querySelector(`[data-curriculum-item="${path}"]`);
    if (!item) return { message };

    const field = Array.from(item.querySelectorAll('[data-curriculum-field]')).find(control => {
        const key = control.dataset.curriculumField;
        return control.closest(itemSelector) === item && (fieldPath === key || detail.endsWith(`: ${key}`));
    });
    if (!field) return feedback(item, detail);
    const readableDetail = detail.endsWith(`: ${field.dataset.curriculumField}`)
        ? detail.slice(0, detail.lastIndexOf(': ')) : detail;
    return feedback(field, `„${fieldLabel(field)}” – ${readableDetail}`);
}
