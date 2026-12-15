package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import io.github.ismoy.imagepickerkmp.config.CropConfig
import io.github.ismoy.imagepickerkmp.config.GalleryConfig
import io.github.ismoy.imagepickerkmp.picker.ImagePickerKMPConfig
import io.github.ismoy.imagepickerkmp.picker.ImagePickerKMPState
import io.github.ismoy.imagepickerkmp.picker.ImagePickerResult
import io.github.ismoy.imagepickerkmp.picker.PhotoResult
import io.github.ismoy.imagepickerkmp.picker.rememberImagePickerKMP
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nl.petrichor.app.data.media.MediaStorage
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.WarmthLevel
import nl.petrichor.app.platform.isCameraAvailable
import nl.petrichor.app.suspendRunCatching
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.failureMessage
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.icons.RadioIcon
import nl.petrichor.app.ui.rememberStoredImagePainter

private const val MATERIAL_NOT_SELECTED = "Not selected"
private const val WARMTH_AUTO_LABEL = "Auto (from type & material)"

/**
 * Dialog for adding/editing clothing items. Shared by the add and edit flows: a type is required
 * for a new item, while edit mode starts with the existing values and may retain or replace its
 * image. Any save failure keeps the dialog open and shows the error inline.
 *
 * @param clothing Existing clothing item for edit mode, null for add mode
 */
@Composable
fun AddClothingDialog(
    clothing: ClothingPiece? = null,
    typeCatalog: ClothingTypeCatalog,
    onDismiss: () -> Unit,
    onSave: suspend (ClothingPiece) -> Unit,
) {
    val isEditing = clothing != null
    val form = remember(clothing, typeCatalog) { ClothingFormState(clothing, typeCatalog) }
    val coroutineScope = rememberCoroutineScope()

    val imagePicker = rememberImagePicker()
    val selectedPhoto = (imagePicker.result as? ImagePickerResult.Success)?.first
    var selectedPhotoPainter by remember { mutableStateOf<Painter?>(null) }

    LaunchedEffect(selectedPhoto) {
        if (selectedPhoto != null) {
            form.useNewImage = true
        }
    }

    LaunchedEffect(selectedPhoto, form.useNewImage) {
        selectedPhotoPainter =
            if (form.useNewImage && selectedPhoto != null) {
                MediaStorage.loadPhotoPainter(selectedPhoto)
            } else {
                null
            }
    }

    AlertDialog(
        onDismissRequest = { },
        title = { Text(if (isEditing) "Edit Clothing Item" else "Add Clothing Item") },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ImagePickerSection(
                    form = form,
                    clothing = clothing,
                    imagePicker = imagePicker,
                    selectedPhoto = selectedPhoto,
                    selectedPhotoPainter = selectedPhotoPainter,
                )
                ClothingFields(form = form, typeCatalog = typeCatalog)
            }
        },
        confirmButton = {
            SaveButton(
                form = form,
                clothing = clothing,
                isEditing = isEditing,
                selectedPhoto = selectedPhoto,
                coroutineScope = coroutineScope,
                onSave = onSave,
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !form.isSaving,
            ) {
                Text("Cancel")
            }
        },
    )
}

/** The image picker with the app-wide config: single gallery photo, rotate/crop disabled. */
@Composable
private fun rememberImagePicker(): ImagePickerKMPState =
    rememberImagePickerKMP(
        ImagePickerKMPConfig(
            galleryConfig = GalleryConfig(allowMultiple = false),
            // ImagePickerKMP rotate/crop is disabled everywhere.
            cropConfig =
                CropConfig(
                    enabled = false,
                    squareCrop = true,
                    circularCrop = false,
                ),
        ),
    )

/** The dialog's form state; edit mode starts with the existing values, add mode with empty ones. */
private class ClothingFormState(
    clothing: ClothingPiece?,
    typeCatalog: ClothingTypeCatalog,
) {
    var name by mutableStateOf(clothing?.name.orEmpty())
    var selectedType by mutableStateOf(clothing?.typeId?.let { typeCatalog.byId[it] })
    var selectedMaterial by mutableStateOf(clothing?.material?.takeUnless { it == Material.UNKNOWN })
    var selectedWarmthLevel by mutableStateOf(clothing?.warmthLevel?.takeIf(WarmthLevel::isValid))
    var notes by mutableStateOf(clothing?.notes.orEmpty())
    var isSaving by mutableStateOf(false)
    var showTypeMenu by mutableStateOf(false)
    var showMaterialMenu by mutableStateOf(false)
    var showWarmthMenu by mutableStateOf(false)
    var saveError by mutableStateOf<String?>(null)
    var useNewImage by mutableStateOf(false)
}

/** The image preview, picker buttons, keep-current-image option and picker status/error text. */
@Composable
private fun ImagePickerSection(
    form: ClothingFormState,
    clothing: ClothingPiece?,
    imagePicker: ImagePickerKMPState,
    selectedPhoto: PhotoResult?,
    selectedPhotoPainter: Painter?,
) {
    // Determine current image
    val currentImagePath =
        if (form.useNewImage && selectedPhoto != null) {
            null // Will use the new image from picker
        } else {
            clothing?.imagePath
        }

    ImagePreviewBox(
        selectedPhoto = selectedPhoto,
        useNewImage = form.useNewImage,
        selectedPhotoPainter = selectedPhotoPainter,
        currentImagePath = currentImagePath,
    )

    ImagePickerButtons(
        onGallery = {
            form.useNewImage = true
            imagePicker.launchGallery()
        },
        onCamera = {
            form.useNewImage = true
            imagePicker.launchCamera()
        },
        cameraEnabled = isCameraAvailable(),
    )

    // Option to keep current image (only for editing existing items with images)
    if (clothing != null && clothing.imagePath.isNotEmpty()) {
        KeepImageOption(useNewImage = form.useNewImage, onKeep = { form.useNewImage = false })
    }

    when (val result = imagePicker.result) {
        is ImagePickerResult.Error -> {
            Text(
                text = failureMessage("use that photo", result.exception),
                color = MaterialTheme.colorScheme.error,
            )
        }

        is ImagePickerResult.Loading -> {
            CircularProgressIndicator(Modifier.size(20.dp))
        }

        else -> {}
    }
    form.saveError?.let { error ->
        Text(error, color = MaterialTheme.colorScheme.error)
    }
}

