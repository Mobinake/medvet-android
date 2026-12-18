package com.medvet.android.data.repository

import com.medvet.android.data.remote.dto.TodoItemDto
import com.medvet.android.data.remote.dto.TodoListDto
import com.medvet.android.testing.FakeMedVetApi
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTodoRepositoryTest {
    private val api = FakeMedVetApi()
    private val repository = OnboardingTodoRepository(api)

    @Test
    fun `load mapea los hitos del servidor`() = runBlocking {
        api.todosResult = TodoListDto(
            items = listOf(
                TodoItemDto(
                    key = "clinic_profile",
                    label = "Completar el perfil de la clínica",
                    completed = false,
                    blocked = false,
                    optional = true,
                ),
                TodoItemDto(
                    key = "catalogs",
                    label = "Configurar los catálogos mínimos",
                    completed = true,
                ),
            ),
        )

        val items = repository.load().getOrThrow()

        assertEquals(listOf("clinic_profile", "catalogs"), items.map { it.key })
        assertEquals("Completar el perfil de la clínica", items.first().label)
        assertFalse(items.first().completed)
        assertTrue(items.first().optional)
        assertTrue(items.last().completed)
    }

    @Test
    fun `load devuelve fallo cuando la api falla`() = runBlocking {
        api.todosError = IOException("sin red")

        assertTrue(repository.load().isFailure)
    }
}
