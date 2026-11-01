// Keep in sync with img-src in nginx.conf. No wildcard domains or insecure remote URLs.
export const IMAGE_HOSTS = new Set([
    'res.cloudinary.com', 'cdn.discordapp.com',
    'lh3.googleusercontent.com', 'lh4.googleusercontent.com',
    'lh5.googleusercontent.com', 'lh6.googleusercontent.com',
    'placehold.co', 'upload.wikimedia.org', 'assets-global.website-files.com',
]);

export function safeImageUrl(value) {
    if (typeof value !== 'string' || !value || value.length > 4096 || [...value].some(char => char === '\\' || char.charCodeAt(0) <= 32 || char.charCodeAt(0) === 127)) return null;
    // Root-relative static content only; URL parser normalization must not turn a path into an authority.
    if (value.startsWith('/') && !value.startsWith('//')) return value;
    try {
        const url = new URL(value);
        if (url.protocol !== 'https:' || url.username || url.password || url.port || !IMAGE_HOSTS.has(url.hostname)) return null;
        return url.href;
    } catch { return null; }
}
