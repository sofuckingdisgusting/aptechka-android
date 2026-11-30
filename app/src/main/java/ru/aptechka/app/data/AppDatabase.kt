package ru.aptechka.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.model.Medicine

@Entity(tableName = "intake_logs")
data class IntakeLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val intakeItemId: Long? = null,
    val epochDay: Long = 0L,
    val medicineName: String,
    val doseText: String,
    val timestampText: String
)

@Entity(tableName = "manual_shopping_items")
data class ManualShoppingItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val note: String = "",
    val checked: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "medicine_kits")
data class MedicineKit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sortOrder: Int = 0
)

@Dao
interface MedicineDao {
    @Query("SELECT * FROM medicines ORDER BY expiryEpochDay ASC")
    fun getAllMedicines(): Flow<List<Medicine>>

    @Query("SELECT * FROM medicines ORDER BY expiryEpochDay ASC")
    suspend fun getAllMedicinesOnce(): List<Medicine>

    @Query("SELECT * FROM medicines WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): Medicine?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(medicine: Medicine): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(medicines: List<Medicine>)

    @Update
    suspend fun update(medicine: Medicine)

    @Delete
    suspend fun delete(medicine: Medicine)

    @Query("UPDATE medicines SET quantity = MAX(0.0, quantity + :delta), updatedAtEpochMs = :updatedAt WHERE id = :id")
    suspend fun changeQuantity(id: Long, delta: Double, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE medicines SET photoPath = :photoPath, updatedAtEpochMs = :updatedAt WHERE id = :id")
    suspend fun updatePhoto(id: Long, photoPath: String?, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE medicines SET openedEpochDay = :openedEpochDay, shelfLifeAfterOpenDays = :shelfDays, updatedAtEpochMs = :updatedAt WHERE id = :id")
    suspend fun markOpened(id: Long, openedEpochDay: Long, shelfDays: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("UPDATE medicines SET kitName = :newKitName, updatedAtEpochMs = :updatedAt WHERE kitName = :oldKitName")
    suspend fun moveKitMedicines(oldKitName: String, newKitName: String, updatedAt: Long = System.currentTimeMillis())
}

@Dao
interface IntakeDao {
    @Query("SELECT * FROM intake_items ORDER BY timeText ASC")
    fun getAllIntake(): Flow<List<IntakeItem>>

    @Query("SELECT * FROM intake_items ORDER BY timeText ASC")
    suspend fun getAllIntakeOnce(): List<IntakeItem>

    @Query("SELECT * FROM intake_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): IntakeItem?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: IntakeItem): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<IntakeItem>): List<Long>

    @Update
    suspend fun update(item: IntakeItem)

    @Delete
    suspend fun delete(item: IntakeItem)
}

@Dao
interface IntakeLogDao {
    @Query("SELECT * FROM intake_logs ORDER BY id DESC LIMIT 200")
    fun getRecentLogs(): Flow<List<IntakeLogEntry>>

    @Query("SELECT * FROM intake_logs ORDER BY id DESC LIMIT 200")
    suspend fun getRecentLogsOnce(): List<IntakeLogEntry>

    @Insert
    suspend fun insert(entry: IntakeLogEntry)

    @Query("DELETE FROM intake_logs WHERE intakeItemId = :intakeItemId AND epochDay = :epochDay")
    suspend fun deleteForItemOnDay(intakeItemId: Long, epochDay: Long)
}

@Dao
interface ShoppingDao {
    @Query("SELECT * FROM manual_shopping_items ORDER BY checked ASC, createdAtEpochMs DESC")
    fun getAllManualItems(): Flow<List<ManualShoppingItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: ManualShoppingItem): Long

    @Update
    suspend fun update(item: ManualShoppingItem)

    @Delete
    suspend fun delete(item: ManualShoppingItem)

    @Query("DELETE FROM manual_shopping_items WHERE checked = 1")
    suspend fun deleteChecked()
}

@Dao
interface KitDao {
    @Query("SELECT * FROM medicine_kits ORDER BY sortOrder ASC, id ASC")
    fun getAllKits(): Flow<List<MedicineKit>>

    @Query("SELECT * FROM medicine_kits ORDER BY sortOrder ASC, id ASC")
    suspend fun getAllKitsOnce(): List<MedicineKit>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(kit: MedicineKit): Long

    @Query("DELETE FROM medicine_kits WHERE name = :name AND name != 'Дом'")
    suspend fun deleteByName(name: String)
}

@Database(
    entities = [
        Medicine::class,
        IntakeItem::class,
        IntakeLogEntry::class,
        ManualShoppingItem::class,
        MedicineKit::class
    ],
    version = 6,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicineDao(): MedicineDao
    abstract fun intakeDao(): IntakeDao
    abstract fun intakeLogDao(): IntakeLogDao
    abstract fun shoppingDao(): ShoppingDao
    abstract fun kitDao(): KitDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `medicines_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `activeSubstance` TEXT NOT NULL,
                        `dosageNote` TEXT NOT NULL,
                        `quantity` REAL NOT NULL,
                        `unit` TEXT NOT NULL,
                        `expiryEpochDay` INTEGER NOT NULL,
                        `tagsCsv` TEXT NOT NULL,
                        `photoPath` TEXT,
                        `barcode` TEXT NOT NULL,
                        `kitName` TEXT NOT NULL,
                        `openedEpochDay` INTEGER,
                        `shelfLifeAfterOpenDays` INTEGER,
                        `remoteId` TEXT NOT NULL,
                        `updatedAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `medicines_new` (
                        `id`, `name`, `activeSubstance`, `dosageNote`, `quantity`, `unit`,
                        `expiryEpochDay`, `tagsCsv`, `photoPath`, `barcode`, `kitName`,
                        `openedEpochDay`, `shelfLifeAfterOpenDays`, `remoteId`, `updatedAtEpochMs`
                    )
                    SELECT
                        `id`, `name`, `activeSubstance`, `dosageNote`, CAST(`quantity` AS REAL), `unit`,
                        `expiryEpochDay`, `tagsCsv`, `photoPath`, `barcode`, `kitName`,
                        `openedEpochDay`, `shelfLifeAfterOpenDays`, '', 0
                    FROM `medicines`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `medicines`")
                db.execSQL("ALTER TABLE `medicines_new` RENAME TO `medicines`")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `intake_logs_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `intakeItemId` INTEGER,
                        `epochDay` INTEGER NOT NULL,
                        `medicineName` TEXT NOT NULL,
                        `doseText` TEXT NOT NULL,
                        `timestampText` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO `intake_logs_new` (`id`, `intakeItemId`, `epochDay`, `medicineName`, `doseText`, `timestampText`)
                    SELECT `id`, NULL, 0, `medicineName`, `doseText`, `timestampText`
                    FROM `intake_logs`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `intake_logs`")
                db.execSQL("ALTER TABLE `intake_logs_new` RENAME TO `intake_logs`")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `manual_shopping_items` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `note` TEXT NOT NULL,
                        `checked` INTEGER NOT NULL,
                        `createdAtEpochMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `medicine_kits` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("INSERT INTO `medicine_kits` (`name`, `sortOrder`) VALUES ('Дом', 0)")
                db.execSQL(
                    """
                    INSERT INTO `medicine_kits` (`name`, `sortOrder`)
                    SELECT DISTINCT `kitName`, 1 FROM `medicines`
                    WHERE `kitName` != '' AND `kitName` != 'Дом'
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "aptechka_database.db"
                )
                    .addMigrations(MIGRATION_5_6)
                    .fallbackToDestructiveMigrationFrom(1, 2, 3, 4)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
