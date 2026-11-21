const MAX_JSON_BYTES = 2_000_000;

export function validateJsonFile(file) {
    if (!file.name.toLowerCase().endsWith('.json') || file.size > MAX_JSON_BYTES) {
        throw new Error('Legfeljebb 2 MB méretű .json fájlt válassz.');
    }
}

export async function readJsonFile(file) {
    const contents = await new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(reader.result);
        reader.onerror = () => reject(new Error('Nem sikerült elolvasni a fájlt. Válaszd ki újra.'));
        reader.readAsText(file);
    });
    try {
        return JSON.parse(contents);
    } catch {
        throw new Error('A fájl nem érvényes JSON.');
    }
}

export function downloadAdminJson(document, name) {
    const options = { type: 'application/json' };
    const formatted = new Blob([JSON.stringify(document, null, 2) + '\n'], options);
    const file = formatted.size > MAX_JSON_BYTES ? new Blob([JSON.stringify(document)], options) : formatted;
    if (file.size > MAX_JSON_BYTES) throw new Error('A letölthető JSON legfeljebb 2 MB lehet.');
    const url = URL.createObjectURL(file);
    const link = window.document.createElement('a');
    link.href = url;
    link.download = name;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 0);
}
