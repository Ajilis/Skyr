package io.github.ajilis.skyr.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.ajilis.skyr.graph

/** Two screens, so no navigation library: the list, or one meeting. */
@Composable
fun SkyrRoot() {
    val graph = LocalContext.current.graph
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val id = openId
    if (id == null) {
        MeetingsScreen(viewModel { MeetingsViewModel(graph) }, onOpen = { openId = it })
    } else {
        BackHandler { openId = null }
        MeetingScreen(viewModel(key = id) { MeetingViewModel(graph, id) }, onBack = { openId = null })
    }
}
