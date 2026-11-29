package com.pik.app.di

import android.content.Context
import androidx.room.Room
import com.pik.app.data.db.AccountDao
import com.pik.app.data.db.BudgetDao
import com.pik.app.data.db.CategoryDao
import com.pik.app.data.db.DebtDao
import com.pik.app.data.db.ImportDao
import com.pik.app.data.db.MerchantRuleDao
import com.pik.app.data.db.MIGRATION_1_2
import com.pik.app.data.db.MIGRATION_2_3
import com.pik.app.data.db.MIGRATION_3_4
import com.pik.app.data.db.MIGRATION_4_5
import com.pik.app.data.db.MIGRATION_5_6
import com.pik.app.data.db.MIGRATION_6_7
import com.pik.app.data.db.PikDatabase
import com.pik.app.data.db.RecurringDao
import com.pik.app.data.db.SyncDao
import com.pik.app.data.db.TransactionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): PikDatabase =
        Room.databaseBuilder(context, PikDatabase::class.java, PikDatabase.NAME)
            // Never fallbackToDestructiveMigration: the database holds the user's real data.
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
            .build()

    @Provides
    fun provideAccountDao(db: PikDatabase): AccountDao = db.accountDao()

    @Provides
    fun provideCategoryDao(db: PikDatabase): CategoryDao = db.categoryDao()

    @Provides
    fun provideTransactionDao(db: PikDatabase): TransactionDao = db.transactionDao()

    @Provides
    fun provideBudgetDao(db: PikDatabase): BudgetDao = db.budgetDao()

    @Provides
    fun provideDebtDao(db: PikDatabase): DebtDao = db.debtDao()

    @Provides
    fun provideRecurringDao(db: PikDatabase): RecurringDao = db.recurringDao()

    @Provides
    fun provideImportDao(db: PikDatabase): ImportDao = db.importDao()

    @Provides
    fun provideMerchantRuleDao(db: PikDatabase): MerchantRuleDao = db.merchantRuleDao()

    @Provides
    fun provideSyncDao(db: PikDatabase): SyncDao = db.syncDao()
}
