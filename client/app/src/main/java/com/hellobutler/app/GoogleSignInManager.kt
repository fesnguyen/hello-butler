package com.hellobutler.app

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Opens the system Google account picker and extracts one ID token proof. */
class GoogleSignInManager(private val context: Context) {
    suspend fun getIdToken(): String? {
        if (BuildConfig.GOOGLE_SERVER_CLIENT_ID.isBlank()) return null
        return try {
            val option = GetGoogleIdOption.Builder()
                .setServerClientId(BuildConfig.GOOGLE_SERVER_CLIENT_ID)
                .setFilterByAuthorizedAccounts(false)
                .build()
            val result = CredentialManager.create(context).getCredential(
                context,
                GetCredentialRequest(listOf(option)),
            )
            val credential = GoogleIdTokenCredential.createFrom(result.credential.data)
            credential.idToken
        } catch (_: Exception) {
            null
        }
    }
}
