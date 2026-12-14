package com.example

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.data.ImageLoader
import com.example.ui.components.BotanicalBackdrop
import com.example.ui.screens.AnalyzingScreen
import com.example.ui.screens.AnimalResultScreen
import com.example.ui.screens.ErrorScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.NotAnAnimalScreen
import com.example.ui.theme.AnimalIdentifierTheme
import com.example.viewmodel.AnimalIdentifierUiState
import com.example.viewmodel.AnimalIdentifierViewModel

private val SUPPORTED_IMAGE_MIME_TYPES = arrayOf("image/jpeg", "image/png")

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase operations
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        // STEP 2: Render Compose UI
        setContent {
            AnimalIdentifierTheme {
                AnimalIdentifierApp()
            }
        }
    }
}

@Composable
fun AnimalIdentifierApp(
    viewModel: AnimalIdentifierViewModel = viewModel()
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    // Use Android Storage Access Framework file picker (JPG/JPEG/PNG) instead of the Android photo gallery
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.selectPhotoUri(context, uri)
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val capturedUri = pendingCameraUri
        pendingCameraUri = null
        if (success && capturedUri != null) {
            viewModel.selectPhotoUri(context, capturedUri)
        }
    }

    val launchFilePicker = {
        filePickerLauncher.launch(SUPPORTED_IMAGE_MIME_TYPES)
    }

    val launchCamera = {
        try {
            val uri = ImageLoader.createCameraPhotoUri(context)
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingCameraUri = null
            viewModel.showPreviewError(context.getString(R.string.error_camera_unavailable))
        } catch (e: Exception) {
            pendingCameraUri = null
            viewModel.showPreviewError(
                e.localizedMessage ?: context.getString(R.string.error_camera_unavailable)
            )
        }
    }

    BackHandler(enabled = uiState !is AnimalIdentifierUiState.Home) {
        viewModel.resetToHome()
    }

    BotanicalBackdrop(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = uiState,
            contentKey = { it::class },
            transitionSpec = {
                fadeIn(animationSpec = tween(260)) togetherWith fadeOut(animationSpec = tween(200))
            },
            label = "animal_identifier_state"
        ) { state ->
            when (state) {
                is AnimalIdentifierUiState.Home -> {
                    HomeScreen(
                        selectedPhoto = state.selectedPhoto,
                        selectedFileName = state.selectedFileName,
                        isLoadingPreview = state.isLoadingPreview,
                        previewError = state.previewError,
                        onChooseImageFileClick = launchFilePicker,
                        onTakePhotoClick = launchCamera,
                        onLoadImageUrl = { url -> viewModel.selectPhotoUrl(url) },
                        onAnalyseClick = { viewModel.analyseSelectedPhoto() },
                        onClearPreviewClick = { viewModel.clearSelectedPreview() }
                    )
                }

                is AnimalIdentifierUiState.Analyzing -> {
                    AnalyzingScreen(
                        photo = state.photo,
                        onCancelClick = { viewModel.cancelAnalysis() }
                    )
                }

                is AnimalIdentifierUiState.Identified -> {
                    AnimalResultScreen(
                        photo = state.photo,
                        result = state.result,
                        onIdentifyAnotherClick = { viewModel.resetToHome() },
                        onUploadNewPhotoClick = launchFilePicker
                    )
                }

                is AnimalIdentifierUiState.NotAnAnimal -> {
                    NotAnAnimalScreen(
                        photo = state.photo,
                        message = state.message,
                        onIdentifyAnotherClick = { viewModel.resetToHome() },
                        onUploadNewPhotoClick = launchFilePicker
                    )
                }

                is AnimalIdentifierUiState.Error -> {
                    ErrorScreen(
                        photo = state.photo,
                        message = state.message,
                        onRetryClick = { viewModel.retryLastPhoto() },
                        onIdentifyAnotherClick = { viewModel.resetToHome() }
                    )
                }
            }
        }
    }
}
