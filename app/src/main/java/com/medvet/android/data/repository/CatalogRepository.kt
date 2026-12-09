package com.medvet.android.data.repository

import com.medvet.android.data.local.BreedEntity
import com.medvet.android.data.local.CatalogDao
import com.medvet.android.data.local.ColorEntity
import com.medvet.android.data.local.SpecieEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class CatalogRepository @Inject constructor(private val dao: CatalogDao) {
    fun species(): Flow<List<SpecieEntity>> = dao.observeSpecies()

    fun breeds(specieId: Int): Flow<List<BreedEntity>> = dao.observeBreeds(specieId)

    fun colors(specieId: Int): Flow<List<ColorEntity>> = dao.observeColors(specieId)
}
