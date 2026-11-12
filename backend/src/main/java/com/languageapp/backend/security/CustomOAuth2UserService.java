package com.languageapp.backend.security;

import com.languageapp.backend.service.AuditTrail;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.stereotype.Service;

@Slf4j @Service
public class CustomOAuth2UserService extends DefaultOAuth2UserService {
    private final FederatedIdentityService identities;
    private final OAuthLinkService links;
    private final AuditTrail auditTrail;
    public CustomOAuth2UserService(FederatedIdentityService identities, OAuthLinkService links, AuditTrail auditTrail,
            @org.springframework.beans.factory.annotation.Qualifier("oauthUserInfoClient") org.springframework.web.client.RestOperations client) {
        this.links=links;
        this.identities=identities;
        this.auditTrail=auditTrail;
        setRestOperations(client);
    }
    @Override
    public OAuth2User loadUser(OAuth2UserRequest request) throws OAuth2AuthenticationException {
        // This entry point follows the provider token exchange, so an arbitrary callback cannot create audit rows.
        Object context = request.getAdditionalParameters().get(OAuthLinkService.CONTEXT_KEY);
        String action = context instanceof OAuthLinkService.LinkContext ? "OAUTH_IDENTITY_LINKED" : "LOGIN_OAUTH";
        try {
            OAuth2User providerUser=super.loadUser(request);
            OAuthClaims claims=OAuthClaims.from(request,providerUser);
            if(context instanceof OAuthLinkService.LinkContext link)
                return new OAuthLinkVerifiedUser(providerUser,links.providerVerified(link,claims));
            return new FederatedOAuth2User(identities.bind(claims),providerUser);
        } catch (OAuth2AuthenticationException failure) {
            auditTrail.securityOutcome(null, action, null, false);
            throw failure;
        } catch (RuntimeException failure) {
            // Includes enrollment races/DB constraint failures; do not expose provider data or credentials.
            log.warn("OAuth2 sign-in could not complete.");
            auditTrail.securityOutcome(null, action, null, false);
            throw OAuthClaims.failure("identity_unavailable");
        }
    }
}
