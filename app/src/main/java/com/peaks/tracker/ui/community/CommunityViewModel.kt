package com.peaks.tracker.ui.community

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.peaks.tracker.PeaksApplication
import com.peaks.tracker.data.model.CommunityComment
import com.peaks.tracker.data.model.CommunityTrail
import com.peaks.tracker.data.model.Track
import com.peaks.tracker.data.util.GpxExporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CommunityUiState(
    val isLoading: Boolean = false,
    val trails: List<CommunityTrail> = emptyList(),
    val selected: CommunityTrail? = null,
    val comments: List<CommunityComment> = emptyList(),
    val error: String? = null,
    val message: String? = null,
    val isLoggedIn: Boolean = false,
    val username: String? = null,
    val displayName: String? = null,
    val query: String = "",
    val activityFilter: String? = null,
    val difficultyFilter: String? = null,
    /** nearby | popular | recent */
    val sortMode: String = "popular",
    val authBusy: Boolean = false,
    val publishBusy: Boolean = false,
    val lastImportedTrackId: String? = null
)

class CommunityViewModel(application: Application) : AndroidViewModel(application) {
    private val container = PeaksApplication.from(application).container
    private val repo = container.communityRepository
    private val trackRepo = container.trackRepository
    private val locationService = container.locationService

    private val _state = MutableStateFlow(
        CommunityUiState(
            isLoggedIn = repo.isLoggedIn,
            username = repo.username,
            displayName = repo.displayName
        )
    )
    val state: StateFlow<CommunityUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun clearMessage() {
        _state.update { it.copy(error = null, message = null, lastImportedTrackId = null) }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
    }

    fun setActivityFilter(activity: String?) {
        _state.update { it.copy(activityFilter = activity) }
        refresh()
    }

    fun setDifficultyFilter(difficulty: String?) {
        _state.update { it.copy(difficultyFilter = difficulty) }
        refresh()
    }

