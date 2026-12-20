import { describe, it, expect } from 'vitest';
import { readFileSync } from 'node:fs';
import { URL as NodeURL } from 'node:url';
import { IMAGE_HOSTS, safeImageUrl } from './contentUrl';

describe('external content boundary', () => {
    it.each([...IMAGE_HOSTS])('accepts approved HTTPS image host %s', host => {
        expect(safeImageUrl(`https://${host}/image.png?q=1`)).toBe(`https://${host}/image.png?q=1`);
    });
    it.each([null, '', 1, '//evil.test/pixel', '/\\evil.test/x', 'https://res.cloudinary.com.evil.test/x',
        'https://evil.test/x', 'http://res.cloudinary.com/x', 'javascript:alert(1)',
        'data:image/svg+xml,evil', 'blob:https://localhost/123', 'https://user@res.cloudinary.com/x',
        'https://res.cloudinary.com:8443/x', 'https://res.cloudinary.com./x',
        ' https://res.cloudinary.com/x', 'https://res.cloudinary.com/\nfoo'])('rejects unapproved URL %s', value => {
        expect(safeImageUrl(value)).toBeNull();
    });
    it('allows local paths without interpreting arbitrary relative URLs', () => {
        expect(safeImageUrl('/languageapp.svg')).toBe('/languageapp.svg');
        expect(safeImageUrl('relative.png')).toBeNull();
    });
    it('keeps the Nginx image host allowlist aligned with application filtering', () => {
        const config=readFileSync(new NodeURL('../../nginx.conf',import.meta.url),'utf8');
        const img=config.match(/img-src ([^;]+);/)[1];
        expect(new Set([...img.matchAll(/https:\/\/([^ ]+)/g)].map(match=>match[1]))).toEqual(IMAGE_HOSTS);
        expect(config).toContain("script-src 'self'; script-src-attr 'none'");
        expect(config).toContain("connect-src 'self'");
        expect(config).toContain('add_header Referrer-Policy "no-referrer" always');
        expect(config).toContain('add_header X-Content-Type-Options "nosniff" always');
        expect(config).toContain("frame-ancestors 'none'");
        expect(config).not.toContain("script-src 'self' 'unsafe-inline'");
        expect(config).toContain('add_header Content-Security-Policy "default-src');
        expect(config).not.toContain('Content-Security-Policy-Report-Only');
    });
});
