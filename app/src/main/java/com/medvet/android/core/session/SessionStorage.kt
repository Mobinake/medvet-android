package com.medvet.android.core.session

data class StoredSession(
    val accessToken: String,
    val refreshToken: String,
    val userJson: String,
)

interface SessionStorage {
    suspend fun read(): StoredSession?

    suspend fun write(session: StoredSession)

    suspend fun updateTokens(session: StoredSession)

    suspend fun clearStored()
}

interface SessionCleaner {
    suspend fun clearStored()
}
