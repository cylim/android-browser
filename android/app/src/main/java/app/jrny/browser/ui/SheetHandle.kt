package app.jrny.browser.ui

import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/**
 * The handle on top of a sheet. Material's is 32dp wide, and a tap on it expands or collapses the
 * sheet, so it is widened to the 48dp every touch target has (SPEC, "Styling").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SheetHandle() = BottomSheetDefaults.DragHandle(width = 48.dp)
