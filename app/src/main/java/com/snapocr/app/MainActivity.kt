package com.snapocr.app

import android.Manifest
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Size
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.exifinterface.media.ExifInterface
import com.snapocr.app.databinding.ActivityMainBinding
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var ocrEngine: OcrEngine
    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var isTorchOn = false
    private var capturedBitmap: Bitmap? = null
    private var lastOcrResult: OcrResult? = null
    private var granularity = Granularity.LINE
    private var isResultMode = false
    private var isBusy = false

    private val requestPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        showPermOverlay(!granted)
        if (granted) startCamera()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        cameraExecutor = Executors.newSingleThreadExecutor()
        ocrEngine = MlKitOcrEngine()
        setupControls()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isResultMode) returnToCamera() else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            showPermOverlay(false); startCamera()
        } else requestPerm.launch(Manifest.permission.CAMERA)
    }

    private fun setupControls() {
        binding.btnCapture.setOnClickListener { if (!isBusy) capturePhoto() }
        binding.btnFlash.setOnClickListener {
            val cam = camera ?: return@setOnClickListener
            if (!cam.cameraInfo.hasFlashUnit()) return@setOnClickListener
            isTorchOn = !isTorchOn
            cam.cameraControl.enableTorch(isTorchOn)
            binding.btnFlash.setImageResource(if (isTorchOn) R.drawable.ic_flash_on else R.drawable.ic_flash_off)
        }
        binding.btnRetake.setOnClickListener { returnToCamera() }
        binding.btnGranularity.setOnClickListener {
            granularity = if (granularity == Granularity.LINE) Granularity.BLOCK else Granularity.LINE
            val res = lastOcrResult ?: return@setOnClickListener
            val bmp = capturedBitmap ?: return@setOnClickListener
            val regions = activeRegions(res)
            binding.ocrOverlay.setOcrData(bmp.width, bmp.height, regions)
            binding.btnGranularity.text = getString(if (granularity == Granularity.LINE) R.string.mode_lines else R.string.mode_blocks)
            binding.txtHint.text = getString(R.string.tap_box_hint, regions.size)
        }
        binding.btnCopyAll.setOnClickListener {
            val res = lastOcrResult ?: return@setOnClickListener
            val txt = res.fullText.ifBlank { OcrEngine.sortForReadingOrder(res.lines).joinToString("\n") { it.text } }
            copyText(txt, getString(R.string.copied_all))
        }
        binding.btnCopySelected.setOnClickListener {
            val sel = binding.ocrOverlay.getSelectedRegions()
            if (sel.isNotEmpty()) copyText(sel.joinToString("\n") { it.text }, getString(R.string.copied_selected))
        }
        binding.btnClearSelection.setOnClickListener { binding.ocrOverlay.clearSelection() }
        binding.btnGrantPermission.setOnClickListener {
            if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) requestPerm.launch(Manifest.permission.CAMERA)
            else startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        binding.ocrOverlay.onSelectionChanged = { sel ->
            binding.selectionCard.isVisible = sel.isNotEmpty()
            binding.txtHint.isVisible = sel.isEmpty()
            if (sel.isNotEmpty()) binding.txtSelectedText.text = sel.joinToString("\n") { it.text }
        }
    }

    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED && binding.permissionContainer.isVisible) {
            showPermOverlay(false); if (!isResultMode) startCamera()
        }
    }

    private fun showPermOverlay(show: Boolean) {
        binding.permissionContainer.isVisible = show
        binding.cameraControls.isVisible = !show && !isResultMode
    }

    private fun startCamera() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                val provider = future.get(); cameraProvider = provider
                val resSel = ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(1600, 1200), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                ).build()
                val preview = Preview.Builder().setResolutionSelector(resSel).build().also { it.surfaceProvider = binding.previewView.surfaceProvider }
                val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setResolutionSelector(resSel).build()
                imageCapture = capture
                provider.unbindAll()
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                binding.btnFlash.isVisible = camera?.cameraInfo?.hasFlashUnit() == true
                isTorchOn = false; binding.btnFlash.setImageResource(R.drawable.ic_flash_off)
            } catch (e: Exception) {
                Toast.makeText(this, getString(R.string.error_camera_init, e.localizedMessage ?: ""), Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun decodeUpright(file: File): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while ((max(opts.outWidth, opts.outHeight) / sample) > 2400) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val deg = try {
            when (ExifInterface(file.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) { 0 }
        if (deg == 0) return bmp
        val rot = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg.toFloat()) }, true)
        if (rot != bmp) bmp.recycle()
        return rot
    }

    private fun capturePhoto() {
        val cap = imageCapture ?: return
        isBusy = true; binding.progressBar.isVisible = true; binding.btnCapture.isEnabled = false
        val tmp = File(cacheDir, "ocr_capture.jpg")
        cap.takePicture(ImageCapture.OutputFileOptions.Builder(tmp).build(), cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(out: ImageCapture.OutputFileResults) {
                    val bmp = try { decodeUpright(tmp) } finally { tmp.delete() }
                    runOnUiThread {
                        if (bmp == null) { finishBusy(); Toast.makeText(this@MainActivity, R.string.error_image_decode, Toast.LENGTH_LONG).show(); return@runOnUiThread }
                        enterResultMode(bmp); runOcr(bmp)
                    }
                }
                override fun onError(ex: ImageCaptureException) {
                    tmp.delete()
                    runOnUiThread { finishBusy(); Toast.makeText(this@MainActivity, getString(R.string.error_capture_failed, ex.localizedMessage ?: ""), Toast.LENGTH_LONG).show() }
                }
            })
    }

    private fun enterResultMode(bmp: Bitmap) {
        isResultMode = true; cameraProvider?.unbindAll(); camera = null; isTorchOn = false
        capturedBitmap?.recycle(); capturedBitmap = bmp
        binding.previewView.isVisible = false; binding.cameraControls.isVisible = false
        binding.resultContainer.isVisible = true; binding.resultTopBar.isVisible = true
        binding.capturedImageView.setImageBitmap(bmp)
        binding.ocrOverlay.setOcrData(bmp.width, bmp.height, emptyList())
        binding.selectionCard.isVisible = false; binding.txtHint.isVisible = true
        binding.txtHint.text = getString(R.string.recognizing_text); binding.btnCopyAll.isEnabled = false
    }

    private fun runOcr(bmp: Bitmap) {
        ocrEngine.recognize(bmp, onSuccess = { res ->
            if (!isResultMode) return@recognize
            finishBusy(); lastOcrResult = res
            val regions = activeRegions(res)
            binding.ocrOverlay.setOcrData(bmp.width, bmp.height, regions)
            binding.btnCopyAll.isEnabled = res.fullText.isNotBlank() || regions.isNotEmpty()
            binding.btnGranularity.isVisible = res.blocks.isNotEmpty() && res.lines.isNotEmpty()
            binding.btnGranularity.text = getString(if (granularity == Granularity.LINE) R.string.mode_lines else R.string.mode_blocks)
            binding.txtHint.isVisible = true
            binding.txtHint.text = if (regions.isEmpty()) getString(R.string.no_text_detected) else getString(R.string.tap_box_hint, regions.size)
        }, onError = { err ->
            if (!isResultMode) return@recognize
            finishBusy()
            val msg = if (MlKitOcrEngine.isModelDownloading(err)) getString(R.string.error_model_downloading)
            else getString(R.string.error_ocr_failed, err.localizedMessage ?: "")
            binding.txtHint.isVisible = true; binding.txtHint.text = msg
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        })
    }

    private fun activeRegions(res: OcrResult) = if (granularity == Granularity.LINE) res.lines.ifEmpty { res.blocks } else res.blocks.ifEmpty { res.lines }

    private fun returnToCamera() {
        isResultMode = false; isBusy = false; lastOcrResult = null
        binding.ocrOverlay.setOcrData(0, 0, emptyList()); binding.capturedImageView.setImageDrawable(null)
        capturedBitmap?.recycle(); capturedBitmap = null
        binding.resultContainer.isVisible = false; binding.resultTopBar.isVisible = false
        binding.selectionCard.isVisible = false; binding.progressBar.isVisible = false
        binding.previewView.isVisible = true; binding.cameraControls.isVisible = true; binding.btnCapture.isEnabled = true
        startCamera()
    }

    private fun copyText(text: String, msg: String) {
        if (text.isBlank()) return
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("OCR", text))
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun finishBusy() { isBusy = false; binding.progressBar.isVisible = false; binding.btnCapture.isEnabled = true }

    override fun onDestroy() {
        super.onDestroy(); cameraProvider?.unbindAll(); ocrEngine.close(); cameraExecutor.shutdown()
        capturedBitmap?.recycle(); capturedBitmap = null
    }
}
