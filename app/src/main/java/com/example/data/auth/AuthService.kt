package com.example.data.auth

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.remote.FirestoreDesaRepository
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.auth
import com.google.firebase.auth.userProfileChangeRequest
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

data class CreatedAdminAuth(
    val uid: String,
    val authEmail: String,
    val fullName: String,
    val phone: String
)

/**
 * Helper for Firebase authentication operations:
 * - Email / Name / Phone + Password sign-in (with exact-key login_aliases lookup)
 * - Phone + Password registration
 * - Admin-initiated account creation via secondary FirebaseApp
 * - Session inspection and sign-out
 */
object AuthService {
    private const val TAG = "AuthService"
    private const val SYNTHETIC_EMAIL_DOMAIN = "warga.desaukir.id"
    private const val ADMIN_CREATOR_APP_NAME = "DesaUkirAdminCreator"

    fun currentUid(): String? = try {
        Firebase.auth.currentUser?.uid
    } catch (e: Exception) {
        Log.w(TAG, "Unable to read Firebase current user: ${e.message}")
        null
    }

    fun buildSyntheticEmail(phone: String): String {
        val digits = FirestoreDesaRepository.normalizePhoneDigits(phone)
        return "$digits@$SYNTHETIC_EMAIL_DOMAIN"
    }

