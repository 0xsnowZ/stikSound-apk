package app.stiksound.core.data.di

import android.content.Context
import androidx.room.Room
import app.stiksound.core.data.db.LibraryDao
import app.stiksound.core.data.db.StikSoundDatabase
import app.stiksound.core.data.db.WhatsAppPackDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): StikSoundDatabase =
        Room.databaseBuilder(context, StikSoundDatabase::class.java, "stiksound.db").build()

    @Provides
    fun provideLibraryDao(db: StikSoundDatabase): LibraryDao = db.libraryDao()

    @Provides
    fun provideWhatsAppPackDao(db: StikSoundDatabase): WhatsAppPackDao = db.whatsAppPackDao()
}
