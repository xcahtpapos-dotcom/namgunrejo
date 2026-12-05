package com.example.data.remote

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

enum class OperationType(val value: String) {
    CREATE("create"),
    UPDATE("update"),
    DELETE("delete"),
    LIST("list"),
    GET("get"),
    WRITE("write")
}

fun handleFirestoreError(
    exception: Throwable,
    operationType: OperationType,
    path: String?
): String {
    val causes = generateSequence(exception) { it.cause }
    val rootError = causes.firstOrNull { it is FirebaseFirestoreException }
        ?: causes.firstOrNull { it !is CancellationException }
        ?: exception

    val currentUser = try {
        Firebase.auth.currentUser
    } catch (_: Exception) {
        null
    }

    val providerInfoList = currentUser?.providerData?.map { provider ->
        JSONObject().apply {
            put("providerId", provider.providerId)
            put("email", provider.email)
        }
    } ?: emptyList()

    val authInfoJson = JSONObject().apply {
        put("userId", currentUser?.uid)
        put("email", currentUser?.email)
        put("emailVerified", currentUser?.isEmailVerified)
        put("tenantId", currentUser?.tenantId)
        put("providerInfo", JSONArray(providerInfoList))
    }

    val errorInfoJson = JSONObject().apply {
        put("error", rootError.message ?: rootError.toString())
        put("operationType", operationType.value)
        put("path", path)
        put("authInfo", authInfoJson)
    }

    val jsonString = errorInfoJson.toString()
    Log.e("FirestoreError", "Firestore Error: $jsonString")
    return jsonString
}

fun unwrapFirestoreError(error: Throwable): Throwable {
    val firestoreError = generateSequence(error) { it.cause }
        .filterIsInstance<FirebaseFirestoreException>()
        .firstOrNull()
    if (firestoreError == null && error is CancellationException) {
        throw error
    }
    return firestoreError ?: error
}

fun friendlyFirestoreMessage(error: Throwable, fallback: String): String {
    val root = unwrapFirestoreError(error)
    if (root is FirebaseFirestoreException) {
        return when (root.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Akses data belum tersedia untuk akun ini. Silakan muat ulang atau masuk kembali."
            FirebaseFirestoreException.Code.UNAVAILABLE,
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                "Koneksi ke server sedang terganggu. Periksa jaringan internet Anda."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "Sesi akun berakhir. Silakan masuk kembali."
            else -> root.localizedMessage ?: fallback
        }
    }
    val rawMsg = root.message.orEmpty()
    if (rawMsg.contains("PERMISSION_DENIED", ignoreCase = true) ||
        rawMsg.contains("access_denied", ignoreCase = true) ||
        rawMsg.contains("denied", ignoreCase = true)
    ) {
        return "Akses akun belum diizinkan untuk operasi ini. Silakan muat ulang atau masuk kembali."
    }
    return rawMsg.ifBlank { fallback }
}

