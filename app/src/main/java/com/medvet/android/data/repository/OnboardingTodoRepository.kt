package com.medvet.android.data.repository

import com.medvet.android.core.network.toApiFailure
import com.medvet.android.data.remote.MedVetApi
import com.medvet.android.data.remote.dto.TodoItemDto
import com.medvet.android.domain.model.OnboardingTodo
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OnboardingTodoRepository @Inject constructor(private val api: MedVetApi) {
    suspend fun load(): Result<List<OnboardingTodo>> = try {
        Result.success(api.todos().items.map { it.toDomain() })
    } catch (error: Throwable) {
        Result.failure(error.toApiFailure())
    }

    private fun TodoItemDto.toDomain(): OnboardingTodo = OnboardingTodo(
        key = key,
        label = label,
        completed = completed,
        blocked = blocked,
        optional = optional,
    )
}
