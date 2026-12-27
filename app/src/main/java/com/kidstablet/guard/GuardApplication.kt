package com.kidstablet.guard

import android.app.Application
import com.kidstablet.guard.core.security.ParentAuthManager
import com.kidstablet.guard.data.GuardDatabaseHelper
import com.kidstablet.guard.data.GuardStateRepository
import com.kidstablet.guard.data.InstalledAppsRepository

class GuardApplication : Application() {
    lateinit var authManager: ParentAuthManager
        private set

    lateinit var appsRepository: InstalledAppsRepository
        private set

    lateinit var dbHelper: GuardDatabaseHelper
        private set

    lateinit var stateRepository: GuardStateRepository
        private set

    override fun onCreate() {
        super.onCreate()
        authManager = ParentAuthManager(this)
        appsRepository = InstalledAppsRepository(this)
        dbHelper = GuardDatabaseHelper(this)
        stateRepository = GuardStateRepository(
            context = this,
            appsRepository = appsRepository,
            dbHelper = dbHelper
        )
    }
}
