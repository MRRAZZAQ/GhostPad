package phonepad.settings

import android.content.Context
import org.json.JSONException
import org.json.JSONObject

data class ControllerSettings(
    val lastHost: String,
    val deadZonePercent: Int,
    val sensitivityPercent: Int,
    val hapticIntensityPercent: Int,
    val invertStickY: Boolean
)

data class ControlPlacement(val x: Float, val y: Float, val sizePercent: Int, val visible: Boolean = true)

data class ControllerProfile(
    val name: String,
    val placements: Map<String, ControlPlacement>,
    val deadZonePercent: Int,
    val sensitivityPercent: Int,
    val hapticIntensityPercent: Int
)

class ControllerPreferences(context: Context) {
    private val store = context.getSharedPreferences("phonepad", Context.MODE_PRIVATE)

    fun read(): ControllerSettings {
        val profile = readProfile(activeProfileName())
        return ControllerSettings(
            lastHost = store.getString("last_host", "") ?: "",
            deadZonePercent = profile?.deadZonePercent ?: store.getInt("dead_zone", 8).coerceIn(0, 30),
            sensitivityPercent = profile?.sensitivityPercent ?: store.getInt("sensitivity", 100).coerceIn(50, 200),
            hapticIntensityPercent = profile?.hapticIntensityPercent ?: store.getInt("haptic_intensity", 100).coerceIn(0, 100),
            invertStickY = store.getBoolean("invert_stick_y", false)
        )
    }

    fun saveHost(host: String) = store.edit().putString("last_host", host).apply()

    fun saveInvertStickY(enabled: Boolean) = store.edit().putBoolean("invert_stick_y", enabled).apply()

    fun backgroundUri(): String = store.getString("background_uri", "") ?: ""

    fun saveBackgroundUri(uri: String) = store.edit().putString("background_uri", uri).apply()

    fun clearBackgroundUri() = store.edit().remove("background_uri").apply()

    fun backgroundVideoUri(): String = store.getString("background_video_uri", "") ?: ""

    fun saveBackgroundVideoUri(uri: String) = store.edit().putString("background_video_uri", uri).apply()

    fun clearBackgroundVideoUri() = store.edit().remove("background_video_uri").apply()

    /** "gradient" (default), "photo" (picked image), or "video" (looping background clip). */
    fun backgroundMode(): String = store.getString("background_mode", "gradient") ?: "gradient"

    fun saveBackgroundMode(mode: String) = store.edit().putString("background_mode", mode).apply()

    /** How visible the photo or video is behind the controls (0–100%). */
    fun backgroundVisibility(): Int = store.getInt("background_visibility", 55).coerceIn(0, 100)

    fun saveBackgroundVisibility(percent: Int) = store.edit().putInt("background_visibility", percent.coerceIn(0, 100)).apply()

    fun saveTuning(deadZonePercent: Int, sensitivityPercent: Int, hapticIntensityPercent: Int) {
        val zone = deadZonePercent.coerceIn(0, 30)
        val response = sensitivityPercent.coerceIn(50, 200)
        val vibration = hapticIntensityPercent.coerceIn(0, 100)
        val profile = readProfile(activeProfileName())
        if (profile == null) store.edit()
            .putInt("dead_zone", zone)
            .putInt("sensitivity", response)
            .putInt("haptic_intensity", vibration)
            .apply()
        profile?.let {
            saveProfile(profile.name, profile.placements, zone, response, vibration)
        }
    }

    fun readControlPlacement(id: String, defaultX: Float, defaultY: Float): ControlPlacement {
        val profile = readProfile(activeProfileName())
        if (profile != null) {
            // Named profiles are isolated: an unset control uses the caller's
            // layout default, never stale legacy global control_* keys.
            return profile.placements[id] ?: ControlPlacement(
                x = defaultX.coerceIn(.04f, .96f),
                y = defaultY.coerceIn(.08f, .92f),
                sizePercent = 100,
                visible = true
            )
        }
        val prefix = "control_${id.lowercase()}"
        return ControlPlacement(
            x = store.getFloat("${prefix}_x", defaultX).coerceIn(.04f, .96f),
            y = store.getFloat("${prefix}_y", defaultY).coerceIn(.08f, .92f),
            sizePercent = store.getInt("${prefix}_size", store.getInt("layout_scale", 100)).coerceIn(50, 200),
            visible = store.getBoolean("${prefix}_visible", true)
        )
    }

    fun saveControlPlacement(id: String, placement: ControlPlacement) {
        val safe = placement.copy(
            x = placement.x.coerceIn(.04f, .96f),
            y = placement.y.coerceIn(.08f, .92f),
            sizePercent = placement.sizePercent.coerceIn(50, 200)
        )
        val prefix = "control_${id.lowercase()}"
        val profile = readProfile(activeProfileName())
        if (profile == null) store.edit()
            .putFloat("${prefix}_x", safe.x)
            .putFloat("${prefix}_y", safe.y)
            .putInt("${prefix}_size", safe.sizePercent)
            .putBoolean("${prefix}_visible", safe.visible)
            .apply()
        profile?.let {
            saveProfile(
                profile.name,
                profile.placements + (id to safe),
                profile.deadZonePercent,
                profile.sensitivityPercent,
                profile.hapticIntensityPercent
            )
        }
    }

