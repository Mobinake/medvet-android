package com.medvet.android.data.local

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface LocalDataCleaner {
    suspend fun clearAll()
}

@Singleton
class RoomDataCleaner @Inject constructor(
    private val database: MedVetDatabase,
) : LocalDataCleaner {
    override suspend fun clearAll() {
        withContext(Dispatchers.IO) { database.clearAllTables() }
    }
}
