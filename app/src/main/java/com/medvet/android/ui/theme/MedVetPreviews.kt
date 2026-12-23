package com.medvet.android.ui.theme

import android.content.res.Configuration
import androidx.compose.ui.tooling.preview.Preview

/** MultiPreview preset covering light, dark, and 1.3x font scale configurations. */
@Preview(
    name = "Light",
    uiMode = Configuration.UI_MODE_NIGHT_NO,
    showBackground = true,
)
@Preview(
    name = "Dark",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    showBackground = true,
)
@Preview(
    name = "Large Font",
    fontScale = 1.3f,
    showBackground = true,
)
annotation class MedVetPreviews
