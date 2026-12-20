package com.example.peachbrowser.di

import com.example.peachbrowser.data.db.DriverFactory
import com.example.peachbrowser.db.PeachDatabase
import com.example.peachbrowser.presentation.viewmodel.BrowserViewModel
import org.koin.dsl.module

val databaseModule = module {
    single {
        val driverFactory = get<DriverFactory>()
        PeachDatabase(driverFactory.createDriver())
    }
}

val viewModelModule = module {
    single { BrowserViewModel(getOrNull()) }
}
