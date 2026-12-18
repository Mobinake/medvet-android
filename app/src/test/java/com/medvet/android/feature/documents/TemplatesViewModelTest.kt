package com.medvet.android.feature.documents

import com.medvet.android.R
import com.medvet.android.data.remote.dto.TemplateRenderDto
import com.medvet.android.data.repository.TEMPLATE_KIND_FILE_DESCRIPTOR
import com.medvet.android.data.repository.TEMPLATE_KIND_TEXT
import com.medvet.android.data.repository.TemplateDraft
import com.medvet.android.data.repository.TemplatesRepository
import com.medvet.android.testing.FakeDocumentsApi
import com.medvet.android.testing.templateDto
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TemplatesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val api = FakeDocumentsApi()
    private lateinit var repository: TemplatesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = TemplatesRepository(api, Dispatchers.Unconfined)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `carga las plantillas del servidor`() = runTest {
        api.templates = listOf(
            templateDto(id = 1, name = "Receta", kind = TEMPLATE_KIND_TEXT),
            templateDto(id = 2, name = "Carnet", kind = TEMPLATE_KIND_FILE_DESCRIPTOR, required = true),
        )

        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        assertEquals(listOf(1, 2), vm.state.value.templates.map { it.id })
        assertFalse(vm.state.value.loading)
        assertTrue(api.templateQueries.single().first == null)
    }

    @Test
    fun `una plantilla text sin texto no se envia`() = runTest {
        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        vm.save(null, TemplateDraft(name = "Receta", kind = TEMPLATE_KIND_TEXT, text = "  "))
        advanceUntilIdle()

        assertEquals(R.string.templates_text_required, vm.state.value.errorRes)
        assertTrue(api.templateWrites.isEmpty())
    }

    @Test
    fun `crea una plantilla file_descriptor con required y has_expiry_date`() = runTest {
        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        vm.save(
            null,
            TemplateDraft(
                name = "Carnet de vacunas",
                description = "Copia",
                kind = TEMPLATE_KIND_FILE_DESCRIPTOR,
                required = true,
                hasExpiryDate = true,
            ),
        )
        advanceUntilIdle()

        val body = api.templateWrites.single()
        assertEquals("Carnet de vacunas", body.name)
        assertEquals(TEMPLATE_KIND_FILE_DESCRIPTOR, body.kind)
        assertNull(body.text)
        assertTrue(body.required)
        assertTrue(body.hasExpiryDate)
        assertTrue(vm.state.value.saved)
    }

    @Test
    fun `editar manda PATCH con el id y el estado completo`() = runTest {
        api.templates = listOf(templateDto(id = 4, name = "Vieja"))
        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        vm.save(
            4,
            TemplateDraft(name = "Nueva", kind = TEMPLATE_KIND_TEXT, text = "Hola {{date}}"),
        )
        advanceUntilIdle()

        val (id, body) = api.templateUpdates.single()
        assertEquals(4, id)
        assertEquals("Nueva", body.name)
        assertEquals(TEMPLATE_KIND_TEXT, body.kind)
        assertEquals("Hola {{date}}", body.text)
        assertFalse(body.required)
        assertFalse(body.hasExpiryDate)
        assertTrue(api.templateWrites.isEmpty())
    }

    @Test
    fun `eliminar llama al DELETE y recarga`() = runTest {
        api.templates = listOf(templateDto(id = 5))
        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        vm.delete(5)
        advanceUntilIdle()

        assertEquals(listOf(5), api.deletedTemplateIds)
        assertTrue(vm.state.value.deleted)
        assertTrue(vm.state.value.templates.isEmpty())
    }

    @Test
    fun `render envia animal y cliente como enteros`() = runTest {
        api.rendered = TemplateRenderDto(
            templateId = 1,
            name = "Receta",
            rendered = "Hola Firulais",
            unresolved = listOf("animal.unknown"),
        )
        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        vm.render(1, animalId = "7", clientId = "3")
        advanceUntilIdle()

        assertEquals(Triple(1, 7, 3), api.renderCalls.single())
        val render = vm.state.value.render
        assertNotNull(render)
        assertEquals("Hola Firulais", render?.rendered)
        assertEquals(listOf("animal.unknown"), render?.unresolved)
    }

    @Test
    fun `un id no numerico no llama al render`() = runTest {
        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        vm.render(1, animalId = "abc", clientId = null)
        advanceUntilIdle()

        assertEquals(R.string.templates_error_invalid, vm.state.value.renderErrorRes)
        assertTrue(api.renderCalls.isEmpty())
    }

    @Test
    fun `sin red al listar avisa que las plantillas requieren internet`() = runTest {
        api.templatesError = IOException("offline")

        val vm = TemplatesViewModel(repository)
        advanceUntilIdle()

        assertEquals(R.string.templates_error_offline, vm.state.value.errorRes)
        assertFalse(vm.state.value.loading)
    }
}
