package com.tuhinislam.mouselink

import android.app.Application
import com.tuhinislam.mouselink.core.service.MouseLinkEngine

class MouseLinkApplication : Application() {
    val engine: MouseLinkEngine by lazy { MouseLinkEngine(this) }
}
