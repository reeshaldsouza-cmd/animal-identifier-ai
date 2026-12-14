package com.example.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AnimalIdentifierRepository
import com.example.data.ImageLoadResult
import com.example.data.ImageLoader
import com.example.model.AnimalAnalysisOutcome
import com.example.model.AnimalIdentification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "AnimalIdViewModel"

sealed interface AnimalIdentifierUiState {
    data class Home(
        val selectedPhoto: Bitmap? = null,
        val selectedFileName: String? = null,
        val isLoadingPreview: Boolean = false,
        val previewError: String? = null
    ) : AnimalIdentifierUiState

    data class Analyzing(val photo: Bitmap) : AnimalIdentifierUiState

    data class Identified(
        val photo: Bitmap,
        val result: AnimalIdentification
    ) : AnimalIdentifierUiState

    data class NotAnAnimal(
        val photo: Bitmap,
        val message: String
    ) : AnimalIdentifierUiState

    data class Error(
        val photo: Bitmap?,
        val message: String
    ) : AnimalIdentifierUiState
}

class AnimalIdentifierViewModel(
    private val repository: AnimalIdentifierRepository = AnimalIdentifierRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow<AnimalIdentifierUiState>(AnimalIdentifierUiState.Home())
    val uiState: StateFlow<AnimalIdentifierUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var lastSubmittedBitmap: Bitmap? = null
    private var lastFileName: String? = null

    fun selectPhotoUri(context: Context, uri: Uri) {
        activeJob?.cancel()
        val appContext = context.applicationContext
        val previousHome = _uiState.value as? AnimalIdentifierUiState.Home

        activeJob = viewModelScope.launch {
            _uiState.value = AnimalIdentifierUiState.Home(
                selectedPhoto = previousHome?.selectedPhoto,
                selectedFileName = previousHome?.selectedFileName,
                isLoadingPreview = true,
                previewError = null
            )

            try {
                when (val result = ImageLoader.loadImageFromUri(appContext, uri)) {
                    is ImageLoadResult.Success -> {
                        lastSubmittedBitmap = result.image.bitmap
                        lastFileName = result.image.displayName
                        _uiState.value = AnimalIdentifierUiState.Home(
                            selectedPhoto = result.image.bitmap,
                            selectedFileName = result.image.displayName,
                            isLoadingPreview = false,
                            previewError = null
                        )
                    }
                    is ImageLoadResult.Failure -> {
                        _uiState.value = AnimalIdentifierUiState.Home(
                            selectedPhoto = previousHome?.selectedPhoto,
                            selectedFileName = previousHome?.selectedFileName,
                            isLoadingPreview = false,
                            previewError = result.reason
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load selected image preview", e)
                _uiState.value = AnimalIdentifierUiState.Home(
                    selectedPhoto = previousHome?.selectedPhoto,
                    selectedFileName = previousHome?.selectedFileName,
                    isLoadingPreview = false,
                    previewError = e.localizedMessage
                        ?: "Could not read the selected image. Please try another JPG or PNG file."
                )
            }
        }
    }

    fun selectPhotoUrl(rawUrl: String) {
        activeJob?.cancel()
        val previousHome = _uiState.value as? AnimalIdentifierUiState.Home

        activeJob = viewModelScope.launch {
            _uiState.value = AnimalIdentifierUiState.Home(
                selectedPhoto = previousHome?.selectedPhoto,
                selectedFileName = previousHome?.selectedFileName,
                isLoadingPreview = true,
                previewError = null
            )

            try {
                when (val result = ImageLoader.loadImageFromUrl(rawUrl)) {
                    is ImageLoadResult.Success -> {
                        lastSubmittedBitmap = result.image.bitmap
                        lastFileName = result.image.displayName
                        _uiState.value = AnimalIdentifierUiState.Home(
                            selectedPhoto = result.image.bitmap,
                            selectedFileName = result.image.displayName,
                            isLoadingPreview = false,
                            previewError = null
                        )
                    }
                    is ImageLoadResult.Failure -> {
                        _uiState.value = AnimalIdentifierUiState.Home(
                            selectedPhoto = previousHome?.selectedPhoto,
                            selectedFileName = previousHome?.selectedFileName,
                            isLoadingPreview = false,
                            previewError = result.reason
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load image from URL", e)
                _uiState.value = AnimalIdentifierUiState.Home(
                    selectedPhoto = previousHome?.selectedPhoto,
                    selectedFileName = previousHome?.selectedFileName,
                    isLoadingPreview = false,
                    previewError = e.localizedMessage
                        ?: "Could not load an image from that link."
                )
            }
        }
    }

    fun clearSelectedPreview() {
        activeJob?.cancel()
        activeJob = null
        lastSubmittedBitmap = null
        lastFileName = null
        _uiState.value = AnimalIdentifierUiState.Home()
    }

    fun analyseSelectedPhoto() {
        val currentHome = _uiState.value as? AnimalIdentifierUiState.Home
        val bitmap = currentHome?.selectedPhoto ?: lastSubmittedBitmap ?: return
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            runIdentification(bitmap)
        }
    }

    fun retryLastPhoto() {
        val bitmap = lastSubmittedBitmap ?: run {
            resetToHome()
            return
        }
        activeJob?.cancel()
        activeJob = viewModelScope.launch {
            runIdentification(bitmap)
        }
    }

    fun showPreviewError(message: String) {
        val previousHome = _uiState.value as? AnimalIdentifierUiState.Home
        _uiState.value = AnimalIdentifierUiState.Home(
            selectedPhoto = previousHome?.selectedPhoto,
            selectedFileName = previousHome?.selectedFileName,
            isLoadingPreview = false,
            previewError = message
        )
    }

    fun cancelAnalysis() {
        activeJob?.cancel()
        activeJob = null
        _uiState.value = AnimalIdentifierUiState.Home(
            selectedPhoto = lastSubmittedBitmap,
            selectedFileName = lastFileName,
            isLoadingPreview = false,
            previewError = null
        )
    }

    fun resetToHome() {
        activeJob?.cancel()
        activeJob = null
        lastSubmittedBitmap = null
        lastFileName = null
        _uiState.value = AnimalIdentifierUiState.Home()
    }

    private suspend fun runIdentification(bitmap: Bitmap) {
        _uiState.value = AnimalIdentifierUiState.Analyzing(bitmap)
        try {
            when (val outcome = repository.identifyAnimal(bitmap)) {
                is AnimalAnalysisOutcome.AnimalFound -> {
                    _uiState.value = AnimalIdentifierUiState.Identified(
                        photo = bitmap,
                        result = outcome.identification
                    )
                }
                is AnimalAnalysisOutcome.NotAnAnimal -> {
                    _uiState.value = AnimalIdentifierUiState.NotAnAnimal(
                        photo = bitmap,
                        message = outcome.message
                    )
                }
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Animal identification timed out after fallback", e)
            _uiState.value = AnimalIdentifierUiState.Error(
                photo = bitmap,
                message = "Analysis timed out. Please check your internet connection and try again."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Animal identification failed", e)
            _uiState.value = AnimalIdentifierUiState.Error(
                photo = bitmap,
                message = e.localizedMessage
                    ?: "Could not analyze the photo right now. Please try again."
            )
        }
    }
}
