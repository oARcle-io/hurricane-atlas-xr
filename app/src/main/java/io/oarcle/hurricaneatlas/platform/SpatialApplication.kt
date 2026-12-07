package io.oarcle.hurricaneatlas.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import io.oarcle.hurricaneatlas.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
