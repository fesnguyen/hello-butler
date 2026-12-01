// Converts a Google account picker result into the proof the backend verifies.
package com.hellobutler.app

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Opens Credential Manager with the current activity so Android can display its picker. */
class GoogleSignInManager(private val context: Context) {
    /** Return the selected ID proof, or null when the user dismisses the picker. */
    suspend fun getIdToken(): String? {
        val option = GetGoogleIdOption.Builder()
            .setServerClientId(BuildConfig.GOOGLE_SERVER_CLIENT_ID)
            .setFilterByAuthorizedAccounts(false)
            .build()
        return try {
            val credential = CredentialManager.create(context).getCredential(
                context,
                GetCredentialRequest(listOf(option)),
            ).credential
            check(
                credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL,
            ) { "Unexpected Google credential type" }
            GoogleIdTokenCredential.createFrom(credential.data).idToken
        } catch (_: GetCredentialCancellationException) {
            null
        }
    }
}
