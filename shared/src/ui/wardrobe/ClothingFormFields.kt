package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.collections.immutable.toImmutableList
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.WarmthLevel

private const val MATERIAL_NOT_SELECTED = "Not selected"
private const val WARMTH_AUTO_LABEL = "Auto (from type & material)"

/** The name, type, material, warmth and notes fields for [AddClothingDialog]. */
@Composable
internal fun ClothingFields(
    form: ClothingFormState,
    typeCatalog: ClothingTypeCatalog,
) {
    NameField(name = form.name, onNameChange = { form.name = it })

    MenuSelector(
        label = "Type (required):",
        valueText = form.selectedType?.name ?: "Select type (required)",
        expanded = form.showTypeMenu,
        arrowContentDescription = "Select type",
        onOpen = { form.showTypeMenu = true },
        onDismiss = { form.showTypeMenu = false },
        items =
            typeCatalog.types
                .map { type ->
                    type.name to {
                        form.selectedType = type
                        if (type.warmth <= 0.0) {
                            form.selectedWarmthLevel = null
                        }
                        form.showTypeMenu = false
                    }
                }.toImmutableList(),
    )

    MenuSelector(
        label = "Material (optional):",
        valueText = form.selectedMaterial?.displayName ?: MATERIAL_NOT_SELECTED,
        expanded = form.showMaterialMenu,
        arrowContentDescription = "Select material",
        onOpen = { form.showMaterialMenu = true },
        onDismiss = { form.showMaterialMenu = false },
        items =
            (
                listOf(
                    MATERIAL_NOT_SELECTED to {
                        form.selectedMaterial = null
                        form.showMaterialMenu = false
                    },
                ) +
                    Material.entries
                        .filter { it != Material.UNKNOWN }
                        .map { material ->
                            material.displayName to {
                                form.selectedMaterial = material
                                form.showMaterialMenu = false
                            }
                        }
            ).toImmutableList(),
    )

    if ((form.selectedType?.warmth ?: 1.0) > 0.0) {
        WarmthSelector(form = form)
    }

    NotesField(notes = form.notes, onNotesChange = { form.notes = it })
}

/** Optional per-piece warmth selector shown for types with positive base warmth. */
@Composable
private fun WarmthSelector(form: ClothingFormState) {
    MenuSelector(
        label = "Warmth for this type (optional):",
        valueText = form.selectedWarmthLevel?.let(WarmthLevel::optionLabel) ?: WARMTH_AUTO_LABEL,
        expanded = form.showWarmthMenu,
        arrowContentDescription = "Select warmth",
        onOpen = { form.showWarmthMenu = true },
        onDismiss = { form.showWarmthMenu = false },
        items =
            (
                listOf(
                    WARMTH_AUTO_LABEL to {
                        form.selectedWarmthLevel = null
                        form.showWarmthMenu = false
                    },
                ) +
                    WarmthLevel.options.map { [level, label] ->
                        label to {
                            form.selectedWarmthLevel = level
                            form.showWarmthMenu = false
                        }
                    }
            ).toImmutableList(),
    )
}

@Composable
private fun NameField(
    name: String,
    onNameChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text("Name (optional)") },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
    )
}

@Composable
private fun NotesField(
    notes: String,
    onNotesChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = notes,
        onValueChange = onNotesChange,
        label = { Text("Notes (optional)") },
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
        maxLines = 5,
    )
}
