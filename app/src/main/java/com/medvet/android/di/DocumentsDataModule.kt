package com.medvet.android.di

import android.content.Context
import com.medvet.android.core.documents.DOCUMENT_DIRECTORY
import com.medvet.android.data.remote.DocumentsApi
import com.medvet.android.data.repository.DocumentsRepository
import com.medvet.android.data.repository.TemplatesRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import retrofit2.Retrofit

@Module
@InstallIn(SingletonComponent::class)
object DocumentsDataModule {
    @Provides
    @Singleton
    fun provideDocumentsApi(retrofit: Retrofit): DocumentsApi =
        retrofit.create(DocumentsApi::class.java)

    @Provides
    @Singleton
    fun provideTemplatesRepository(api: DocumentsApi): TemplatesRepository =
        TemplatesRepository(api)

    /** why: las descargas se cachean en filesDir/documents, expuesto por `file_paths.xml` — #146 */
    @Provides
    @Singleton
    fun provideDocumentsRepository(
        api: DocumentsApi,
        @ApplicationContext context: Context,
    ): DocumentsRepository =
        DocumentsRepository(api, File(context.filesDir, DOCUMENT_DIRECTORY))
}
