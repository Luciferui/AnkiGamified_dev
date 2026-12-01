package com.example.ankigamified.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

class DatabaseConverters {
    @TypeConverter fun syncStatus(value: String): SyncStatus = SyncStatus.valueOf(value)
    @TypeConverter fun syncStatus(value: SyncStatus): String = value.name
}

@Database(
    entities = [DeckEntity::class, DeckMemberEntity::class, CardEntity::class, UserCardStateEntity::class,
        ReviewLogEntity::class, PendingCardMutationEntity::class, SyncCursorEntity::class, LocalMediaEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(DatabaseConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun deckDao(): DeckDao
    abstract fun deckMemberDao(): DeckMemberDao
    abstract fun cardDao(): CardDao
    abstract fun userCardStateDao(): UserCardStateDao
    abstract fun reviewLogDao(): ReviewLogDao
    abstract fun pendingCardMutationDao(): PendingCardMutationDao
    abstract fun syncDao(): SyncDao
}
