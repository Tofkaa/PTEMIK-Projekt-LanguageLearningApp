// Keep in sync with img-src in nginx.conf. No wildcard domains or insecure remote URLs.
export const IMAGE_HOSTS = new Set([
    'res.cloudinary.com',
    'cdn.discordapp.com',
    'lh3.googleusercontent.com',
    'lh4.googleusercontent.com',
    'lh5.googleusercontent.com',
    'lh6.googleusercontent.com',
    'placehold.co',
    'upload.wikimedia.org',
    'assets-global.website-files.com',
]);

export function safeImageUrl(value) {
    if (
        typeof value !== 'string' ||
        !value ||
        value.length > 4096 ||
        [...value].some(char => char === '\\' || char.charCodeAt(0) <= 32 || char.charCodeAt(0) === 127)
    )
        return null;
    // Root-relative static content only; URL parser normalization must not turn a path into an authority.
    if (value.startsWith('/') && !value.startsWith('//')) return value;
    try {
        const url = new URL(value);
        if (url.protocol !== 'https:' || url.username || url.password || url.port || !IMAGE_HOSTS.has(url.hostname))
            return null;
        return url.href;
    } catch {
        return null;
    }
}

// Keep in sync with AudioRules and nginx media-src; no arbitrary remote media.
export function safeAudioUrl(value) {
    if (
        typeof value !== 'string' ||
        !value ||
        value.length > 4096 ||
        [...value].some(char => char === '\\' || char.charCodeAt(0) <= 32 || char.charCodeAt(0) === 127)
    )
        return null;
    try {
        const local = value.startsWith('/media/audio/') && !value.includes('%');
        const url = new URL(value, 'https://audio.invalid');
        if (url.hash || url.username || url.password || url.port) return null;
        if (
            local
                ? !url.pathname.startsWith('/media/audio/') || value.split('?')[0] !== url.pathname
                : url.protocol !== 'https:' || url.hostname !== 'res.cloudinary.com'
        )
            return null;
        if (!/\.(mp3|wav|ogg|m4a)$/i.test(url.pathname)) return null;
        return local ? value : url.href;
    } catch {
        return null;
    }
}
