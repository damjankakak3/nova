package hu.xtn.nova

import android.app.Application
import android.content.Context

class NovaApp : Application() {
    val container by lazy { AppContainer(this) }
}

val Context.container: AppContainer get() = (applicationContext as NovaApp).container
