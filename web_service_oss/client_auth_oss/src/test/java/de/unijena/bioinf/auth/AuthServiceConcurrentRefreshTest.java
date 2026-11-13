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
import com.github.scribejava.core.oauth.OAuth20Service;
import org.junit.jupiter.api.Test;

import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link AuthService#needsLogin()} checks the access token under the read lock and refreshes under the write lock.
 * When the access token has expired, e.g. after the application was idle, several requests arrive at once: all of
 * them see the expired token, then queue for the write lock. Each one used to refresh again once it got the lock,
 * so a single expiry rotated the refresh token once per waiting request.
 */
public class AuthServiceConcurrentRefreshTest {

    /**
     * The state a waiting request finds when it finally holds the write lock: another request has already
     * refreshed, so the access token is fresh again.
     */
    @Test
    void aRequestThatWaitedForTheLockDoesNotRefreshAgain() throws Exception {
        OAuth20Service oauth = mock(OAuth20Service.class);
        when(oauth.refreshAccessToken(eq("rt-1"), anyString())).thenReturn(token(3_600_000, "rt-2"));
        AuthService auth = new AuthService(oauth, null);
        auth.login("rt-1");

        assertTrue(auth.isRefreshTokenValid());

        verify(oauth, times(1)).refreshAccessToken(anyString(), anyString());
        verify(oauth, never()).refreshAccessToken(eq("rt-2"), anyString());
        assertEquals("rt-2", auth.getRefreshToken());
    }

    private static OpenIdOAuth2AccessToken token(long expiresInMillis, String refreshToken) {
        String accessToken = JWT.create()
                .withExpiresAt(new Date(System.currentTimeMillis() + expiresInMillis))
                .sign(Algorithm.HMAC256("test-secret"));
        return new OpenIdOAuth2AccessToken(accessToken, "Bearer", (int) (expiresInMillis / 1000), refreshToken,
                null, null, "{}");
    }
}
