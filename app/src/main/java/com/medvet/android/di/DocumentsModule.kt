package com.medvet.android.di

import com.medvet.android.core.documents.ClinicalPdfWriter
import com.medvet.android.core.documents.DocumentStore
import com.medvet.android.core.documents.FileDocumentStore
import com.medvet.android.core.documents.LogoLoader
import com.medvet.android.core.documents.OkHttpLogoLoader
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DocumentsModule {
    @Binds
    @Singleton
    abstract fun bindLogoLoader(impl: OkHttpLogoLoader): LogoLoader

    @Binds
    @Singleton
    abstract fun bindDocumentStore(impl: FileDocumentStore): DocumentStore

    companion object {
        @Provides
        @Singleton
        fun providePdfWriter(): ClinicalPdfWriter = ClinicalPdfWriter()
    }
}
