package com.medvet.android.di

import android.content.Context
import com.medvet.android.core.exports.EXPORT_DIRECTORY
import com.medvet.android.data.remote.ExportApi
import com.medvet.android.data.repository.CsvExportRepository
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
object ExportsModule {
    @Provides
    @Singleton
    fun provideExportApi(retrofit: Retrofit): ExportApi = retrofit.create(ExportApi::class.java)

    /** why: los CSV se guardan en filesDir/exports, expuesto por `file_paths.xml` — #17 */
    @Provides
    @Singleton
    fun provideCsvExportRepository(
        api: ExportApi,
        @ApplicationContext context: Context,
    ): CsvExportRepository = CsvExportRepository(api, File(context.filesDir, EXPORT_DIRECTORY))
}
