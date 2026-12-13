package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.CuratedKnowledgeBase
import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentEmbedding
import com.example.data.model.MedicinalPlant
import com.example.data.model.NotebookSource
import com.example.data.model.SavedBookmark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Database(
    entities = [
        MedicinalPlant::class,
        DocumentChunk::class,
        DocumentEmbedding::class,
        SavedBookmark::class,
        NotebookSource::class
    ],
    version = 5,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun plantDao(): PlantDao
    abstract fun chunkDao(): ChunkDao
    abstract fun embeddingDao(): EmbeddingDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun notebookSourceDao(): NotebookSourceDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE document_chunks ADD COLUMN pageStart INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE document_chunks ADD COLUMN pageEnd INTEGER DEFAULT NULL")

                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN inNotebook INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN inPersonalCurated INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN promotedAt INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN localFilePath TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN contentHashSha256 TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN publicationYear INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN pageCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN embeddingCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN processingStatus TEXT NOT NULL DEFAULT 'INDEXED'")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN processingError TEXT DEFAULT NULL")
                db.execSQL("ALTER TABLE notebook_sources ADD COLUMN isActiveInCurated INTEGER NOT NULL DEFAULT 1")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS document_embeddings (
                        chunkId TEXT NOT NULL PRIMARY KEY,
                        sourceId TEXT NOT NULL,
                        vectorBytes BLOB NOT NULL,
                        dimension INTEGER NOT NULL DEFAULT 192,
                        norm REAL NOT NULL DEFAULT 1.0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_document_embeddings_sourceId ON document_embeddings(sourceId)"
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "green_ai_database"
                )
                    .addMigrations(MIGRATION_4_5)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            CoroutineScope(Dispatchers.IO).launch {
                                val database = getInstance(context)
                                database.plantDao().insertPlants(CuratedKnowledgeBase.curatedPlants)
                                database.chunkDao().insertChunks(CuratedKnowledgeBase.curatedDocumentChunks)
                            }
                        }
                    })
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
