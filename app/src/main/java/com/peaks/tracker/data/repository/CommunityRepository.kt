package com.peaks.tracker.data.repository

import android.content.Context
import android.util.Log
import com.peaks.tracker.data.api.CommunityApiFactory
import com.peaks.tracker.data.api.communityLoggedIn
import com.peaks.tracker.data.api.communityToken
import com.peaks.tracker.data.model.CommunityAuthResponse
import com.peaks.tracker.data.model.CommunityComment
import com.peaks.tracker.data.model.CommunityCommentBody
import com.peaks.tracker.data.model.CommunityLoginBody
import com.peaks.tracker.data.model.CommunityRegisterBody
import com.peaks.tracker.data.model.CommunityReportBody
import com.peaks.tracker.data.model.CommunityReportResponse
import com.peaks.tracker.data.model.CommunityTrail
import com.peaks.tracker.data.model.CommunityUser
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.util.GpxExporter
import com.peaks.tracker.data.util.PhotoSanitizer
import com.peaks.tracker.data.util.PublishPrivacy
import com.peaks.tracker.data.util.PrefsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException

/**
 * Community trails: login, browse, publish local tracks as GPX.
 * Publishing defaults to unlisted and shapes the track for privacy
 * (see [PublishPrivacy]); photos are EXIF-stripped before upload.
 */