    fun resetControlLayout(ids: Iterable<String>) {
        readProfile(activeProfileName())?.let { profile ->
            saveProfile(profile.name, emptyMap(), profile.deadZonePercent, profile.sensitivityPercent,
                profile.hapticIntensityPercent)
            return
        }
        val editor = store.edit().remove("layout_scale")
        for (id in ids) {
            val prefix = "control_${id.lowercase()}"
            editor.remove("${prefix}_x").remove("${prefix}_y").remove("${prefix}_size").remove("${prefix}_visible")
        }
        editor.apply()
    }

    fun activeProfileName(): String = store.getString(ACTIVE_PROFILE, DEFAULT_PROFILE) ?: DEFAULT_PROFILE

    fun profileNames(): List<String> {
        val names = readProfiles().keys().asSequence().toList()
        return (listOf(DEFAULT_PROFILE) + names.filterNot { it.equals(DEFAULT_PROFILE, ignoreCase = true) }
            .sortedWith(String.CASE_INSENSITIVE_ORDER)).distinct()
    }

    fun activateProfile(name: String): Boolean {
        val normalized = name.trim()
        if (normalized != DEFAULT_PROFILE && readProfile(normalized) == null) return false
        store.edit().putString(ACTIVE_PROFILE, normalized).apply()
        return true
    }

    fun readProfile(name: String): ControllerProfile? {
        val value = readProfiles().optJSONObject(name) ?: return null
        val layout = value.optJSONObject("placements") ?: JSONObject()
        val placements = mutableMapOf<String, ControlPlacement>()
        val keys = layout.keys()
        while (keys.hasNext()) {
            val id = keys.next()
            val placement = layout.optJSONObject(id) ?: continue
            placements[id] = ControlPlacement(
                placement.optDouble("x", .5).toFloat().coerceIn(.04f, .96f),
                placement.optDouble("y", .5).toFloat().coerceIn(.08f, .92f),
                placement.optInt("size", 100).coerceIn(50, 200),
                placement.optBoolean("visible", true)
            )
        }
        return ControllerProfile(
            name = name,
            placements = placements,
            deadZonePercent = value.optInt("deadZone", 8).coerceIn(0, 30),
            sensitivityPercent = value.optInt("sensitivity", 100).coerceIn(50, 200),
            hapticIntensityPercent = value.optInt("haptics", 100).coerceIn(0, 100)
        )
    }

    fun saveProfile(
        name: String,
        placements: Map<String, ControlPlacement>,
        deadZonePercent: Int,
        sensitivityPercent: Int,
        hapticIntensityPercent: Int
    ) {
        val normalized = name.trim()
        require(normalized.isNotEmpty() && normalized.length <= 24 && normalized.none(Char::isISOControl)) {
            "Profile names must be 1–24 characters."
        }
        val layout = JSONObject()
        placements.forEach { (id, placement) ->
            layout.put(id, JSONObject()
                .put("x", placement.x.coerceIn(.04f, .96f).toDouble())
                .put("y", placement.y.coerceIn(.08f, .92f).toDouble())
                .put("size", placement.sizePercent.coerceIn(50, 200))
                .put("visible", placement.visible))
        }
        val profile = JSONObject()
            .put("placements", layout)
            .put("deadZone", deadZonePercent.coerceIn(0, 30))
            .put("sensitivity", sensitivityPercent.coerceIn(50, 200))
            .put("haptics", hapticIntensityPercent.coerceIn(0, 100))
        val profiles = readProfiles().put(normalized, profile)
        store.edit()
            .putString(PROFILES, profiles.toString())
            .putString(ACTIVE_PROFILE, normalized)
            .apply()
    }

    fun deleteProfile(name: String): Boolean {
        val normalized = name.trim()
        if (normalized == DEFAULT_PROFILE) return false
        val profiles = readProfiles()
        if (!profiles.has(normalized)) return false
        profiles.remove(normalized)
        val editor = store.edit().putString(PROFILES, profiles.toString())
        if (activeProfileName() == normalized) editor.putString(ACTIVE_PROFILE, DEFAULT_PROFILE)
        editor.apply()
        return true
    }

    private fun readProfiles(): JSONObject = try {
        JSONObject(store.getString(PROFILES, "{}") ?: "{}")
    } catch (_: JSONException) {
        JSONObject()
    }

    private companion object {
        const val PROFILES = "controller_profiles"
        const val ACTIVE_PROFILE = "active_profile"
        const val DEFAULT_PROFILE = "Default"
    }
}
