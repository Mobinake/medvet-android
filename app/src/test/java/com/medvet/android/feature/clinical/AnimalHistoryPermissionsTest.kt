package com.medvet.android.feature.clinical

import com.medvet.android.domain.model.Permissions
import com.medvet.android.domain.model.UserAccount
import com.medvet.android.domain.model.UserRole
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimalHistoryPermissionsTest {
    private fun user(vararg permissions: String) = UserAccount(
        id = 1,
        username = "vet",
        email = null,
        fullName = "Vet",
        role = UserRole.VETERINARIO,
        isActive = true,
        permissions = permissions.toSet(),
    )

    @Test
    fun `el reintento del historial exige el permiso de alta del tipo de registro`() {
        val vet = user(
            Permissions.CONSULTATION_ADD,
            Permissions.VACCINE_ADD,
            Permissions.EXAM_ADD,
        )
        val soloVacunas = user(Permissions.VACCINE_ADD)

        assertTrue(
            canRetryTimeline(
                kind = "consultation",
                canAddConsultation = vet.hasPermission(Permissions.CONSULTATION_ADD),
                canAddVaccine = vet.hasPermission(Permissions.VACCINE_ADD),
                canAddExam = vet.hasPermission(Permissions.EXAM_ADD),
            ),
        )
        assertTrue(
            canRetryTimeline(
                kind = "exam",
                canAddConsultation = vet.hasPermission(Permissions.CONSULTATION_ADD),
                canAddVaccine = vet.hasPermission(Permissions.VACCINE_ADD),
                canAddExam = vet.hasPermission(Permissions.EXAM_ADD),
            ),
        )
        assertFalse(
            canRetryTimeline(
                kind = "consultation",
                canAddConsultation = soloVacunas.hasPermission(Permissions.CONSULTATION_ADD),
                canAddVaccine = soloVacunas.hasPermission(Permissions.VACCINE_ADD),
                canAddExam = soloVacunas.hasPermission(Permissions.EXAM_ADD),
            ),
        )
        assertTrue(
            canRetryTimeline(
                kind = "vaccine",
                canAddConsultation = soloVacunas.hasPermission(Permissions.CONSULTATION_ADD),
                canAddVaccine = soloVacunas.hasPermission(Permissions.VACCINE_ADD),
                canAddExam = soloVacunas.hasPermission(Permissions.EXAM_ADD),
            ),
        )
    }
}
