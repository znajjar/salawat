package com.salawat.app.auth

import com.salawat.app.data.ApiClient

/**
 * Built-in Salawat authentication provider (`mode == "builtin"`).
 * Preserves the legacy `POST {serverUrl}/api/auth/google` and `POST {serverUrl}/api/auth/logout` flows.
 */
class BuiltinGoogleAuthProvider(
    private val apiClient: ApiClient = ApiClient()
) : AuthProvider {
    override val mode: String = AUTH_MODE_BUILTIN

    override suspend fun signInWithGoogleIdToken(
        serverUrl: String,
        config: AuthConfig,
        idToken: String
    ): AuthSignInResult {
        val response = apiClient.authGoogle(serverUrl, idToken)
        return AuthSignInResult(
            tokens = AuthTokens(
                accessToken = response.token,
                refreshToken = null,
                expiresAtMillis = null,
                providerMode = AUTH_MODE_BUILTIN
            ),
            user = response.user
        )
    }

    override suspend fun logout(
        serverUrl: String,
        config: AuthConfig,
        accessToken: String?,
        refreshToken: String?
    ) {
        if (!accessToken.isNullOrBlank()) {
            apiClient.logout(serverUrl, accessToken)
        }
    }
}
