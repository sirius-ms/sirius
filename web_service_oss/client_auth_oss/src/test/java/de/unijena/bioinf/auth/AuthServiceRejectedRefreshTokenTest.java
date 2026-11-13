/*
 *
 *  This file is part of the SIRIUS library for analyzing MS and MS/MS data
 *
 *  Copyright (C) 2026 Bright Giant GmbH
 *
 *  This library is free software; you can redistribute it and/or
 *  modify it under the terms of the GNU Lesser General Public
 *  License as published by the Free Software Foundation; either
 *  version 3 of the License, or (at your option) any later version.
 *
 *  This library is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *  Lesser General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License along with SIRIUS.
 *  If not, see <https://www.gnu.org/licenses/lgpl-3.0.txt>
 */

package de.unijena.bioinf.auth;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.github.scribejava.apis.openid.OpenIdOAuth2AccessToken;
import com.github.scribejava.core.model.OAuth2AccessTokenErrorResponse;
import com.github.scribejava.core.model.Response;
import com.github.scribejava.core.oauth.OAuth20Service;
import com.github.scribejava.core.oauth2.OAuth2Error;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * The auth server answers a refresh with a dead refresh token by {@code invalid_grant}, which scribejava throws as
 * an unchecked {@link OAuth2AccessTokenErrorResponse}. It used to escape {@link AuthService#isLoggedIn()}, which the
 * REST service's authentication filter calls on every request: each request then failed with a 500 and retried the
 * dead token, so neither logout nor the GUI's token refresh button could recover.
 */
public class AuthServiceRejectedRefreshTokenTest {

    private OAuth20Service oauth;
    private AuthService auth;
    /** the refresh token each post-refresh hook call saw */
    private final List<String> hookCalls = new ArrayList<>();

    @BeforeEach
    void loggedInWithExpiredAccessToken() throws Exception {
        oauth = mock(OAuth20Service.class);
        // an access token inside AuthService's minimum lifetime, so the next use must refresh it
        when(oauth.refreshAccessToken(eq("rt-1"), anyString())).thenReturn(token(60_000, "rt-2"));
        auth = new AuthService(oauth, null, it -> hookCalls.add(it.getRefreshToken()));
        auth.login("rt-1");
        hookCalls.clear();
        assertTrue(auth.needsRefresh(), "fixture: the access token must need a refresh");
    }

    @Test
    void rejectedRefreshTokenMeansLoggedOutInsteadOfThrowing() throws Exception {
        rejectRt2With(OAuth2Error.INVALID_GRANT);

        assertFalse(auth.isLoggedIn());
    }

    @Test
    void rejectedRefreshTokenIsDiscardedAndNotRetried() throws Exception {
        rejectRt2With(OAuth2Error.INVALID_GRANT);

        auth.isLoggedIn();
        auth.isLoggedIn();

        assertNull(auth.getRefreshToken());
        assertEquals(Collections.singletonList(null), hookCalls, "the hooks must learn once that the token is gone, so its file is cleared");
        verify(oauth, times(1)).refreshAccessToken(eq("rt-2"), anyString());
    }

    @Test
    void forcedRefreshWithRejectedTokenThrowsLoginException() throws Exception {
        rejectRt2With(OAuth2Error.INVALID_GRANT);

        assertThrows(LoginException.class, () -> auth.refreshIfNeeded(true));
        assertNull(auth.getRefreshToken());
    }

    @Test
    void getTokenIsEmptyWhenRefreshTokenIsRejected() throws Exception {
        rejectRt2With(OAuth2Error.INVALID_GRANT);

        assertTrue(auth.getToken().isEmpty());
    }

    /** an outage of the auth server says nothing about the refresh token, so it must survive for a later retry */
    @Test
    void otherAuthServerErrorsKeepTheRefreshToken() throws Exception {
        rejectRt2With(OAuth2Error.TEMPORARILY_UNAVAILABLE);

        assertFalse(auth.isLoggedIn());
        assertThrows(LoginException.class, () -> auth.refreshIfNeeded(true));
        assertEquals("rt-2", auth.getRefreshToken());
        assertTrue(hookCalls.isEmpty());
    }

    private void rejectRt2With(OAuth2Error error) throws Exception {
        when(oauth.refreshAccessToken(eq("rt-2"), anyString())).thenThrow(errorResponse(error));
    }

    private static OAuth2AccessTokenErrorResponse errorResponse(OAuth2Error error) throws Exception {
        String body = "{\"error\":\"" + error.getErrorString() + "\",\"error_description\":\"Unknown or invalid refresh token.\"}";
        return new OAuth2AccessTokenErrorResponse(error, "Unknown or invalid refresh token.", null,
                new Response(error == OAuth2Error.INVALID_GRANT ? 403 : 503, "", Map.of(), body));
    }

    private static OpenIdOAuth2AccessToken token(long expiresInMillis, String refreshToken) {
        String accessToken = JWT.create()
                .withExpiresAt(new Date(System.currentTimeMillis() + expiresInMillis))
                .sign(Algorithm.HMAC256("test-secret"));
        return new OpenIdOAuth2AccessToken(accessToken, "Bearer", (int) (expiresInMillis / 1000), refreshToken,
                null, null, "{}");
    }
}