    suspend fun createAdminAuthAccount(
        context: Context,
        fullName: String,
        phone: String,
        email: String,
        password: String
    ): Result<CreatedAdminAuth> {
        val cleanName = fullName.trim().take(120)
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Nama lengkap wajib diisi."))
        }
        val phoneDigits = FirestoreDesaRepository.normalizePhoneDigits(phone)
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() && phoneDigits.length < 8) {
            return Result.failure(IllegalArgumentException("Isi No. HP (min. 8 digit) atau email yang valid."))
        }
        if (cleanEmail.isNotBlank() && !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Format email tidak valid."))
        }
        if (password.length < 6) {
            return Result.failure(IllegalArgumentException("Kata sandi minimal 6 karakter."))
        }

        val resolvedAuthEmail = cleanEmail.ifBlank { "$phoneDigits@$SYNTHETIC_EMAIL_DOMAIN" }
        val secondaryAuth = try {
            val appCtx = context.applicationContext
            val existingApp = FirebaseApp.getApps(appCtx).firstOrNull { it.name == ADMIN_CREATOR_APP_NAME }
            val secondaryApp = existingApp ?: FirebaseApp.initializeApp(
                appCtx,
                FirebaseApp.getInstance().options,
                ADMIN_CREATOR_APP_NAME
            )
            FirebaseAuth.getInstance(secondaryApp)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("Gagal menyiapkan layanan pembuatan akun admin.", e))
        }

        return try {
            val authResult = secondaryAuth
                .createUserWithEmailAndPassword(resolvedAuthEmail, password)
                .await()
            val newUser = authResult.user
                ?: return Result.failure(IllegalStateException("Gagal membuat akun Firebase Auth."))
            try {
                newUser.updateProfile(
                    userProfileChangeRequest {
                        displayName = cleanName
                    }
                ).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Non-fatal displayName update error for admin: ${e.message}")
            }
            val uid = newUser.uid
            secondaryAuth.signOut()
            Result.success(
                CreatedAdminAuth(
                    uid = uid,
                    authEmail = resolvedAuthEmail,
                    fullName = cleanName,
                    phone = phone.trim().take(30)
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            try {
                secondaryAuth.signOut()
            } catch (_: Exception) {
            }
            val msg = when (e) {
                is FirebaseAuthUserCollisionException ->
                    "Email atau No. HP tersebut sudah terdaftar di sistem."
                else -> mapAuthExceptionToIndonesian(e, isRegistration = true)
            }
            Result.failure(IllegalStateException(msg, e))
        }
    }

    suspend fun createPrimaryAdminAccount(
        context: Context,
        fullName: String,
        phone: String,
        email: String,
        address: String,
        password: String
    ): Result<Unit> {
        val cleanName = fullName.trim().take(120)
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Nama lengkap wajib diisi."))
        }
        val phoneDigits = FirestoreDesaRepository.normalizePhoneDigits(phone)
        val cleanEmail = email.trim().lowercase()
        if (cleanEmail.isBlank() && phoneDigits.length < 8) {
            return Result.failure(IllegalArgumentException("Isi No. HP (min. 8 digit) atau email yang valid."))
        }
        if (cleanEmail.isNotBlank() && !cleanEmail.contains("@")) {
            return Result.failure(IllegalArgumentException("Format email tidak valid."))
        }
        if (password.length < 6) {
            return Result.failure(IllegalArgumentException("Kata sandi minimal 6 karakter."))
        }

        val resolvedAuthEmail = cleanEmail.ifBlank { "$phoneDigits@$SYNTHETIC_EMAIL_DOMAIN" }
        val appCtx = context.applicationContext
        val secondaryApp = try {
            val existingApp = FirebaseApp.getApps(appCtx).firstOrNull { it.name == ADMIN_CREATOR_APP_NAME }
            existingApp ?: FirebaseApp.initializeApp(
                appCtx,
                FirebaseApp.getInstance().options,
                ADMIN_CREATOR_APP_NAME
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("Gagal menyiapkan layanan pembuatan Admin Utama.", e))
        }

        val secondaryAuth = FirebaseAuth.getInstance(secondaryApp)
        val secondaryDb = FirebaseFirestore.getInstance(
            secondaryApp,
            appCtx.getString(R.string.firestore_database_id)
        )

        return try {
            val authResult = secondaryAuth
                .createUserWithEmailAndPassword(resolvedAuthEmail, password)
                .await()
            val newUser = authResult.user
                ?: return Result.failure(IllegalStateException("Gagal membuat akun Firebase Auth."))

            try {
                newUser.updateProfile(
                    userProfileChangeRequest {
                        displayName = cleanName
                    }
                ).await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Non-fatal displayName update error for primary admin: ${e.message}")
            }

            val setupRes = FirestoreDesaRepository(secondaryDb, secondaryAuth)
                .commitFirstPrimaryAdminSetup(
                    authEmail = resolvedAuthEmail,
                    fullName = cleanName,
                    phone = phone.trim().take(30),
                    address = address
                )

            if (setupRes.isFailure) {
                try {
                    newUser.delete().await()
                } catch (delErr: CancellationException) {
                    throw delErr
                } catch (_: Exception) {
                }
                try {
                    secondaryAuth.signOut()
                } catch (_: Exception) {
                }
                val err = setupRes.exceptionOrNull()
                val errMsg = if (err?.message?.contains("PERMISSION_DENIED", ignoreCase = true) == true) {
                    "Akun Admin Utama sudah pernah dibuat dan terkunci permanen. Silakan masuk menggunakan akun Admin Utama yang sudah ada."
                } else {
                    err?.message ?: "Gagal menyimpan akun Admin Utama."
                }
                return Result.failure(IllegalStateException(errMsg, err))
            }

            secondaryAuth.signOut()
            Firebase.auth.signInWithEmailAndPassword(resolvedAuthEmail, password).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            try {
                secondaryAuth.signOut()
            } catch (_: Exception) {
            }
            val msg = when (e) {
                is FirebaseAuthUserCollisionException ->
                    "Email atau No. HP tersebut sudah terdaftar di sistem."
                else -> mapAuthExceptionToIndonesian(e, isRegistration = true)
            }
            Result.failure(IllegalStateException(msg, e))
        }
    }

    suspend fun registerWithPhoneAndPassword(
        context: Context,
        fullName: String,
        phone: String,
        password: String
    ): Result<Unit> {
        val cleanName = fullName.trim().replace(Regex("\\s+"), " ").take(120)
        val nameSlug = FirestoreDesaRepository.normalizeNameSlug(cleanName)
        if (cleanName.length < 2 || nameSlug.isBlank()) {
            return Result.failure(IllegalArgumentException("Nama lengkap wajib diisi (minimal 2 karakter)."))
        }
        val phoneDigits = FirestoreDesaRepository.normalizePhoneDigits(phone)
        if (phoneDigits.length < 8) {
            return Result.failure(IllegalArgumentException("Nomor HP tidak valid (minimal 8 digit)."))
        }
        if (password.length < 6) {
            return Result.failure(IllegalArgumentException("Kata sandi minimal 6 karakter."))
        }

        val db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
        val nameAliasId = "name_$nameSlug".take(128)
        val phoneAliasId = "phone_$phoneDigits".take(128)

        try {
            val existingNameSnap = db.collection("login_aliases").document(nameAliasId).get().await()
            if (existingNameSnap.exists()) {
                return Result.failure(
                    IllegalStateException(
                        "Nama \"$cleanName\" sudah terdaftar oleh pengguna lain. Gunakan nama lengkap berbeda agar akun dan data tidak tertukar."
                    )
                )
            }
            val existingPhoneSnap = db.collection("login_aliases").document(phoneAliasId).get().await()
            if (existingPhoneSnap.exists()) {
                return Result.failure(
                    IllegalStateException(
                        "Nomor HP tersebut sudah terdaftar. Silakan masuk atau gunakan nomor lain."
                    )
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed checking registration name/phone uniqueness", e)
            return Result.failure(
                IllegalStateException("Gagal memeriksa ketersediaan nama dan nomor HP. Periksa koneksi internet Anda.", e)
            )
        }

        val syntheticEmail = "$phoneDigits@$SYNTHETIC_EMAIL_DOMAIN"
        return try {
            val authResult = Firebase.auth
                .createUserWithEmailAndPassword(syntheticEmail, password)
                .await()

            val newUser = authResult.user
            if (newUser != null) {
                try {
                    db.collection("login_aliases").document(nameAliasId).set(
                        mapOf(
                            "userId" to newUser.uid,
                            "authEmail" to syntheticEmail,
                            "updatedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                        )
                    ).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (aliasErr: Exception) {
                    // Roll back newly created Auth user if concurrent registration claimed this name first
                    try {
                        newUser.delete().await()
                    } catch (delErr: CancellationException) {
                        throw delErr
                    } catch (_: Exception) {
                    }
                    logout()
                    return Result.failure(
                        IllegalStateException(
                            "Nama \"$cleanName\" baru saja didaftarkan pengguna lain. Gunakan nama lengkap yang berbeda agar akun tidak tertukar.",
                            aliasErr
                        )
                    )
                }

                try {
                    newUser.updateProfile(
                        userProfileChangeRequest {
                            displayName = cleanName
                        }
                    ).await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Non-fatal displayName update error: ${e.message}")
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(mapAuthExceptionToIndonesian(e, isRegistration = true), e))
        }
    }

    suspend fun signInWithIdentifierAndPassword(
        context: Context,
        identifier: String,
        password: String
    ): Result<Unit> {
        val rawId = identifier.trim()
        if (rawId.isBlank()) {
            return Result.failure(IllegalArgumentException("Masukkan email, nama lengkap, atau no. telepon."))
        }
        if (password.isBlank()) {
            return Result.failure(IllegalArgumentException("Kata sandi wajib diisi."))
        }

        val db = FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )

        val resolvedEmail: String = try {
            when {
                rawId.contains("@") -> rawId.lowercase()
                isPhoneIdentifier(rawId) -> {
                    val digits = FirestoreDesaRepository.normalizePhoneDigits(rawId)
                    if (digits.length < 6) {
                        return Result.failure(IllegalArgumentException("Format nomor telepon tidak valid."))
                    }
                    val aliasSnap = try {
                        db.collection("login_aliases").document("phone_$digits".take(128)).get().await()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Phone alias lookup error: ${e.message}")
                        null
                    }
                    val aliasEmail = aliasSnap?.getString("authEmail")?.trim().orEmpty()
                    if (aliasEmail.isNotBlank()) aliasEmail else "$digits@$SYNTHETIC_EMAIL_DOMAIN"
                }
                else -> {
                    val slug = FirestoreDesaRepository.normalizeNameSlug(rawId)
                    if (slug.isBlank()) {
                        return Result.failure(IllegalArgumentException("Masukkan email, nama, atau nomor telepon yang valid."))
                    }
                    val aliasSnap = db.collection("login_aliases").document("name_$slug".take(128)).get().await()
                    val aliasEmail = aliasSnap.getString("authEmail")?.trim().orEmpty()
                    if (!aliasSnap.exists() || aliasEmail.isBlank()) {
                        return Result.failure(
                            IllegalStateException("Akun dengan nama \"$rawId\" tidak ditemukan. Coba gunakan No. HP atau email.")
                        )
                    }
                    aliasEmail
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed resolving login identifier", e)
            return Result.failure(
                IllegalStateException("Gagal memeriksa data akun. Periksa koneksi internet Anda.", e)
            )
        }

        return try {
            Firebase.auth.signInWithEmailAndPassword(resolvedEmail, password).await()
            val signedInUid = Firebase.auth.currentUser?.uid.orEmpty()
            if (signedInUid.isNotBlank() && isUserDeleted(db, signedInUid)) {
                Firebase.auth.signOut()
                return Result.failure(
                    IllegalStateException("Akun Anda telah dihapus oleh Administrator dan tidak dapat masuk lagi.")
                )
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(IllegalStateException(mapAuthExceptionToIndonesian(e, isRegistration = false), e))
        }
    }

    private suspend fun isUserDeleted(db: FirebaseFirestore, uid: String): Boolean {
        val docRef = db.collection("deleted_users").document(uid)
        return try {
            docRef.get(Source.SERVER).await().exists()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            try {
                docRef.get().await().exists()
            } catch (e2: CancellationException) {
                throw e2
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun isPhoneIdentifier(raw: String): Boolean {
        val digits = raw.filter { it.isDigit() }
        return digits.length >= 6 && raw.matches(Regex("^[+0-9\\s()\\-]+$"))
    }

    private fun mapAuthExceptionToIndonesian(e: Exception, isRegistration: Boolean): String {
        return when (e) {
            is FirebaseAuthUserCollisionException ->
                "Nomor HP tersebut sudah terdaftar. Silakan masuk menggunakan kata sandi atau akun Google."
            is FirebaseAuthWeakPasswordException ->
                "Kata sandi terlalu lemah. Gunakan minimal 6 karakter."
            is FirebaseAuthInvalidUserException ->
                "Akun belum terdaftar. Silakan daftar terlebih dahulu atau masuk dengan Google."
            is FirebaseAuthInvalidCredentialsException -> {
                if (isRegistration) {
                    "Format nomor HP atau kata sandi tidak valid."
                } else {
                    "Kata sandi salah atau akun ini terdaftar via Google. Periksa sandi atau klik Masuk dengan Google."
                }
            }
            is FirebaseTooManyRequestsException ->
                "Terlalu banyak percobaan login. Silakan tunggu beberapa menit sebelum mencoba lagi."
            is FirebaseNetworkException ->
                "Koneksi internet bermasalah. Pastikan perangkat terhubung ke internet."
            is FirebaseAuthException -> when (e.errorCode) {
                "ERROR_OPERATION_NOT_ALLOWED" ->
                    "Login Email/Password belum aktif di Firebase Console."
                else -> e.localizedMessage ?: "Autentikasi gagal (${e.errorCode})."
            }
            else -> e.localizedMessage ?: if (isRegistration) "Pendaftaran gagal." else "Gagal masuk ke akun."
        }
    }

    fun logout() {
        try {
            Firebase.auth.signOut()
        } catch (e: Exception) {
            Log.w(TAG, "Firebase signOut error: ${e.message}")
        }
    }
}
