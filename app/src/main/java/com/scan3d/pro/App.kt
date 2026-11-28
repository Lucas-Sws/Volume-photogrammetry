package com.scan3d.pro

import android.app.Application
import com.scan3d.pro.data.ScanRepository

class App : Application() {
    lateinit var repository: ScanRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = ScanRepository(this)
    }
}