    fun setSortMode(sort: String) {
        _state.update { it.copy(sortMode = sort) }
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val loc = locationService.getLastGpsPoint()
            val sort = _state.value.sortMode
            val useGeo = sort == "nearby"
            val result = repo.listNearby(
                lat = if (useGeo || sort == "popular") loc?.latitude else null,
                lon = if (useGeo || sort == "popular") loc?.longitude else null,
                radiusM = if (useGeo) 200_000.0 else 500_000.0,
                activity = _state.value.activityFilter,
                difficulty = _state.value.difficultyFilter,
                query = _state.value.query.ifBlank { null },
                sort = sort
            )
            result.fold(
                onSuccess = { list ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            trails = list,
                            isLoggedIn = repo.isLoggedIn,
                            username = repo.username,
                            displayName = repo.displayName
                        )
                    }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(isLoading = false, error = e.message ?: "Load failed")
                    }
                }
            )
        }
    }

    fun login(username: String, password: String) {
        viewModelScope.launch {
            _state.update { it.copy(authBusy = true, error = null) }
            repo.login(username, password).fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            isLoggedIn = true,
                            username = repo.username,
                            displayName = repo.displayName,
                            message = "Logged in as ${repo.username}"
                        )
                    }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(authBusy = false, error = e.message ?: "Login failed")
                    }
                }
            )
        }
    }

    fun register(username: String, password: String, displayName: String?) {
        viewModelScope.launch {
            _state.update { it.copy(authBusy = true, error = null) }
            repo.register(username, password, displayName).fold(
                onSuccess = {
                    _state.update {
                        it.copy(
                            authBusy = false,
                            isLoggedIn = true,
                            username = repo.username,
                            displayName = repo.displayName,
                            message = "Account created"
                        )
                    }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(authBusy = false, error = e.message ?: "Register failed")
                    }
                }
            )
        }
    }

    fun logout() {
        repo.logout()
        _state.update {
            it.copy(isLoggedIn = false, username = null, displayName = null, message = "Logged out")
        }
    }

    fun openTrail(id: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val detail = repo.getTrail(id)
            val comments = repo.comments(id)
            detail.fold(
                onSuccess = { t ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            selected = t,
                            comments = comments.getOrDefault(emptyList())
                        )
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }

    fun closeDetail() {
        _state.update { it.copy(selected = null, comments = emptyList()) }
    }

    fun toggleLike() {
        val id = _state.value.selected?.id ?: return
        if (!repo.isLoggedIn) {
            _state.update { it.copy(error = "Login required to like") }
            return
        }
        viewModelScope.launch {
            repo.toggleLike(id).fold(
                onSuccess = { res ->
                    _state.update { s ->
                        s.copy(
                            selected = s.selected?.copy(
                                liked_by_me = res.liked,
                                likes_count = res.likes_count
                            ),
                            trails = s.trails.map {
                                if (it.id == id) it.copy(likes_count = res.likes_count) else it
                            }
                        )
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(error = e.message) }
                }
            )
        }
    }

    fun addComment(body: String) {
        val id = _state.value.selected?.id ?: return
        if (!repo.isLoggedIn) {
            _state.update { it.copy(error = "Login required to comment") }
            return
        }
        viewModelScope.launch {
            repo.addComment(id, body).fold(
                onSuccess = { c ->
                    _state.update {
                        it.copy(
                            comments = it.comments + c,
                            selected = it.selected?.copy(
                                comments_count = (it.selected.comments_count) + 1
                            )
                        )
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(error = e.message) }
                }
            )
        }
    }

    fun reportTrail(reason: String, details: String = "") {
        val id = _state.value.selected?.id ?: return
        viewModelScope.launch {
            repo.report(id, reason, details).fold(
                onSuccess = {
                    _state.update {
                        it.copy(message = "Report submitted")
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(error = e.message) }
                }
            )
        }
    }

    fun uploadPhoto(bytes: ByteArray, filename: String = "photo.jpg") {
        val id = _state.value.selected?.id ?: return
        if (!repo.isLoggedIn) {
            _state.update { it.copy(error = "Login required to upload photos") }
            return
        }
        viewModelScope.launch {
            repo.uploadPhoto(id, bytes, filename).fold(
                onSuccess = { photo ->
                    _state.update { s ->
                        val sel = s.selected
                        val photos = (sel?.photos.orEmpty()) + photo
                        s.copy(
                            selected = sel?.copy(photos = photos),
                            message = "Photo uploaded"
                        )
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(error = e.message) }
                }
            )
        }
    }

    /**
     * Download community trail GPX → save as local track → return id for map apply.
     */
    fun importAndApply(trailId: String) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            repo.downloadGpx(trailId).fold(
                onSuccess = { gpx ->
                    val track = GpxExporter.fromGpx(gpx)
                    if (track == null) {
                        _state.update { it.copy(isLoading = false, error = "Could not parse GPX") }
                        return@fold
                    }
                    // Prefer community title if GPX name is generic
                    val named = if (track.name.isBlank() || track.name == "Route") {
                        val title = _state.value.selected?.title
                            ?: _state.value.trails.find { it.id == trailId }?.title
                        if (title != null) track.copy(name = title) else track
                    } else track
                    trackRepo.saveTrack(named)
                    _state.update {
                        it.copy(
                            isLoading = false,
                            // lastImportedTrackId alone triggers map apply in the UI
                            lastImportedTrackId = named.id
                        )
                    }
                },
                onFailure = { e ->
                    _state.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }

    fun publishTrack(
        track: Track,
        title: String,
        description: String,
        activity: String,
        difficulty: String,
        visibility: String = com.peaks.tracker.data.util.PublishPrivacy.DEFAULT_VISIBILITY
    ) {
        viewModelScope.launch {
            if (!repo.isLoggedIn) {
                _state.update { it.copy(error = "Login required to publish") }
                return@launch
            }
            _state.update { it.copy(publishBusy = true, error = null) }
            repo.publishTrack(
                track = track,
                title = title,
                description = description,
                activity = activity,
                difficulty = difficulty,
                visibility = visibility
            ).fold(
                onSuccess = { t ->
                    _state.update {
                        it.copy(
                            publishBusy = false,
                            message = "Published: ${t.title}",
                            trails = listOf(t) + it.trails
                        )
                    }
                },
                onFailure = { e ->
                    _state.update {
                        it.copy(publishBusy = false, error = e.message ?: "Publish failed")
                    }
                }
            )
        }
    }
}
