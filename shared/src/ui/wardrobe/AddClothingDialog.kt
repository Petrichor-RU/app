package nl.petrichor.app.ui.wardrobe

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import io.github.ismoy.imagepickerkmp.config.CropConfig
import io.github.ismoy.imagepickerkmp.config.GalleryConfig
import io.github.ismoy.imagepickerkmp.picker.ImagePickerKMPConfig
import io.github.ismoy.imagepickerkmp.picker.ImagePickerResult
import io.github.ismoy.imagepickerkmp.picker.rememberImagePickerKMP
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import nl.petrichor.app.data.media.MediaStorage
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeCatalog
import nl.petrichor.app.data.wardrobe.Material
import nl.petrichor.app.data.wardrobe.WarmthLevel
import nl.petrichor.app.platform.isCameraAvailable
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.failureMessage
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.icons.RadioIcon
import nl.petrichor.app.ui.rememberStoredImagePainter

/**
 * Dialog for adding/editing clothing items
 * @param clothing Existing clothing item for edit mode, null for add mode
 */
@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod", "TooGenericExceptionCaught") // any save failure keeps the dialog open
fun AddClothingDialog(
    clothing: ClothingPiece? = null,
    typeCatalog: ClothingTypeCatalog,
    onDismiss: () -> Unit,
    onSave: suspend (ClothingPiece) -> Unit,
) {
    // Use existing clothing data; a type must be selected for new items.
    val isEditing = clothing != null
    var name by remember { mutableStateOf(clothing?.name.orEmpty()) }
    var selectedType by remember { mutableStateOf(clothing?.typeId?.let { typeCatalog.byId[it] }) }
    var selectedMaterial by remember {
        mutableStateOf(clothing?.material?.takeUnless { it == Material.UNKNOWN })
    }
    var selectedWarmthLevel by remember {
        mutableStateOf(clothing?.warmthLevel?.takeIf(WarmthLevel::isValid))
    }
    var notes by remember { mutableStateOf(clothing?.notes.orEmpty()) }
    var isSaving by remember { mutableStateOf(false) }
    var showTypeMenu by remember { mutableStateOf(false) }
    var showMaterialMenu by remember { mutableStateOf(false) }
    var showWarmthMenu by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var useNewImage by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    val imagePicker =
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
    val selectedPhoto = (imagePicker.result as? ImagePickerResult.Success)?.first
    var selectedPhotoPainter by remember { mutableStateOf<Painter?>(null) }

    LaunchedEffect(selectedPhoto, useNewImage) {
        selectedPhotoPainter =
            if (useNewImage && selectedPhoto != null) {
                MediaStorage.loadPhotoPainter(selectedPhoto)
            } else {
                null
            }
    }

    // Determine current image
    val currentImagePath =
        if (useNewImage && selectedPhoto != null) {
            null // Will use the new image from picker
        } else {
            clothing?.imagePath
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
                // Image preview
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            useNewImage = true
                            imagePicker.launchGallery()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Gallery") }
                    Button(
                        onClick = {
                            useNewImage = true
                            imagePicker.launchCamera()
                        },
                        enabled = isCameraAvailable(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Camera") }
                }

                // Option to keep current image (only for editing existing items with images)
                if (isEditing && clothing.imagePath.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Keep current image")
                        IconButton(
                            onClick = { useNewImage = false },
                        ) {
                            RadioIcon(selected = !useNewImage, contentDescription = "Keep current image")
                        }
                    }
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
                saveError?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                }

                // Name field
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )

                // Type selection with dropdown
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Type (required):", style = MaterialTheme.typography.bodySmall)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth().clickable {
                                showTypeMenu = true
                            },
                    ) {
                        Text(
                            text = selectedType?.name ?: "Select type (required)",
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showTypeMenu = true }) {
                            MaterialSymbol(
                                iconName = MaterialSymbols.ARROW_DROP_DOWN,
                                contentDescription = "Select type",
                            )
                        }

                        DropdownMenu(
                            expanded = showTypeMenu,
                            onDismissRequest = { showTypeMenu = false },
                        ) {
                            typeCatalog.types.forEach { type ->
                                DropdownMenuItem(
                                    text = { Text(type.name) },
                                    onClick = {
                                        selectedType = type
                                        showTypeMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Material (optional):", style = MaterialTheme.typography.bodySmall)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth().clickable {
                                showMaterialMenu = true
                            },
                    ) {
                        Text(
                            text = selectedMaterial?.displayName ?: "Not selected",
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showMaterialMenu = true }) {
                            MaterialSymbol(
                                iconName = MaterialSymbols.ARROW_DROP_DOWN,
                                contentDescription = "Select material",
                            )
                        }
                        DropdownMenu(
                            expanded = showMaterialMenu,
                            onDismissRequest = { showMaterialMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Not selected") },
                                onClick = {
                                    selectedMaterial = null
                                    showMaterialMenu = false
                                },
                            )
                            Material.entries.filter { it != Material.UNKNOWN }.forEach { material ->
                                DropdownMenuItem(
                                    text = { Text(material.displayName) },
                                    onClick = {
                                        selectedMaterial = material
                                        showMaterialMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Warmth for this type (optional):", style = MaterialTheme.typography.bodySmall)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier =
                            Modifier.fillMaxWidth().clickable {
                                showWarmthMenu = true
                            },
                    ) {
                        Text(
                            text = selectedWarmthLevel?.let(WarmthLevel::optionLabel) ?: "Auto (from type & material)",
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { showWarmthMenu = true }) {
                            MaterialSymbol(
                                iconName = MaterialSymbols.ARROW_DROP_DOWN,
                                contentDescription = "Select warmth",
                            )
                        }
                        DropdownMenu(
                            expanded = showWarmthMenu,
                            onDismissRequest = { showWarmthMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Auto (from type & material)") },
                                onClick = {
                                    selectedWarmthLevel = null
                                    showWarmthMenu = false
                                },
                            )
                            WarmthLevel.RANGE.forEach { level ->
                                val optionText = WarmthLevel.optionLabel(level) ?: return@forEach
                                DropdownMenuItem(
                                    text = { Text(optionText) },
                                    onClick = {
                                        selectedWarmthLevel = level
                                        showWarmthMenu = false
                                    },
                                )
                            }
                        }
                    }
                }

                // Notes field
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    maxLines = 5,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val selected =
                        selectedType ?: run {
                            saveError = "Please select a clothing type."
                            return@TextButton
                        }
                    val typeId = selected.id
                    isSaving = true
                    saveError = null
                    coroutineScope.launch {
                        try {
                            val imagePath =
                                when {
                                    useNewImage && selectedPhoto != null -> {
                                        MediaStorage.copyToPermanentStorage(selectedPhoto)
                                    }

                                    isEditing && !useNewImage -> {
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
                                        typeId = typeId,
                                        material = Material.UNKNOWN,
                                        notes = null,
                                        imagePath = "",
                                        thumbnailPath = "",
                                    )
                                ).copy(
                                    name = name.ifEmpty { null },
                                    typeId = typeId,
                                    material = selectedMaterial ?: Material.UNKNOWN,
                                    notes = notes.ifEmpty { null },
                                    imagePath = imagePath,
                                    thumbnailPath = imagePath,
                                    warmthLevel = selectedWarmthLevel,
                                ),
                            )
                            isSaving = false
                        } catch (exception: CancellationException) {
                            throw exception
                        } catch (exception: Exception) {
                            saveError = failureMessage("save the item photo", exception)
                            isSaving = false
                        }
                    }
                },
                enabled = !isSaving && selectedType != null,
            ) {
                if (isSaving) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                } else {
                    Text(if (isEditing) "Save Changes" else "Save")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isSaving,
            ) {
                Text("Cancel")
            }
        },
    )
}
