package com.example.peachbrowser.util

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

enum class SensorType {
    MICROPHONE,
    CAMERA
}

/**
 * Strict Ephemeral In-Memory Permission Manager.
 * Zero database persistence, zero disk caching.
 * Permissions are tied to active tab sessions and cleared instantly when:
 * 1. The tab navigates to a new origin
 * 2. The tab is closed
 * 3. The browser application is backgrounded or destroyed
 */
object SessionPermissionManager {
    @OptIn(ExperimentalAtomicApi::class)
    private val lock = AtomicBoolean(false)

    // Volatile RAM map: tabId -> (origin -> set of granted WebKit resource strings)
    private val activeTabResources = mutableMapOf<String, MutableMap<String, MutableSet<String>>>()

    // Volatile RAM map: tabId -> (origin -> set of granted sensors)
    private val activeTabPermissions = mutableMapOf<String, MutableMap<String, MutableSet<SensorType>>>()

    @Volatile
    var onSensorActiveChanged: ((tabId: String, origin: String, activeSensors: Set<SensorType>) -> Unit)? = null

    init {
        onSensorActiveChanged = { _, origin, sensors ->
            if (sensors.isNotEmpty()) {
                postSensorNotification(origin, sensors)
            } else {
                val remaining = getActiveOrigins().lastOrNull()
                if (remaining != null) {
                    postSensorNotification(remaining.first, remaining.second)
                } else {
                    cancelSensorNotification()
                }
            }
        }
    }

    @OptIn(ExperimentalAtomicApi::class)
    private inline fun <T> withLock(block: () -> T): T {
        while (!lock.compareAndSet(expectedValue = false, newValue = true)) {
            // Spin-wait for short in-memory map access
        }
        try {
            return block()
        } finally {
            lock.store(false)
        }
    }

    fun grantPermission(tabId: String, origin: String, sensor: SensorType) {
        val snapshot = withLock {
            val origins = activeTabPermissions.getOrPut(tabId) { mutableMapOf() }
            val sensors = origins.getOrPut(origin) { mutableSetOf() }
            sensors.add(sensor)
            sensors.toSet()
        }
        onSensorActiveChanged?.invoke(tabId, origin, snapshot)
    }

    fun grantResources(tabId: String, origin: String, resources: Array<String>) {
        val sensorsSnapshot = withLock {
            val origins = activeTabResources.getOrPut(tabId) { mutableMapOf() }
            val granted = origins.getOrPut(origin) { mutableSetOf() }
            var updatedSensors: Set<SensorType>? = null
            for (res in resources) {
                granted.add(res)
                val sensor = when {
                    res.contains("AUDIO_CAPTURE", ignoreCase = true) -> SensorType.MICROPHONE
                    res.contains("VIDEO_CAPTURE", ignoreCase = true) -> SensorType.CAMERA
                    else -> null
                }
                if (sensor != null) {
                    val permOrigins = activeTabPermissions.getOrPut(tabId) { mutableMapOf() }
                    val sensors = permOrigins.getOrPut(origin) { mutableSetOf() }
                    sensors.add(sensor)
                    updatedSensors = sensors.toSet()
                }
            }
            updatedSensors
        }
        if (sensorsSnapshot != null) {
            onSensorActiveChanged?.invoke(tabId, origin, sensorsSnapshot)
        }
    }

    fun hasPermission(tabId: String, origin: String, sensor: SensorType): Boolean = withLock {
        activeTabPermissions[tabId]?.get(origin)?.contains(sensor) == true
    }

    fun hasAllResources(tabId: String, origin: String, resources: Array<String>): Boolean = withLock {
        val granted = activeTabResources[tabId]?.get(origin) ?: return@withLock false
        if (resources.isEmpty()) return@withLock false
        resources.all { granted.contains(it) }
    }

    fun getGrantedResources(tabId: String, origin: String): Array<String> = withLock {
        activeTabResources[tabId]?.get(origin)?.toTypedArray() ?: emptyArray()
    }

    fun hasOrigin(tabId: String, origin: String): Boolean = withLock {
        activeTabResources[tabId]?.containsKey(origin) == true
    }

    fun getActiveTabIds(): Set<String> = withLock {
        val ids = linkedSetOf<String>()
        for ((tabId, origins) in activeTabPermissions) {
            if (origins.values.any { it.isNotEmpty() }) ids.add(tabId)
        }
        for ((tabId, origins) in activeTabResources) {
            if (origins.values.any { it.isNotEmpty() }) ids.add(tabId)
        }
        ids
    }

    fun hasAnyActiveSensors(): Boolean = withLock {
        activeTabPermissions.values.any { origins -> origins.values.any { it.isNotEmpty() } }
    }

    fun getActiveOrigins(): List<Pair<String, Set<SensorType>>> = withLock {
        val merged = linkedMapOf<String, MutableSet<SensorType>>()
        for (origins in activeTabPermissions.values) {
            for ((origin, sensors) in origins) {
                if (sensors.isNotEmpty()) {
                    merged.getOrPut(origin) { mutableSetOf() }.addAll(sensors)
                }
            }
        }
        merged.entries.map { (origin, sensors) -> origin to sensors.toSet() }
    }

    fun revokeSitePermissions(tabId: String, origin: String) {
        withLock {
            activeTabResources[tabId]?.let { origins ->
                origins.remove(origin)
                if (origins.isEmpty()) activeTabResources.remove(tabId)
            }
            activeTabPermissions[tabId]?.let { origins ->
                origins.remove(origin)
                if (origins.isEmpty()) activeTabPermissions.remove(tabId)
            }
        }
        onSensorActiveChanged?.invoke(tabId, origin, emptySet())
    }

    fun clearTabPermissions(tabId: String) {
        val origins = withLock {
            activeTabResources.remove(tabId)
            activeTabPermissions.remove(tabId)?.keys?.toList() ?: emptyList()
        }
        origins.forEach { origin ->
            onSensorActiveChanged?.invoke(tabId, origin, emptySet())
        }
    }

    fun clearAllPermissions() {
        val removedEntries = withLock {
            activeTabResources.clear()
            val entries = activeTabPermissions.entries.map { (tabId, origins) ->
                tabId to origins.keys.toList()
            }
            activeTabPermissions.clear()
            entries
        }
        for ((tabId, origins) in removedEntries) {
            for (origin in origins) {
                onSensorActiveChanged?.invoke(tabId, origin, emptySet())
            }
        }
    }
}
