package dev.icode.mobile.ui.screens.workspace

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import dev.icode.mobile.designsystem.IcodeTabStrip
import dev.icode.mobile.domain.OpenDocument
import dev.icode.mobile.ui.FileTypeIcon

/** Open document tabs on the editor's top line; tapping the active tab or long-pressing any opens its sheet. */
@Composable
internal fun DocumentTabStrip(
    documents: List<OpenDocument>,
    selectedLocation: String?,
    onSelect: (String) -> Unit,
    onReorder: (String, String) -> Unit,
    onClose: (String) -> Unit,
    onPress: (String) -> Unit,
    closing: Set<String> = emptySet(),
    back: (@Composable () -> Unit)? = null,
    end: @Composable RowScope.() -> Unit = {},
) {
    IcodeTabStrip(
        tabs = documents,
        keyOf = { it.location },
        title = { it.name },
        description = { "${it.name}${if (it.dirty) ", unsaved" else ""}, long press for tab actions, or drag to reorder" },
        selected = selectedLocation,
        onSelect = onSelect,
        onReorder = onReorder,
        onClose = onClose,
        onPress = onPress,
        onActiveTap = onPress,
        mark = { document, _ -> FileTypeIcon(document.name, folder = false) },
        unsaved = { it.dirty },
        readOnly = { it.readOnly },
        closing = { it.location in closing },
        lined = true,
        back = back,
        end = end,
    )
}
