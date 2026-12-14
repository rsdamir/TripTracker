package com.peaks.tracker.data.util

import android.content.Context
import android.content.SharedPreferences
import com.peaks.tracker.ui.theme.ColorPalette
import com.peaks.tracker.ui.theme.ThemeMode
import org.json.JSONArray

/**
 * Preferences: theme, language, map widgets, SOS, checklist, onboarding.
 * SharedPreferences file is excluded from cloud backup (see backup_rules.xml).
 * Community JWT lives in [TokenVault] (Android Keystore AES-GCM, no
 * plaintext fallback).
 */
class PrefsManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val tokenVault: TokenVault by lazy {
        // One-time cleanup of the old security-crypto store. Its contents
        // cannot be read without the removed alpha library, so a previously
        // signed-in user logs in once more; nothing sensitive is kept.
        try {
            appContext.deleteSharedPreferences(LEGACY_SECURE_PREFS_NAME)
        } catch (_: Exception) {
            // Best effort only.
        }
        TokenVault(appContext)
    }

    var themeMode: ThemeMode
        get() = ThemeMode.fromKey(prefs.getString(KEY_THEME, ThemeMode.SYSTEM.key) ?: ThemeMode.SYSTEM.key)
        set(value) = prefs.edit().putString(KEY_THEME, value.key).apply()

    var colorPalette: ColorPalette
        get() = ColorPalette.fromKey(prefs.getString(KEY_PALETTE, ColorPalette.FOREST.key))
        set(value) = prefs.edit().putString(KEY_PALETTE, value.key).apply()

    /**
     * App UI language tag (en, fa, …). Initialized on first launch from device locale
     * via [LocaleHelper.wrapWithPrefs].
     */
    var appLanguage: AppLanguage
        get() {
            val tag = prefs.getString(KEY_LANGUAGE, null)
            return if (tag.isNullOrBlank()) AppLanguage.fromDevice() else AppLanguage.fromTag(tag)
        }
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.tag).apply()

    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING, value).apply()

    /**
     * Map HUD widgets. My-location + compass default ON (v2.13) so the
     * compass-powered location control is always available out of the box.
     */
    var widgetMyLocation: Boolean
        get() = prefs.getBoolean(KEY_W_MYLOC, true)
        set(value) = prefs.edit().putBoolean(KEY_W_MYLOC, value).apply()

    var widgetCompass: Boolean
        get() = prefs.getBoolean(KEY_W_COMPASS, true)
        set(value) = prefs.edit().putBoolean(KEY_W_COMPASS, value).apply()

    var widgetAltitude: Boolean
        get() = prefs.getBoolean(KEY_W_ALT, false)
        set(value) = prefs.edit().putBoolean(KEY_W_ALT, value).apply()

    var widgetSpeed: Boolean
        get() = prefs.getBoolean(KEY_W_SPEED, false)
        set(value) = prefs.edit().putBoolean(KEY_W_SPEED, value).apply()

    /**
     * Corner for enabled map widgets: top_start | top_end | bottom_start | bottom_end
     */
    var widgetCorner: String
        get() = prefs.getString(KEY_W_CORNER, "bottom_end") ?: "bottom_end"
        set(value) = prefs.edit().putString(KEY_W_CORNER, value).apply()

    val hasLastMapLocation: Boolean
        get() = prefs.contains(KEY_LAST_LAT) && prefs.contains(KEY_LAST_LON)

    val lastMapLat: Double
        get() = Double.fromBits(
            prefs.getLong(KEY_LAST_LAT, DEFAULT_MAP_LAT.toRawBits())
        )

    val lastMapLon: Double
        get() = Double.fromBits(
            prefs.getLong(KEY_LAST_LON, DEFAULT_MAP_LON.toRawBits())
        )

    fun saveLastMapLocation(lat: Double, lon: Double) {
        prefs.edit()
            .putLong(KEY_LAST_LAT, lat.toRawBits())
            .putLong(KEY_LAST_LON, lon.toRawBits())
            .apply()
    }

    var emergencyPhone: String
        get() = prefs.getString(KEY_SOS_PHONE, "") ?: ""
        set(value) = prefs.edit().putString(KEY_SOS_PHONE, value.trim()).apply()

    var emergencyMessage: String
        get() = prefs.getString(KEY_SOS_MSG, DEFAULT_SOS_MSG) ?: DEFAULT_SOS_MSG
        set(value) = prefs.edit().putString(KEY_SOS_MSG, value).apply()

    var walkingSpeedKmh: Float
        get() = prefs.getFloat(KEY_WALK_SPEED, 4.0f)
        set(value) = prefs.edit().putFloat(KEY_WALK_SPEED, value.coerceIn(1f, 12f)).apply()

    /** Two-finger map rotation / 3D interaction — default ON in v2.4. */
    var terrain3dEnabled: Boolean
        get() = prefs.getBoolean(KEY_TERRAIN_3D, true)
        set(value) = prefs.edit().putBoolean(KEY_TERRAIN_3D, value).apply()

    var drivingMode: Boolean
        get() = prefs.getBoolean(KEY_DRIVING_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_DRIVING_MODE, value).apply()

    /** Routing profile for navigation (see [com.peaks.tracker.ui.map.NavProfile]). */
    var navProfile: com.peaks.tracker.ui.map.NavProfile
        get() = com.peaks.tracker.ui.map.NavProfile.fromKey(prefs.getString(KEY_NAV_PROFILE, null))
        set(value) = prefs.edit().putString(KEY_NAV_PROFILE, value.key).apply()

    /**
     * Prefer a real .mbtiles archive over online tile sources when available.
     * Default OFF — OpenAndroMaps country packs are .map (not MBTiles); leaving this
     * on with a non-MBTiles pack used to force one basemap and break topo/street styles.
     */
    var preferOfflineMbtiles: Boolean
        get() = prefs.getBoolean(KEY_PREFER_MBTILES, false)
        set(value) = prefs.edit().putBoolean(KEY_PREFER_MBTILES, value).apply()

    /**
     * Selected online basemap style name ([OnlineTileSourceBase.name]).
     * Default: OpenTopoMap (topology / contour lines) — restored in v2.9.2.
     */
    var mapStyleName: String
        get() = prefs.getString(KEY_MAP_STYLE, DEFAULT_MAP_STYLE) ?: DEFAULT_MAP_STYLE
        set(value) = prefs.edit().putString(KEY_MAP_STYLE, value).apply()

    /**
     * JWT for PeaksTracker community trails API (null = logged out).
     * Stored encrypted; migrates legacy plaintext once.
     */
    var communityAuthToken: String?
        get() {
            tokenVault.get()?.let { return it }
            val legacy = prefs.getString(KEY_COMMUNITY_TOKEN, null)
            if (!legacy.isNullOrBlank()) {
                // one-shot migrate legacy plaintext into the vault
                communityAuthToken = legacy
                return legacy
            }
            return null
        }
        set(value) {
            tokenVault.put(value)
            // wipe any leftover plaintext
            if (prefs.contains(KEY_COMMUNITY_TOKEN)) {
                prefs.edit().remove(KEY_COMMUNITY_TOKEN).apply()
            }
        }

    var communityUsername: String?
        get() = prefs.getString(KEY_COMMUNITY_USER, null)
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) remove(KEY_COMMUNITY_USER) else putString(KEY_COMMUNITY_USER, value)
            }.apply()
        }

    var communityDisplayName: String?
        get() = prefs.getString(KEY_COMMUNITY_DISPLAY, null)
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) remove(KEY_COMMUNITY_DISPLAY) else putString(KEY_COMMUNITY_DISPLAY, value)
            }.apply()
        }

    var communityUserId: String?
        get() = prefs.getString(KEY_COMMUNITY_UID, null)
        set(value) {
            prefs.edit().apply {
                if (value.isNullOrBlank()) remove(KEY_COMMUNITY_UID) else putString(KEY_COMMUNITY_UID, value)
            }.apply()
        }

    /** Show nearby community trail polylines on the main map. Default ON. */
    var showCommunityOnMap: Boolean
        get() = prefs.getBoolean(KEY_COMMUNITY_ON_MAP, true)
        set(value) = prefs.edit().putBoolean(KEY_COMMUNITY_ON_MAP, value).apply()

    fun getSearchHistory(): List<String> {
        val raw = prefs.getString(KEY_SEARCH_HISTORY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split(SEP).filter { it.isNotBlank() }
    }

    fun addSearchHistory(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        val current = getSearchHistory().toMutableList()
        current.removeAll { it.equals(q, ignoreCase = true) }
        current.add(0, q)
        val trimmed = current.take(MAX_HISTORY)
        prefs.edit().putString(KEY_SEARCH_HISTORY, trimmed.joinToString(SEP)).apply()
    }

    fun clearSearchHistory() {
        prefs.edit().remove(KEY_SEARCH_HISTORY).apply()
    }

    /** Trip checklist: map of item id -> checked */
    fun getChecklist(): Map<String, Boolean> {
        val raw = prefs.getString(KEY_CHECKLIST, null) ?: return defaultChecklist()
        return try {
            val arr = JSONArray(raw)
            val map = linkedMapOf<String, Boolean>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                map[obj.getString("id")] = obj.getBoolean("checked")
            }
            // Merge any new default items
            val defaults = defaultChecklist()
            defaults.forEach { (id, checked) ->
                if (!map.containsKey(id)) map[id] = checked
            }
            map
        } catch (_: Exception) {
            defaultChecklist()
        }
    }

    fun setChecklistItem(id: String, checked: Boolean) {
        val map = getChecklist().toMutableMap()
        map[id] = checked
        saveChecklist(map)
    }

    fun resetChecklist() {
        saveChecklist(defaultChecklist())
    }

    private fun saveChecklist(map: Map<String, Boolean>) {
        val arr = JSONArray()
        map.forEach { (id, checked) ->
            arr.put(org.json.JSONObject().apply {
                put("id", id)
                put("checked", checked)
            })
        }
        prefs.edit().putString(KEY_CHECKLIST, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "peaks_prefs"
        private const val LEGACY_SECURE_PREFS_NAME = "peaks_secure_prefs"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_PALETTE = "color_palette"
        private const val KEY_LANGUAGE = "app_language"
        private const val KEY_ONBOARDING = "onboarding_done"
        // v3: my-location + compass default ON (compass-powered location widget).
        private const val KEY_W_MYLOC = "widget_my_location_v3"
        private const val KEY_W_COMPASS = "widget_compass_v3"
        private const val KEY_W_ALT = "widget_altitude_v3"
        private const val KEY_W_SPEED = "widget_speed_v3"
        private const val KEY_W_CORNER = "widget_corner_v3"
        private const val KEY_SOS_PHONE = "sos_phone"
        private const val KEY_SOS_MSG = "sos_msg"
        private const val KEY_WALK_SPEED = "walk_speed"
        private const val KEY_TERRAIN_3D = "terrain_3d"
        private const val KEY_DRIVING_MODE = "driving_mode"
        private const val KEY_NAV_PROFILE = "nav_profile"
        private const val KEY_PREFER_MBTILES = "prefer_offline_mbtiles"
        private const val KEY_MAP_STYLE = "map_style_name"
        private const val KEY_COMMUNITY_TOKEN = "community_auth_token"
        private const val KEY_COMMUNITY_USER = "community_username"
        private const val KEY_COMMUNITY_DISPLAY = "community_display_name"
        private const val KEY_COMMUNITY_UID = "community_user_id"
        private const val KEY_COMMUNITY_ON_MAP = "community_on_map"
        private const val KEY_SEARCH_HISTORY = "search_history"
        private const val KEY_CHECKLIST = "trip_checklist"
        private const val KEY_LAST_LAT = "last_map_lat"
        private const val KEY_LAST_LON = "last_map_lon"
        private const val DEFAULT_MAP_LAT = 35.7219
        private const val DEFAULT_MAP_LON = 51.3347
        private const val SEP = "|||"
        private const val MAX_HISTORY = 12
        /** Must match MapTileSources.OPEN_TOPO_MAP.name() */
        const val DEFAULT_MAP_STYLE = "OpenTopoMap"
        private const val DEFAULT_SOS_MSG =
            "Emergency! I need help in the mountains. My location:"

        /** Default outdoor trip checklist items (id -> label key). */
        fun defaultChecklist(): Map<String, Boolean> = linkedMapOf(
            "water" to false,
            "food" to false,
            "first_aid" to false,
            "map" to false,
            "headlamp" to false,
            "layers" to false,
            "rain_shell" to false,
            "power_bank" to false,
            "whistle" to false,
            "sun_protection" to false,
            "tell_someone" to false,
            "check_weather" to false
        )

        fun checklistLabelFa(id: String): String = when (id) {
            "water" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_water)
            "food" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_food)
            "first_aid" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_first_aid)
            "map" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_map)
            "headlamp" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_headlamp)
            "layers" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_layers)
            "rain_shell" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_rain_shell)
            "power_bank" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_power_bank)
            "whistle" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_whistle)
            "sun_protection" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_sun_protection)
            "tell_someone" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_tell_someone)
            "check_weather" -> com.peaks.tracker.ui.i18n.AppStrings.get(com.peaks.tracker.R.string.checklist_check_weather)
            else -> id
        }
    }
}
