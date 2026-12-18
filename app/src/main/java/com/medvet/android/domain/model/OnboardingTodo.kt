package com.medvet.android.domain.model

data class OnboardingTodo(
    val key: String,
    val label: String,
    val completed: Boolean,
    val blocked: Boolean,
    val optional: Boolean,
)
