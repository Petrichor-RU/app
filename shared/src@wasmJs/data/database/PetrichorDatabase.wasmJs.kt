package nl.petrichor.app.data.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import nl.petrichor.app.data.outfit.OutfitDao
import nl.petrichor.app.data.wardrobe.ClothingDao

actual fun defaultClothingDao(): ClothingDao = PetrichorDatabaseProvider.getDatabase().clothingDao()

actual fun defaultOutfitDao(): OutfitDao = PetrichorDatabaseProvider.getDatabase().outfitDao()

internal actual suspend fun SQLiteConnection.execSql(sql: String) {
    execSQL(sql) // suspend variant from androidx.sqlite's web source set
}
