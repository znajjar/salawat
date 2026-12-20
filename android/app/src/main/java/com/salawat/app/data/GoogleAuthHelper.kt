package com.salawat.app.data

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.salawat.app.BuildConfig

sealed class GoogleSignInResult {
    data class Success(val idToken: String) : GoogleSignInResult()
    data class Error(val message: String) : GoogleSignInResult()
}

object GoogleAuthHelper {
    suspend fun signIn(
        context: Context,
        webClientIdOverride: String? = null
    ): GoogleSignInResult {
        val webClientId = webClientIdOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
        if (webClientId.isEmpty()) {
            return GoogleSignInResult.Error(
                "Google Web Client ID is not configured on the server or in android/local.properties. See README.md for Google OAuth setup."
            )
        }

        return try {
            val credentialManager = CredentialManager.create(context)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setServerClientId(webClientId)
                .setFilterByAuthorizedAccounts(false)
                .setAutoSelectEnabled(false)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val result = credentialManager.getCredential(
                request = request,
                context = context
            )
            val credential = GoogleIdTokenCredential.createFrom(result.credential.data)
            GoogleSignInResult.Success(credential.idToken)
        } catch (_: GetCredentialCancellationException) {
            GoogleSignInResult.Error("Google sign-in was cancelled.")
        } catch (_: NoCredentialException) {
            GoogleSignInResult.Error(
                "No Google account available on this device/emulator, or OAuth client SHA-1 does not match."
            )
        } catch (e: GetCredentialException) {
            GoogleSignInResult.Error(e.errorMessage?.toString() ?: e.message ?: "Google sign-in failed.")
        } catch (e: Exception) {
            GoogleSignInResult.Error(e.message ?: "Google sign-in failed.")
        }
    }
}
