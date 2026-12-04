package io.github.ajilis.skyr

import android.app.Application
import android.content.Context

class SkyrApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
        graph.recoverInterrupted()
    }
}

/** the app's single set of objects, from any Context */
val Context.graph: AppGraph get() = (applicationContext as SkyrApp).graph