class CommunityRepository(
    context: Context,
    private val prefs: PrefsManager
) {
    private val appContext = context.applicationContext

    init {
        CommunityApiFactory.setTokenProvider { prefs.communityToken() }
    }

    val isLoggedIn: Boolean get() = prefs.communityLoggedIn()
    val username: String? get() = prefs.communityUsername
    val displayName: String? get() = prefs.communityDisplayName

    private fun api() = CommunityApiFactory.api()

    suspend fun register(username: String, password: String, displayName: String?): Result<CommunityAuthResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val res = api().register(
                    CommunityRegisterBody(
                        username = username.trim(),
                        password = password,
                        display_name = displayName?.trim()?.ifBlank { null }
                    )
                )
                saveSession(res)
                res
            }.recoverCatching { e -> throw mapError(e) }
        }

    suspend fun login(username: String, password: String): Result<CommunityAuthResponse> =
        withContext(Dispatchers.IO) {
            runCatching {
                val res = api().login(CommunityLoginBody(username.trim(), password))
                saveSession(res)
                res
            }.recoverCatching { e -> throw mapError(e) }
        }

    fun logout() {
        prefs.communityAuthToken = null
        prefs.communityUsername = null
        prefs.communityDisplayName = null
        prefs.communityUserId = null
    }

    suspend fun refreshMe(): Result<CommunityUser> = withContext(Dispatchers.IO) {
        runCatching {
            val u = api().me()
            prefs.communityUsername = u.username
            prefs.communityDisplayName = u.display_name
            prefs.communityUserId = u.id
            u
        }.recoverCatching { e -> throw mapError(e) }
    }

    suspend fun listNearby(
        lat: Double?,
        lon: Double?,
        radiusM: Double = 80_000.0,
        activity: String? = null,
        difficulty: String? = null,
        query: String? = null,
        includeGeometry: Boolean = false,
        /** auto | nearby | popular | recent */
        sort: String = "auto",
        limit: Int = 40
    ): Result<List<CommunityTrail>> = withContext(Dispatchers.IO) {
        runCatching {
            api().listTrails(
                lat = lat,
                lon = lon,
                radiusM = if (lat != null && lon != null) radiusM else null,
                activity = activity,
                difficulty = difficulty,
                q = query?.takeIf { it.isNotBlank() },
                includeGeometry = if (includeGeometry) true else null,
                sort = sort,
                limit = limit
            ).items
        }.recoverCatching { e -> throw mapError(e) }
    }

    suspend fun getTrail(id: String): Result<CommunityTrail> = withContext(Dispatchers.IO) {
        runCatching { api().getTrail(id) }.recoverCatching { e -> throw mapError(e) }
    }

    suspend fun downloadGpx(id: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            api().downloadGpx(id).string()
        }.recoverCatching { e -> throw mapError(e) }
    }

    /**
     * Publish a local [Track] as a community trail (GPX multipart).
     */
    suspend fun publishTrack(
        track: Track,
        title: String = track.name,
        description: String = "",
        activity: String = "hiking",
        difficulty: String = "moderate",
        visibility: String = PublishPrivacy.DEFAULT_VISIBILITY
    ): Result<CommunityTrail> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isLoggedIn) error("Login required")
            if (track.waypoints.size < 2) error("Track needs at least 2 points")
            // Trim route ends and round coordinates before anything leaves
            // the device (private trails are uploaded unchanged).
            val safeTrack = PublishPrivacy.sanitize(track, visibility)
            val gpx = GpxExporter.toGpx(safeTrack)
            val peak = track.peakName
            api().publishTrail(
                title = CommunityApiFactory.textPart(title.ifBlank { track.name }),
                description = CommunityApiFactory.textPart(description),
                activity = CommunityApiFactory.textPart(activity),
                difficulty = CommunityApiFactory.textPart(difficulty),
                visibility = CommunityApiFactory.textPart(visibility),
                peakName = peak?.let { CommunityApiFactory.textPart(it) },
                gpx = CommunityApiFactory.gpxPart(
                    GpxExporter.fileName(safeTrack),
                    gpx
                )
            )
        }.recoverCatching { e -> throw mapError(e) }
    }

    suspend fun toggleLike(trailId: String) = withContext(Dispatchers.IO) {
        runCatching { api().like(trailId) }.recoverCatching { e -> throw mapError(e) }
    }

    suspend fun comments(trailId: String): Result<List<CommunityComment>> =
        withContext(Dispatchers.IO) {
            runCatching { api().comments(trailId).items }.recoverCatching { e -> throw mapError(e) }
        }

    suspend fun addComment(trailId: String, body: String): Result<CommunityComment> =
        withContext(Dispatchers.IO) {
            runCatching {
                api().addComment(trailId, CommunityCommentBody(body.trim()))
            }.recoverCatching { e -> throw mapError(e) }
        }

    suspend fun report(
        trailId: String,
        reason: String,
        details: String = ""
    ): Result<CommunityReportResponse> = withContext(Dispatchers.IO) {
        runCatching {
            api().report(trailId, CommunityReportBody(reason = reason, details = details))
        }.recoverCatching { e -> throw mapError(e) }
    }

    suspend fun uploadPhoto(
        trailId: String,
        imageBytes: ByteArray,
        filename: String = "photo.jpg"
    ): Result<com.peaks.tracker.data.model.CommunityPhoto> = withContext(Dispatchers.IO) {
        runCatching {
            if (!isLoggedIn) error("Login required")
            // Strip EXIF (GPS/device) on the client; never upload originals.
            val clean = PhotoSanitizer.sanitize(imageBytes, filename)
                ?: error("Could not process photo")
            val tmp = java.io.File(appContext.cacheDir, "upload_${clean.filename}")
            tmp.writeBytes(clean.bytes)
            try {
                api().uploadPhoto(trailId, CommunityApiFactory.photoPart(tmp, clean.mime))
            } finally {
                tmp.delete()
            }
        }.recoverCatching { e -> throw mapError(e) }
    }

    private fun saveSession(res: CommunityAuthResponse) {
        prefs.communityAuthToken = res.token
        prefs.communityUsername = res.user.username
        prefs.communityDisplayName = res.user.display_name
        prefs.communityUserId = res.user.id
    }

    private fun mapError(e: Throwable): Exception {
        if (e is HttpException) {
            val body = try {
                e.response()?.errorBody()?.string()?.take(200)
            } catch (_: Exception) {
                null
            }
            val msg = body?.let { extractDetail(it) }
                ?: "HTTP ${e.code()}"
            Log.w(TAG, "community API error: $msg", e)
            return Exception(msg)
        }
        Log.w(TAG, "community error", e)
        return Exception(e.message ?: e.toString())
    }

    private fun extractDetail(json: String): String? {
        // {"detail":"..."} or {"detail":[{"msg":...}]}
        val m = Regex("\"detail\"\\s*:\\s*\"([^\"]+)\"").find(json)
        if (m != null) return m.groupValues[1]
        return json.takeIf { it.isNotBlank() && it.length < 120 }
    }

    companion object {
        private const val TAG = "CommunityRepo"
    }
}
