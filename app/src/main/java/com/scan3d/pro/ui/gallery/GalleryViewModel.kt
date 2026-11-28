package com.scan3d.pro.ui.gallery

import android.app.Application
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scan3d.pro.App
import com.scan3d.pro.data.ScanMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as App).repository

    private val _scans = MutableStateFlow<List<ScanMeta>?>(null)
    val scans: StateFlow<List<ScanMeta>?> = _scans.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { _scans.value = withContext(Dispatchers.IO) { repo.list() } }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.delete(id) }
            refresh()
        }
    }

    suspend fun thumbnail(id: String): Bitmap? = withContext(Dispatchers.IO) { repo.loadThumbnail(id) }
}
