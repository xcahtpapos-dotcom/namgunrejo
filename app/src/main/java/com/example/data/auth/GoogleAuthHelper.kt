package com.example.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.Firebase
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val MIN_GMS_CREDENTIAL_MANAGER_VERSION = 230815045

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal fun FirebaseAuth.authStateFlow(): Flow<FirebaseUser?> = callbackFlow {
    val listener = FirebaseAuth.AuthStateListener { auth ->
        trySend(auth.currentUser)
    }
    addAuthStateListener(listener)
    awaitClose { removeAuthStateListener(listener) }
}

private suspend fun isDeletedUserInFirestore(context: Context, uid: String): Boolean {
    if (uid.isBlank()) return false
    return try {
        val db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
        val docRef = db.collection("deleted_users").document(uid)
        try {
            docRef.get(Source.SERVER).await().exists()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            docRef.get().await().exists()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

private suspend fun revokeDeletedSession(credentialManager: CredentialManager) {
    withContext(NonCancellable) {
        try {
            credentialManager.clearCredentialState(ClearCredentialStateRequest())
        } catch (_: Exception) {
        }
        Firebase.auth.signOut()
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope
) {
    val existingUser = Firebase.auth.currentUser
    if (existingUser != null) {
        scope.launch {
            if (isDeletedUserInFirestore(context, existingUser.uid)) {
                revokeDeletedSession(credentialManager)
                onUnauthenticated()
            } else {
                onAuthSuccess()
            }
        }
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    if (clientId.isBlank()) {
        onUnauthenticated()
        return
    }
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()
    val credentialContext: Context = context.findActivity() ?: context
    scope.launch {
        try {
            val cred = credentialManager.getCredential(credentialContext, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                val signedInUid = Firebase.auth.currentUser?.uid.orEmpty()
                if (isDeletedUserInFirestore(context, signedInUid)) {
                    revokeDeletedSession(credentialManager)
                    onUnauthenticated()
                } else {
                    onAuthSuccess()
                }
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: () -> Unit = {}
) {
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Konfigurasi Google Sign-In belum tersedia.")
        return
    }
    if (clientId.isBlank()) {
        onAuthError("Konfigurasi Web Client ID Google belum tersedia.")
        return
    }
    val activity = context.findActivity()
    if (activity == null) {
        onAuthError("Konteks Activity tidak tersedia untuk masuk dengan Google.")
        return
    }
    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()
    scope.launch {
        try {
            val cred = credentialManager.getCredential(activity, request).credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                val signedInUid = Firebase.auth.currentUser?.uid.orEmpty()
                if (isDeletedUserInFirestore(context, signedInUid)) {
                    revokeDeletedSession(credentialManager)
                    onAuthError("Akun Anda telah dihapus oleh Administrator dan tidak dapat masuk lagi.")
                } else {
                    onAuthSuccess()
                }
            } else {
                onAuthError("Tipe kredensial Google tidak dikenali.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            Log.w("Auth", "Google Sign-In flow cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: NoCredentialException) {
            Log.w("Auth", "No Google credentials available: ${e.errorMessage}", e)
            onAuthError("Tidak ada akun Google yang tersedia di perangkat ini. Pastikan perangkat sudah login akun Google dan terhubung ke internet.")
        } catch (e: GetCredentialProviderConfigurationException) {
            Log.e("Auth", "Google Sign-In provider configuration error: ${e.errorMessage}", e)
            val availability = GoogleApiAvailability.getInstance()
            val gmsStatus = availability.isGooglePlayServicesAvailable(activity, MIN_GMS_CREDENTIAL_MANAGER_VERSION)
            val message = when (gmsStatus) {
                ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> {
                    availability.getErrorDialog(activity, gmsStatus, 9001)?.show()
                    "Layanan Google Play di HP Anda perlu diperbarui agar Login Google dapat digunakan. Silakan perbarui Google Play Services atau login dengan No. HP / Kata Sandi."
                }
                ConnectionResult.SERVICE_DISABLED -> {
                    availability.getErrorDialog(activity, gmsStatus, 9001)?.show()
                    "Layanan Google Play sedang nonaktif di HP Anda. Aktifkan Google Play Services di Setelan atau login dengan No. HP / Kata Sandi."
                }
                ConnectionResult.SERVICE_MISSING -> {
                    "Perangkat ini tidak memiliki Layanan Google Play yang didukung untuk Login Google. Silakan gunakan login Email / No. HP + Kata Sandi."
                }
                ConnectionResult.SERVICE_UPDATING -> {
                    "Layanan Google Play sedang diperbarui. Tunggu beberapa saat lalu coba lagi."
                }
                else -> {
                    if (availability.isUserResolvableError(gmsStatus)) {
                        availability.getErrorDialog(activity, gmsStatus, 9001)?.show()
                    }
                    "Provider Login Google tidak tersedia di perangkat ini (status Play Services: ${availability.getErrorString(gmsStatus)}). Gunakan login Email / No. HP + Kata Sandi."
                }
            }
            onAuthError(message)
        } catch (e: GetCredentialInterruptedException) {
            Log.w("Auth", "Google Sign-In interrupted: ${e.errorMessage}", e)
            onAuthError("Proses masuk dengan Google terganggu. Silakan coba lagi.")
        } catch (e: GetCredentialException) {
            Log.e("Auth", "Google Credential Manager error [${e.type}]: ${e.errorMessage}", e)
            val raw = (e.errorMessage ?: e.localizedMessage ?: e.type).toString()
            val friendly = when {
                raw.contains("denied", ignoreCase = true) ->
                    "Akses akun Google ditolak atau belum disetujui. Pastikan izin akun Google diberikan atau masuk dengan No. HP / Kata Sandi."
                raw.contains("network", ignoreCase = true) ->
                    "Koneksi internet bermasalah. Pastikan perangkat terhubung ke internet."
                else -> "Gagal masuk dengan Google: ${raw.ifBlank { "Silakan coba lagi." }}"
            }
            onAuthError(friendly)
        } catch (e: GoogleIdTokenParsingException) {
            Log.e("Auth", "Failed parsing Google ID token", e)
            onAuthError("Token akun Google tidak valid.")
        } catch (e: FirebaseNetworkException) {
            Log.e("Auth", "Network error during Google Sign-In", e)
            onAuthError("Koneksi internet bermasalah. Pastikan perangkat terhubung ke internet.")
        } catch (e: FirebaseAuthException) {
            Log.e("Auth", "Firebase Auth error during Google Sign-In [${e.errorCode}]", e)
            val friendly = when {
                e.errorCode == "ERROR_USER_DISABLED" ->
                    "Akun ini sedang dinonaktifkan. Hubungi Administrator Desa."
                (e.localizedMessage ?: "").contains("denied", ignoreCase = true) ->
                    "Akses masuk Google ditolak. Silakan coba akun Google lain atau masuk dengan No. HP / Kata Sandi."
                else -> "Autentikasi Google gagal (${e.errorCode}): ${e.localizedMessage ?: "Periksa konfigurasi Firebase Auth."}"
            }
            onAuthError(friendly)
        } catch (e: Exception) {
            Log.e("Auth", "Google Sign-In failed", e)
            val raw = e.localizedMessage.orEmpty()
            val friendly = if (raw.contains("denied", ignoreCase = true)) {
                "Akses akun ditolak. Silakan coba lagi atau gunakan No. HP / Kata Sandi."
            } else {
                raw.ifBlank { "Gagal masuk dengan akun Google" }
            }
            onAuthError(friendly)
        }
    }
}

fun signOutGoogle(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
