package com.medvet.android.feature.shell

import com.medvet.android.domain.navigation.NavSection
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NavIconsTest {
    @Test
    fun `each section provides distinct filled and outlined icons`() {
        NavSection.entries.forEach { section ->
            assertNotEquals(
                "Expected distinct selected/unselected icons for $section",
                section.icon(selected = true),
                section.icon(selected = false),
            )
        }
    }
}
