import { describe, expect, it } from 'vitest';
import { oauthAuthorizationUrl } from './oauthAuthorization';
describe('OAuth public authorization origin', () => {
    it('uses the HTTPS frontdoor for both providers', () => {
        expect(oauthAuthorizationUrl('google', 'https://school.example')).toBe(
            'https://school.example/oauth2/authorization/google'
        );
        expect(oauthAuthorizationUrl('discord', 'https://school.example/')).toBe(
            'https://school.example/oauth2/authorization/discord'
        );
    });
    it('keeps explicitly selected loopback development callbacks compatible', () => {
        expect(oauthAuthorizationUrl('google', 'http://localhost:8080')).toBe(
            'http://localhost:8080/oauth2/authorization/google'
        );
        expect(oauthAuthorizationUrl('discord', 'http://127.0.0.1:8080')).toBe(
            'http://127.0.0.1:8080/oauth2/authorization/discord'
        );
    });
    it('defaults to the current origin without an embedded backend port', () => {
        expect(oauthAuthorizationUrl('google', '', 'https://language.example')).toBe(
            'https://language.example/oauth2/authorization/google'
        );
    });
    it('rejects unsafe or ambiguous origins and arbitrary providers without echoing configuration', () => {
        for (const origin of [
            'javascript:alert(1)',
            'http://public.example',
            'https://user:password@example.test',
            'https://example.test/path',
            'https://example.test/?token=value',
            'https://example.test/#value',
        ]) {
            expect(() => oauthAuthorizationUrl('google', origin)).toThrow('Invalid OAuth authorization origin');
        }
        expect(() => oauthAuthorizationUrl('../other', 'https://school.example')).toThrow('Unsupported OAuth provider');
    });
});
