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
import kotlinx.coroutines.flow.Flow
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.model.Medicine

@Entity(tableName = "intake_logs")
data class IntakeLogEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val medicineName: String,
    val doseText: String,
    val timestampText: String
)

@Dao
interface MedicineDao {
    @Query("SELECT * FROM medicines ORDER BY expiryEpochDay ASC")
    fun getAllMedicines(): Flow<List<Medicine>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(medicine: Medicine): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(medicines: List<Medicine>)

    @Update
    suspend fun update(medicine: Medicine)

    @Delete
    suspend fun delete(medicine: Medicine)

    @Query("UPDATE medicines SET quantity = MAX(0, quantity + :delta) WHERE id = :id")
    suspend fun changeQuantity(id: Long, delta: Int)

    @Query("UPDATE medicines SET photoPath = :photoPath WHERE id = :id")
    suspend fun updatePhoto(id: Long, photoPath: String?)

    @Query("UPDATE medicines SET openedEpochDay = :openedEpochDay, shelfLifeAfterOpenDays = :shelfDays WHERE id = :id")
    suspend fun markOpened(id: Long, openedEpochDay: Long, shelfDays: Int)
}

@Dao
interface IntakeDao {
    @Query("SELECT * FROM intake_items ORDER BY timeText ASC")
    fun getAllIntake(): Flow<List<IntakeItem>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: IntakeItem): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<IntakeItem>)

    @Update
    suspend fun update(item: IntakeItem)

    @Delete
    suspend fun delete(item: IntakeItem)
}

@Dao
interface IntakeLogDao {
    @Query("SELECT * FROM intake_logs ORDER BY id DESC LIMIT 100")
    fun getRecentLogs(): Flow<List<IntakeLogEntry>>

    @Insert
    suspend fun insert(entry: IntakeLogEntry)
}

@Database(
    entities = [Medicine::class, IntakeItem::class, IntakeLogEntry::class],
    version = 5,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicineDao(): MedicineDao
    abstract fun intakeDao(): IntakeDao
    abstract fun intakeLogDao(): IntakeLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "aptechka_database.db"
                )
                    .fallbackToDestructiveMigration()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
