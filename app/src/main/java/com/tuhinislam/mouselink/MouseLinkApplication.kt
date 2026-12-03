package com.tuhinislam.mouselink

import android.app.Application
import com.tuhinislam.mouselink.core.service.MouseLinkEngine

class MouseLinkApplication : Application() {
    lateinit var engine: MouseLinkEngine
        private set

    override fun onCreate() {
        super.onCreate()
        engine = MouseLinkEngine(this)
    }
}
