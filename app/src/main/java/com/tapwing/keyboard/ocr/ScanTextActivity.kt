// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ocr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tapwing.keyboard.clipboard.ScreenshotMonitor
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import com.tapwing.keyboard.ui.theme.TapwingTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ScanTextActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefsRepo = TapwingPreferencesRepository(this)
        setContent {
            var prefs by remember { mutableStateOf(TapwingPrefs()) }
            LaunchedEffect(Unit) {
                prefs = prefsRepo.prefsFlow.first()
            }
            TapwingTheme(
                themeMode = prefs.themeMode,
                darkModePreference = prefs.darkMode
            ) {
                val uiLang = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]?.language.orEmpty()
                ScanTextScreen(
                    isGerman = prefs.activeLocale.startsWith("de") || uiLang == "de",
                    onInsertText = { text ->
                        OcrResultBus.publish(text)
                        finish()
                    },
                    onClose = { finish() }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanTextScreen(
    isGerman: Boolean,
    onInsertText: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var recognizedText by rememberSaveable { mutableStateOf("") }
    var statusText by rememberSaveable {
        mutableStateOf(
            if (isGerman) "Richte die Kamera auf Text und tippe auf Scannen."
            else "Point camera at text and tap Scan."
        )
    }
    var isScanning by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var hasTorch by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }
    val recognizer = remember {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    val recognizerDisposed = remember { AtomicBoolean(false) }
    val activeRecognitions = remember { AtomicInteger(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            recognizerDisposed.set(true)
            if (activeRecognitions.get() == 0) {
                runCatching { recognizer.close() }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (granted) {
            cameraError = null
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null && !isScanning) {
            isScanning = true
            scope.launch {
                try {
                    val extracted = ScreenshotMonitor.extractTextFromImageUri(context, uri)
                    if (extracted.isNotBlank()) {
                        recognizedText = extracted
                        statusText = if (isGerman) "Text aus Bild erkannt" else "Text extracted from image"
                    } else {
                        statusText = if (isGerman) "Kein Text im Bild gefunden" else "No text found in image"
                    }
                } finally {
                    isScanning = false
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isGerman) "Text scannen (OCR)" else "Scan Text (OCR)",
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = if (isGerman) "Zurück" else "Back"
                        )
                    }
                },
                actions = {
                    if (hasCameraPermission && hasTorch && boundCamera != null) {
                        IconButton(
                            onClick = {
                                val next = !torchEnabled
                                runCatching {
                                    boundCamera?.cameraControl?.enableTorch(next)
                                }.onSuccess {
                                    torchEnabled = next
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                contentDescription = if (isGerman) "Taschenlampe umschalten" else "Toggle flashlight"
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (hasCameraPermission && cameraError == null) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                            cameraProviderFuture.addListener({
                                val provider = runCatching { cameraProviderFuture.get() }.getOrElse { err ->
                                    boundCamera = null
                                    hasTorch = false
                                    cameraError = if (isGerman) {
                                        "Kamera konnte nicht gestartet werden: ${err.localizedMessage ?: "Unbekannter Fehler"}"
                                    } else {
                                        "Failed to initialize camera: ${err.localizedMessage ?: "Unknown error"}"
                                    }
                                    return@addListener
                                }
                                val selector = when {
                                    runCatching { provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false) ->
                                        CameraSelector.DEFAULT_BACK_CAMERA
                                    runCatching { provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false) ->
                                        CameraSelector.DEFAULT_FRONT_CAMERA
                                    else -> null
                                }
                                if (selector == null) {
                                    boundCamera = null
                                    hasTorch = false
                                    cameraError = if (isGerman) {
                                        "Keine unterstützte Kamera gefunden. Nutze stattdessen die Bildauswahl."
                                    } else {
                                        "No supported camera found. Use the image picker instead."
                                    }
                                    return@addListener
                                }
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                runCatching {
                                    provider.unbindAll()
                                    val camera = provider.bindToLifecycle(
                                        lifecycleOwner,
                                        selector,
                                        preview,
                                        imageCapture
                                    )
                                    boundCamera = camera
                                    hasTorch = camera.cameraInfo.hasFlashUnit()
                                    torchEnabled = false
                                    cameraError = null
                                }.onFailure { err ->
                                    boundCamera = null
                                    hasTorch = false
                                    cameraError = if (isGerman) {
                                        "Kamera-Vorschau fehlgeschlagen: ${err.localizedMessage ?: "Unbekannter Fehler"}"
                                    } else {
                                        "Camera preview failed: ${err.localizedMessage ?: "Unknown error"}"
                                    }
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        }
                    )
                } else if (cameraError != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = cameraError.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = if (isGerman) {
                                "Kamerazugriff erforderlich, um gedruckten Text direkt einzuscannen."
                            } else {
                                "Camera permission is needed to scan printed text directly."
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                            Text(if (isGerman) "Kamera erlauben" else "Allow camera")
                        }
                        OutlinedButton(
                            onClick = {
                                val settingsIntent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { context.startActivity(settingsIntent) }
                            }
                        ) {
                            Text(if (isGerman) "App-Einstellungen öffnen" else "Open app settings")
                        }
                    }
                }

                if (isScanning) {
                    CircularProgressIndicator()
                }
            }

            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    OutlinedTextField(
                        value = recognizedText,
                        onValueChange = { recognizedText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp),
                        placeholder = {
                            Text(
                                if (isGerman) "Erkannter Text erscheint hier…"
                                else "Recognized text will appear here…"
                            )
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                galleryLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isScanning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isGerman) "Bild" else "Image")
                        }

                        Button(
                            onClick = {
                                if (isScanning) return@Button
                                if (!hasCameraPermission) {
                                    permissionLauncher.launch(Manifest.permission.CAMERA)
                                    return@Button
                                }
                                isScanning = true
                                imageCapture.takePicture(
                                    ContextCompat.getMainExecutor(context),
                                    object : ImageCapture.OnImageCapturedCallback() {
                                        @androidx.camera.core.ExperimentalGetImage
                                        override fun onCaptureSuccess(imageProxy: ImageProxy) {
                                            var handoffToTask = false
                                            try {
                                                val mediaImage = imageProxy.image
                                                if (mediaImage == null || recognizerDisposed.get()) {
                                                    isScanning = false
                                                    return
                                                }
                                                val input = InputImage.fromMediaImage(
                                                    mediaImage,
                                                    imageProxy.imageInfo.rotationDegrees
                                                )
                                                activeRecognitions.incrementAndGet()
                                                handoffToTask = true
                                                recognizer.process(input)
                                                    .addOnSuccessListener { result ->
                                                        if (recognizerDisposed.get()) return@addOnSuccessListener
                                                        val text = result.text.trim()
                                                        if (text.isNotEmpty()) {
                                                            recognizedText = text
                                                            statusText = if (isGerman) "Text erfolgreich erkannt" else "Text recognized"
                                                        } else {
                                                            statusText = if (isGerman) "Kein Text erkannt" else "No text detected"
                                                        }
                                                    }
                                                    .addOnFailureListener { err ->
                                                        if (!recognizerDisposed.get()) {
                                                            statusText = err.localizedMessage ?: "OCR Error"
                                                        }
                                                    }
                                                    .addOnCompleteListener {
                                                        imageProxy.close()
                                                        isScanning = false
                                                        val remaining = activeRecognitions.decrementAndGet()
                                                        if (recognizerDisposed.get() && remaining == 0) {
                                                            runCatching { recognizer.close() }
                                                        }
                                                    }
                                            } catch (err: Throwable) {
                                                isScanning = false
                                                statusText = err.localizedMessage ?: "OCR Error"
                                            } finally {
                                                if (!handoffToTask) {
                                                    imageProxy.close()
                                                }
                                            }
                                        }

                                        override fun onError(exception: ImageCaptureException) {
                                            isScanning = false
                                            statusText = exception.localizedMessage ?: "Capture error"
                                        }
                                    }
                                )
                            },
                            enabled = !isScanning && cameraError == null,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isGerman) "Scannen" else "Scan")
                        }
                    }

                    Button(
                        onClick = { onInsertText(recognizedText) },
                        enabled = recognizedText.isNotBlank() && !isScanning,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isGerman) "In Textfeld einfügen" else "Insert into field")
                    }
                }
            }
        }
    }
}
