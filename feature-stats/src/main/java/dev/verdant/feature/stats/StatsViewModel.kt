package dev.verdant.feature.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.home.LaunchHistory
import dev.verdant.core.home.LaunchRecord
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

/** Play time added up per Minecraft version. */
data class VersionTime(val version: String, val ms: Long)

data class Stats(
    val totalMs: Long,
    val instances: List<Instance>,
    val versions: List<VersionTime>,
    val lastPlayed: Instance?,
    val launches: Int,
    val launches30d: Int,
    val recent: List<LaunchRecord>,
) {
    companion object {
        const val DAY = 24L * 60 * 60 * 1000

        fun of(instances: List<Instance>, history: List<LaunchRecord>, now: Long = System.currentTimeMillis()) = Stats(
            totalMs = instances.sumOf { it.playTimeMs },
            instances = instances.filter { it.playTimeMs > 0 || it.lastPlayed > 0 }.sortedByDescending { it.playTimeMs },
            versions = instances.groupBy { it.mcVersion }.map { (v, l) -> VersionTime(v, l.sumOf { it.playTimeMs }) }.filter { it.ms > 0 }.sortedByDescending { it.ms },
            lastPlayed = instances.filter { it.lastPlayed > 0 }.maxByOrNull { it.lastPlayed },
            launches = history.size,
            launches30d = history.count { it.at >= now - 30 * DAY },
            recent = history.sortedByDescending { it.at }.take(50),
        )
    }
}

@HiltViewModel
class StatsViewModel @Inject constructor(
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
) : ViewModel() {
    private val _stats = MutableStateFlow<Stats?>(null)
    val stats: StateFlow<Stats?> = _stats.asStateFlow()

    init { refresh() }

    fun refresh() = viewModelScope.launch(Dispatchers.IO) {
        _stats.value = Stats.of(instances.reload(), LaunchHistory(File(paths.root, "home")).all())
    }
}
