package ru.aptechka.app.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow
import ru.aptechka.app.model.IntakeItem
import ru.aptechka.app.model.Medicine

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
}

@Dao
interface IntakeDao {
    @Query("SELECT * FROM intake_items ORDER BY id ASC")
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

@Database(
    entities = [Medicine::class, IntakeItem::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicineDao(): MedicineDao
    abstract fun intakeDao(): IntakeDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "aptechka_database.db"
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}