/** The name, type, material, warmth and notes fields. */
@Composable
private fun ClothingFields(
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
                        WarmthLevel.options.map { (level, label) ->
                            label to {
                                form.selectedWarmthLevel = level
                                form.showWarmthMenu = false
                            }
                        }
                ).toImmutableList(),
        )
    }

    NotesField(notes = form.notes, onNotesChange = { form.notes = it })
}

/** The confirm button; runs the save and keeps the dialog open on failure. */
@Composable
private fun SaveButton(
    form: ClothingFormState,
    clothing: ClothingPiece?,
    isEditing: Boolean,
    selectedPhoto: PhotoResult?,
    coroutineScope: CoroutineScope,
    onSave: suspend (ClothingPiece) -> Unit,
) {
    TextButton(
        onClick = {
            val selected =
                form.selectedType ?: run {
                    form.saveError = "Please select a clothing type."
                    return@TextButton
                }
            form.isSaving = true
            form.saveError = null
            coroutineScope.launch {
                suspendRunCatching(
                    block = {
                        performSave(
                            form = form,
                            clothing = clothing,
                            selectedType = selected,
                            selectedPhoto = selectedPhoto,
                            onSave = onSave,
                        )
                        form.isSaving = false
                    },
                    onFailure = { exception ->
                        form.saveError = failureMessage("save the item photo", exception)
                        form.isSaving = false
                    },
                )
            }
        },
        enabled = !form.isSaving && form.selectedType != null,
    ) {
        if (form.isSaving) {
            CircularProgressIndicator(Modifier.size(20.dp))
        } else {
            Text(if (isEditing) "Save Changes" else "Save")
        }
    }
}

/** Copies the picked photo to permanent storage when needed and calls [onSave] with the item. */
private suspend fun performSave(
    form: ClothingFormState,
    clothing: ClothingPiece?,
    selectedType: ClothingTypeWithSupertype,
    selectedPhoto: PhotoResult?,
    onSave: suspend (ClothingPiece) -> Unit,
) {
    val imagePath =
        when {
            form.useNewImage && selectedPhoto != null -> {
                MediaStorage.copyToPermanentStorage(selectedPhoto)
            }

            clothing != null && !form.useNewImage -> {
                clothing.imagePath
            }

            else -> {
                selectedPhoto
                    ?.let {
                        MediaStorage.copyToPermanentStorage(it)
                    }.orEmpty()
            }
        }

    onSave(
        (
            clothing ?: ClothingPiece(
                name = null,
                typeId = selectedType.id,
                material = Material.UNKNOWN,
                notes = null,
                imagePath = "",
                thumbnailPath = "",
            )
        ).copy(
            name = form.name.trim().ifEmpty { null },
            typeId = selectedType.id,
            material = form.selectedMaterial ?: Material.UNKNOWN,
            notes = form.notes.trim().ifEmpty { null },
            imagePath = imagePath,
            thumbnailPath = imagePath,
            warmthLevel = form.selectedWarmthLevel.takeIf { selectedType.warmth > 0.0 },
        ),
    )
}

/** Photo preview: the freshly picked photo, the current stored one, or a placeholder. */
@Composable
private fun ImagePreviewBox(
    selectedPhoto: PhotoResult?,
    useNewImage: Boolean,
    selectedPhotoPainter: Painter?,
    currentImagePath: String?,
) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .background(Color.LightGray),
        contentAlignment = Alignment.Center,
    ) {
        when {
            selectedPhoto != null && useNewImage -> {
                selectedPhotoPainter?.let { painter ->
                    Image(
                        painter = painter,
                        contentDescription = "New clothing photo",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            currentImagePath?.isNotEmpty() == true -> {
                val painter = rememberStoredImagePainter(currentImagePath, ImageSize.FULL)
                if (painter != null) {
                    Image(
                        painter = painter,
                        contentDescription = "Current clothing photo",
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    PhotoPlaceholderIcon(
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }

            else -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PhotoPlaceholderIcon(
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                    )
                    Text("Add a clothing photo", color = Color.Gray)
                }
            }
        }
    }
}

@Composable
private fun ImagePickerButtons(
    onGallery: () -> Unit,
    onCamera: () -> Unit,
    cameraEnabled: Boolean,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button(
            onClick = onGallery,
            modifier = Modifier.weight(1f),
        ) { Text("Gallery") }
        Button(
            onClick = onCamera,
            enabled = cameraEnabled,
            modifier = Modifier.weight(1f),
        ) { Text("Camera") }
    }
}

@Composable
private fun KeepImageOption(
    useNewImage: Boolean,
    onKeep: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("Keep current image")
        IconButton(onClick = onKeep) {
            RadioIcon(selected = !useNewImage, contentDescription = "Keep current image")
        }
    }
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
