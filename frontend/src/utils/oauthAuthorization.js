const PROVIDERS = new Set(['google', 'discord']);
/** Public build-time origin, shared with backend callback configuration. */
export function oauthAuthorizationUrl(
    provider,
    configuredBase = import.meta.env.VITE_OAUTH_AUTHORIZATION_BASE_URL,
    browserOrigin = window.location.origin
) {
    if (!PROVIDERS.has(provider)) throw new Error('Unsupported OAuth provider');
    let base;
    try {
        base = new URL(configuredBase || browserOrigin);
    } catch {
        throw new Error('Invalid OAuth authorization origin');
    }
    const loopback = ['localhost', '127.0.0.1', '[::1]'].includes(base.hostname);
    if (
        (base.protocol !== 'https:' && !(base.protocol === 'http:' && loopback)) ||
        base.username ||
        base.password ||
        base.search ||
        base.hash ||
        base.pathname !== '/'
    ) {
        throw new Error('Invalid OAuth authorization origin');
    }
    return new URL(`/oauth2/authorization/${provider}`, base.origin).href;
}
