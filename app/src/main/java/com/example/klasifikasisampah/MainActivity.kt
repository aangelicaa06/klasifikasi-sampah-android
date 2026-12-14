package com.example.klasifikasisampah

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel

class MainActivity : AppCompatActivity() {
    private lateinit var interpreter: Interpreter
    private lateinit var labels: List<String>
    private lateinit var ivPreview: ImageView
    private lateinit var tvResult: TextView
    private lateinit var tvConfidence: TextView
    private lateinit var tvInferenceTime: TextView
    private lateinit var tvGuide: TextView

    private val MODEL_NAME = "model_sampah_quant.tflite"
    private val INPUT_SIZE = 224
    private val CONFIDENCE_THRESHOLD = 0.60f

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) { ivPreview.setImageBitmap(bitmap); classifyImage(bitmap) }
    }
    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) { val bitmap = uriToBitmap(uri); ivPreview.setImageBitmap(bitmap); classifyImage(bitmap) }
    }
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) cameraLauncher.launch(null)
        else Toast.makeText(this, "Izin kamera diperlukan", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        ivPreview = findViewById(R.id.ivPreview)
        tvResult = findViewById(R.id.tvResult)
        tvConfidence = findViewById(R.id.tvConfidence)
        tvInferenceTime = findViewById(R.id.tvInferenceTime)
        tvGuide = findViewById(R.id.tvGuide)

        interpreter = Interpreter(loadModelFile(MODEL_NAME))
        labels = assets.open("labels.txt").bufferedReader().readLines().filter { it.isNotBlank() }

        findViewById<Button>(R.id.btnCamera).setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                cameraLauncher.launch(null)
            else permissionLauncher.launch(Manifest.permission.CAMERA)
        }
        findViewById<Button>(R.id.btnGallery).setOnClickListener { galleryLauncher.launch("image/*") }
    }

    private fun loadModelFile(modelName: String): MappedByteBuffer {
        val fd = assets.openFd(modelName)
        return FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
    }

    private fun uriToBitmap(uri: Uri): Bitmap {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri))
        else @Suppress("DEPRECATION") MediaStore.Images.Media.getBitmap(contentResolver, uri)
        return raw.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun preprocessBitmap(bitmap: Bitmap): ByteBuffer {
        val resized = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        val buffer = ByteBuffer.allocateDirect(4 * INPUT_SIZE * INPUT_SIZE * 3).order(ByteOrder.nativeOrder())
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        for (pixel in pixels) {
            buffer.putFloat(((pixel shr 16 and 0xFF) - 127.5f) / 127.5f)
            buffer.putFloat(((pixel shr 8 and 0xFF) - 127.5f) / 127.5f)
            buffer.putFloat(((pixel and 0xFF) - 127.5f) / 127.5f)
        }
        return buffer
    }

    private fun classifyImage(bitmap: Bitmap) {
        val inputBuffer = preprocessBitmap(bitmap)
        val output = Array(1) { FloatArray(labels.size) }
        val start = SystemClock.elapsedRealtimeNanos()
        interpreter.run(inputBuffer, output)
        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0

        val probs = output[0]
        var maxIdx = 0
        for (i in 1 until probs.size) if (probs[i] > probs[maxIdx]) maxIdx = i
        val maxProb = probs[maxIdx]

        tvInferenceTime.text = String.format("Waktu Inferensi: %.2f ms", elapsedMs)
        if (maxProb < CONFIDENCE_THRESHOLD) {
            tvResult.text = "Kategori: Tidak Dikenali"
            tvConfidence.text = String.format("Tingkat Keyakinan: %.2f%% (Di bawah ambang batas)", maxProb * 100f)
            tvGuide.text = "Cara Pemilahan: Objek kurang jelas. Silakan foto ulang dengan pencahayaan cukup."
        } else {
            val label = labels[maxIdx]
            tvResult.text = "Kategori: ${formatLabelName(label)}"
            tvConfidence.text = String.format("Tingkat Keyakinan: %.2f%%", maxProb * 100f)
            tvGuide.text = "Cara Pemilahan:\n${getSortingGuide(label)}"
        }
    }

    private fun formatLabelName(raw: String) = when (raw.lowercase()) {
        "b3" -> "Sampah B3 (Bahan Berbahaya & Beracun)"
        "kaca" -> "Sampah Kaca"
        "kertas_kardus" -> "Sampah Kertas / Kardus"
        "logam" -> "Sampah Logam"
        "organik" -> "Sampah Organik"
        "plastik" -> "Sampah Plastik"
        else -> raw
    }

    private fun getSortingGuide(raw: String) = when (raw.lowercase()) {
        "b3" -> "Pisahkan dalam wadah tertutup dan kering. Serahkan ke dropbox sampah B3 atau fasilitas limbah khusus."
        "kaca" -> "Kosongkan isi, bilas bersih, pisahkan tutup logam/plastik, dan bungkus pecahan kaca dengan kertas tebal."
        "kertas_kardus" -> "Pastikan kering dan tidak berminyak, lipat pipih agar hemat ruang, lalu kumpulkan untuk didaur ulang."
        "logam" -> "Kosongkan dan bilas kaleng/wadah logam, pipihkan jika memungkinkan, lalu simpan di wadah anorganik kering."
        "organik" -> "Pisahkan dari plastik, tiriskan air berlebih, dan olah menjadi kompos, eco-enzyme, atau pakan maggot."
        "plastik" -> "Kosongkan isi, bilas ringan, keringkan, dan remukkan botol/kemasan plastik sebelum didaur ulang."
        else -> "Pastikan sampah bersih sebelum dipilah sesuai jenis materialnya."
    }

    override fun onDestroy() { super.onDestroy(); interpreter.close() }
}
