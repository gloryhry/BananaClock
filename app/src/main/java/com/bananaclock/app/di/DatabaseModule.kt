package com.bananaclock.app.di

import android.content.Context
import androidx.room.Room
import com.bananaclock.app.data.local.MIGRATION_1_2
import com.bananaclock.app.data.local.MIGRATION_2_3
import com.bananaclock.app.data.local.MIGRATION_3_4
import com.bananaclock.app.data.local.MIGRATION_4_5
import com.bananaclock.app.data.local.MIGRATION_5_6
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.dao.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module @InstallIn(SingletonComponent::class) object DatabaseModule {
    @Provides @Singleton fun database(@ApplicationContext context: Context): BananaClockDatabase =
        Room.databaseBuilder(context, BananaClockDatabase::class.java, "bananaclock.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
    @Provides fun collections(db: BananaClockDatabase): TodoCollectionDao = db.todoCollectionDao()
    @Provides fun todos(db: BananaClockDatabase): TodoItemDao = db.todoItemDao()
    @Provides fun subtodos(db: BananaClockDatabase): SubTodoDao = db.subTodoDao()
    @Provides fun focuses(db: BananaClockDatabase): FocusRecordDao = db.focusRecordDao()
    @Provides fun schedules(db: BananaClockDatabase): LockScheduleDao = db.lockScheduleDao()
    @Provides fun plans(db: BananaClockDatabase): FuturePlanDao = db.futurePlanDao()
    @Provides fun sleep(db: BananaClockDatabase): SleepCheckinDao = db.sleepCheckinDao()
    @Provides fun achievements(db: BananaClockDatabase): AchievementDao = db.achievementDao()
    @Provides fun rooms(db: BananaClockDatabase): StudyRoomDao = db.studyRoomDao()
    @Provides fun members(db: BananaClockDatabase): StudyRoomMemberDao = db.studyRoomMemberDao()
    @Provides fun media(db: BananaClockDatabase): CustomMediaDao = db.customMediaDao()
}
