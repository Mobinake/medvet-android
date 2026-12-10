package com.medvet.android.di

import android.content.Context
import com.medvet.android.core.attachments.ATTACHMENT_DIRECTORY
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.repository.ExamAttachmentRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AttachmentsModule {
    /** why: la cache de adjuntos remotos vive en filesDir/attachments — #49 */
    @Provides
    @Singleton
    fun provideExamAttachmentRepository(
        api: MedVetApi,
        @ApplicationContext context: Context,
    ): ExamAttachmentRepository =
        ExamAttachmentRepository(api, File(context.filesDir, ATTACHMENT_DIRECTORY))
}
