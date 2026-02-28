package com.example.soundrecorder
import com.example.soundapp.R

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import androidx.activity.enableEdgeToEdge
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Bundle
import android.os.CountDownTimer
import android.os.Environment
import android.os.Handler // Added for buffer delay, though CountDownTimer is used
import android.os.Looper // Added for Handler, though CountDownTimer is used
import android.provider.Settings // Added for Device ID
import android.util.Log
import android.view.View
import android.widget.Button
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
// import java.util.UUID // No longer needed for filename ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job // Added import
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


class MainActivity : AppCompatActivity(), RecordingsAdapter.OnItemClickListener {

    private lateinit var spinnerDirection: Spinner
    private lateinit var radioGroupDuration: RadioGroup
    private lateinit var radioButton2sec: RadioButton
    private lateinit var radioButton3sec: RadioButton
    private lateinit var spinnerDistance: Spinner // Added
    private lateinit var spinnerBufferTime: Spinner // Added
    private lateinit var buttonRecord: Button
    private lateinit var textViewStatus: TextView
    private lateinit var textRecordingCount: TextView
    private lateinit var buttonDownloadAll: Button
    private lateinit var recyclerViewRecordings: RecyclerView
    private lateinit var recordingsAdapter: RecordingsAdapter
    private lateinit var buttonShare: Button

    private var audioRecord: AudioRecord? = null
    private var mediaPlayer: MediaPlayer? = null
    private var currentlyPlayingFileName: String? = null
    private var isPaused: Boolean = false
    private var isRecording = false
    private var recordingJob: Job? = null // Added for managing recording coroutine
    private var outputFilePath: String? = null
    private var bufferTimer: CountDownTimer? = null // Added for buffer time
    private var beepMediaPlayer: MediaPlayer? = null

    private val recordAudioPermissionRequestCode = 101

    // Audio configuration
    private val sampleRate = 44100
    private val channelConfig = AudioFormat.CHANNEL_IN_STEREO // 2 channels
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    private val bufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        spinnerDirection = findViewById(R.id.spinnerDirection)
        radioGroupDuration = findViewById(R.id.radioGroupDuration)
        radioButton2sec = findViewById(R.id.radioButton2sec)
        radioButton3sec = findViewById(R.id.radioButton3sec)
        spinnerDistance = findViewById(R.id.spinnerDistance) // Added
        spinnerBufferTime = findViewById(R.id.spinnerBufferTime) // Added
        buttonRecord = findViewById(R.id.buttonRecord)
        textViewStatus = findViewById(R.id.textViewStatus)
        recyclerViewRecordings = findViewById(R.id.recyclerViewRecordings)
        buttonShare = findViewById(R.id.buttonShare) // Initialize share button
        textRecordingCount = findViewById(R.id.textRecordingCount)
        buttonDownloadAll = findViewById(R.id.buttonDownloadAll)
        
        buttonDownloadAll.setOnClickListener {
            shareAllRecordings()
        }


        setupRecyclerView()
        loadRecordings()

        buttonRecord.setOnClickListener {
            if (isRecording) {
                stopRecording()
            } else {
                startRecordingFlow()
            }
        }

        buttonShare.setOnClickListener {
            shareSelectedRecordings()
        }
        updateUI()
    }

    private fun updateUI() {
        Log.d("DEBUG_UI", "updateUI: Called. isRecording = $isRecording, buttonRecord.isEnabled (entry) = ${buttonRecord.isEnabled}")
        if (isRecording) {
            buttonRecord.text = getString(R.string.button_stop_recording)
            buttonRecord.isEnabled = true // Ensure "Stop Recording" is clickable
            // Let's log its current state.
            Log.d("DEBUG_UI", "updateUI: isRecording=true. buttonRecord.isEnabled = ${buttonRecord.isEnabled}")
            textViewStatus.text = getString(R.string.status_recording)
            spinnerDirection.isEnabled = false
            radioGroupDuration.isEnabled = false
            radioButton2sec.isEnabled = false
            radioButton3sec.isEnabled = false
            spinnerDistance.isEnabled = false // Added
            spinnerBufferTime.isEnabled = false // Added
        } else {
            buttonRecord.text = getString(R.string.button_start_recording)
            buttonRecord.isEnabled = true // Ensure "Start Recording" is clickable
            // Let's log its current state.
            Log.d("DEBUG_UI", "updateUI: isRecording=false. buttonRecord.isEnabled = ${buttonRecord.isEnabled}")
            // textViewStatus.text is handled by specific flows or remains from previous state
            spinnerDirection.isEnabled = true
            radioGroupDuration.isEnabled = true
            radioButton2sec.isEnabled = true
            radioButton3sec.isEnabled = true
            spinnerDistance.isEnabled = true // Added
            spinnerBufferTime.isEnabled = true // Added
        }
        Log.d("DEBUG_UI", "updateUI: Finished. buttonRecord.isEnabled (exit) = ${buttonRecord.isEnabled}")
    }

    private fun startRecordingFlow() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), recordAudioPermissionRequestCode)
        } else {
            startBufferTimeOrRecording()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == recordAudioPermissionRequestCode) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startBufferTimeOrRecording()
            } else {
                textViewStatus.text = getString(R.string.status_error, "Record permission denied")
                Toast.makeText(this, "Record permission denied", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun getUniqueDeviceID(): String {
        // Using ANDROID_ID as a unique device identifier.
        // Note: This ID can change on factory reset, or if the user has multiple profiles.
        // For most use cases, it's a good enough unique ID per device installation.
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        return androidId ?: "UnknownDeviceID" // Fallback if null
    }

    private fun generateRecordingFileName(): String {
        val selectedDirection = spinnerDirection.selectedItem.toString()
        val durationSec = if (radioGroupDuration.checkedRadioButtonId == R.id.radioButton2sec) "2Sec" else "3Sec" // Consistent casing
        val selectedDistance = spinnerDistance.selectedItem.toString().replace(" ", "") // "1 ft" -> "1ft"
        // Buffer time is not part of the filename as per requirements.

        val deviceID = getUniqueDeviceID()
        // Base filename format: <Direction>_<DeviceID>_<Duration>_<Distance>
        val baseFileName = "${selectedDirection}_${deviceID}_${durationSec}_${selectedDistance}"

        val storageDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        if (storageDir == null) {
            Log.e("MainActivity", "Storage directory is null, cannot generate unique filename.")
            return "${baseFileName}_ErrorNoStorage.wav" // Fallback filename
        }

        var counter = 0
        var finalFileName = "$baseFileName.wav"
        var file = File(storageDir, finalFileName)

        // Check for existing file and append (N) if necessary
        while (file.exists()) {
            counter++
            finalFileName = "${baseFileName}_($counter).wav"
            file = File(storageDir, finalFileName)
        }
        Log.d("MainActivity", "Generated filename: $finalFileName")
        return finalFileName
    }

    private fun startBufferTimeOrRecording() {
        val bufferTimeStr = spinnerBufferTime.selectedItem.toString() // e.g., "3 Seconds"
        val bufferTimeMillis = when (bufferTimeStr) {
            "3 Seconds" -> 3000L
            "5 Seconds" -> 5000L
            "10 Seconds" -> 10000L
            else -> 0L // "0 Seconds" or default
        }

        if (bufferTimeMillis > 0) {
            textViewStatus.text = "Starting in ${bufferTimeMillis / 1000}s..."
            // Disable UI elements during buffer countdown
            Log.d("DEBUG_UI", "startBufferTimeOrRecording: Disabling buttonRecord. Current isEnabled = ${buttonRecord.isEnabled}")
            buttonRecord.isEnabled = false
            spinnerDirection.isEnabled = false
            radioGroupDuration.isEnabled = false
            radioButton2sec.isEnabled = false
            radioButton3sec.isEnabled = false
            spinnerDistance.isEnabled = false
            spinnerBufferTime.isEnabled = false

            bufferTimer?.cancel() // Cancel any existing timer
            bufferTimer = object : CountDownTimer(bufferTimeMillis, 1000) {
                override fun onTick(millisUntilFinished: Long) {
                    val secondsRemaining = millisUntilFinished / 1000
                    textViewStatus.text = "Starting in ${secondsRemaining}s..."
                    if (secondsRemaining <= 2) {
                        playBeepSound()
                    }
                }

                override fun onFinish() {
                    textViewStatus.text = getString(R.string.status_recording) // Or "Starting..."
                    // Re-enablement of UI elements will be handled by updateUI() called within initiateActualRecording or its failure paths
                    initiateActualRecording()
                }
            }.start()
        } else {
            initiateActualRecording() // No buffer time, start recording immediately
        }
    }

    private fun initiateActualRecording() { // Renamed from initiateRecording
        if (bufferSize == AudioRecord.ERROR_BAD_VALUE || bufferSize == AudioRecord.ERROR) {
            Log.e("MainActivity", "Invalid buffer size: $bufferSize")
            textViewStatus.text = getString(R.string.status_error, "AudioRecord buffer error")
            Toast.makeText(this, "Failed to initialize recorder.", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            audioRecord = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufferSize)
                .build()
        } catch (e: SecurityException) {
            Log.e("MainActivity", "AudioRecord SecurityException: ${e.message}", e)
            textViewStatus.text = getString(R.string.status_error, "AudioRecord permission issue")
            Toast.makeText(this, "AudioRecord permission issue.", Toast.LENGTH_SHORT).show()
            return
        } catch (e: IllegalArgumentException) {
            Log.e("MainActivity", "AudioRecord IllegalArgumentException: ${e.message}", e)
            textViewStatus.text = getString(R.string.status_error, "AudioRecord configuration error")
            Toast.makeText(this, "AudioRecord configuration error.", Toast.LENGTH_SHORT).show()
            return
        }

        val durationMillis = if (radioGroupDuration.checkedRadioButtonId == R.id.radioButton2sec) 2000L else 3000L
        val fileName = generateRecordingFileName() // Use new filename generation

        // Saving to app-specific directory in Music.
        // For older APIs (<=28) WRITE_EXTERNAL_STORAGE is needed if getExternalFilesDir is on external primary.
        // For API 29+ no permission needed for app-specific dirs.
        val storageDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        if (storageDir == null) {
            Log.e("MainActivity", "External storage not available or not writable.")
            textViewStatus.text = getString(R.string.status_error, "Storage not available")
            Toast.makeText(this, "Storage not available.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
        outputFilePath = File(storageDir, fileName).absolutePath
        Log.d("MainActivity", "Output file: $outputFilePath")

        audioRecord?.let { rec ->
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                Log.e("MainActivity", "AudioRecord not initialized")
                textViewStatus.text = getString(R.string.status_error, "Recorder not initialized")
                Toast.makeText(this, "Recorder not initialized.", Toast.LENGTH_SHORT).show()
                rec.release()
                audioRecord = null
                return
            }

            isRecording = true
            updateUI()
            rec.startRecording()
            Log.d("DEBUG_REC", "initiateRecording: AudioRecord started. State: ${audioRecord?.recordingState}")

            recordingJob = GlobalScope.launch(Dispatchers.IO) { // Assign to recordingJob
                writeAudioDataToFile(outputFilePath!!, rec)
            }

            object : CountDownTimer(durationMillis, 1000) {
                override fun onTick(millisUntilFinished: Long) {
                    // Can update UI with remaining time if needed
                }
                override fun onFinish() {
                    if (isRecording) {
                        stopRecording()
                    }
                }
            }.start()

        } ?: run {
            Log.e("MainActivity", "AudioRecord is null before starting recording")
            textViewStatus.text = getString(R.string.status_error, "Recorder error")
        }
    }


    private suspend fun writeAudioDataToFile(filePath: String, recorder: AudioRecord) {
        Log.d("DEBUG_REC", "writeAudioDataToFile: Starting for $filePath")
        val data = ByteArray(bufferSize)
        var fos: FileOutputStream? = null
        try {
            fos = FileOutputStream(filePath)
            // Write WAV header placeholder (will be updated later)
            writeWavHeader(fos, 0, 0, 0) // Placeholder values

            var totalBytesRead = 0
            while (isRecording && recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val bytesRead = recorder.read(data, 0, bufferSize)
                Log.d("DEBUG_REC", "writeAudioDataToFile: bytesRead = $bytesRead")
                if (bytesRead > 0 && bytesRead != AudioRecord.ERROR_INVALID_OPERATION) {
                    fos.write(data, 0, bytesRead)
                    totalBytesRead += bytesRead
                } else if (bytesRead == AudioRecord.ERROR_INVALID_OPERATION) {
                    Log.e("MainActivity", "AudioRecord read error: ERROR_INVALID_OPERATION")
                    break
                } else if (bytesRead == 0 && isRecording) {
                    // Potentially an issue, or just no data available momentarily
                    // Could add a small delay or check recorder state
                }
            }
            Log.d("DEBUG_REC", "writeAudioDataToFile: Loop finished. totalBytesRead = $totalBytesRead before header update.")
            Log.d("MainActivity", "Recording loop finished. Total bytes written (PCM): $totalBytesRead")
            fos.flush()
            fos.close() // Close before updating header

            // Update WAV header with correct sizes
            updateWavHeader(filePath, totalBytesRead)
            Log.d("DEBUG_REC", "writeAudioDataToFile: WAV header update process completed for $filePath.")

            withContext(Dispatchers.Main) {
                textViewStatus.text = getString(R.string.status_saved, File(filePath).name)
                Toast.makeText(this@MainActivity, "Saved: ${File(filePath).name}", Toast.LENGTH_LONG).show()
                loadRecordings() // Refresh list after saving
            }

        } catch (e: IOException) {
            Log.e("MainActivity", "IOException during recording: ${e.message}", e)
            withContext(Dispatchers.Main) {
                textViewStatus.text = getString(R.string.status_error, "File write error")
            }
        } catch (e: IllegalStateException) {
            Log.e("MainActivity", "IllegalStateException: ${e.message}", e)
             withContext(Dispatchers.Main) {
                textViewStatus.text = getString(R.string.status_error, "Recorder state error")
            }
        }
        finally {
            try {
                fos?.close()
            } catch (e: IOException) {
                Log.e("MainActivity", "IOException closing FileOutputStream: ${e.message}", e)
            }
        }
    }

    private fun stopRecording() {
        Log.d("DEBUG_REC", "stopRecording: Called. Current isRecording = $isRecording, recordingJob active: ${recordingJob?.isActive}")

        if (!isRecording && recordingJob == null) {
            Log.d("DEBUG_REC", "stopRecording: Not recording and no active job. Nothing to stop.")
            return
        }

        isRecording = false // Signal the recording coroutine to stop its loop

        bufferTimer?.cancel() // Cancel buffer timer if it's running
        bufferTimer = null

        // Launch a new coroutine to wait for the job and then clean up.
        // This avoids blocking the caller of stopRecording (e.g., UI thread).
        GlobalScope.launch(Dispatchers.Main) { // Use Main dispatcher for UI updates at the end
            try {
                Log.d("DEBUG_REC", "stopRecording (coroutine): Attempting to join recordingJob.")
                recordingJob?.join() // Wait for the IO coroutine to complete
                Log.d("DEBUG_REC", "stopRecording (coroutine): recordingJob finished or was null.")
            } catch (e: Exception) {
                Log.e("DEBUG_REC", "stopRecording (coroutine): Exception joining job: ${e.message}", e)
            } finally {
                // This block executes after the recordingJob has completed or if an error occurred during join.
                audioRecord?.let { rec ->
                    Log.d("DEBUG_REC", "stopRecording (coroutine): AudioRecord state before stop: ${rec.recordingState}")
                    try {
                        if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            Log.d("DEBUG_REC", "stopRecording (coroutine): Attempting to stop AudioRecord post-join.")
                            rec.stop()
                        }
                    } catch (e: IllegalStateException) {
                        Log.e("MainActivity", "IllegalStateException on AudioRecord.stop() post-join: ${e.message}", e)
                    } finally {
                        Log.d("DEBUG_REC", "stopRecording (coroutine): Attempting to release AudioRecord post-join.")
                        rec.release()
                        audioRecord = null
                    }
                }
                recordingJob = null // Clear the job reference

                Log.d("MainActivity", "Recording stopped (post-join).")
                Log.d("DEBUG_UI", "stopRecording (coroutine finally): About to call updateUI. isRecording = $isRecording, buttonRecord.isEnabled = ${buttonRecord.isEnabled}")
                // textViewStatus.text might be set by writeAudioDataToFile, or set to idle if error
                updateUI() // Update UI after all cleanup
            }
        }
    }

    private fun playBeepSound() {
        try {
            beepMediaPlayer?.release() // Release any previous instance
            beepMediaPlayer = MediaPlayer.create(this, R.raw.beep) // Assumes beep.mp3 or beep.wav in res/raw
            beepMediaPlayer?.setOnCompletionListener { mp ->
                mp.release()
                beepMediaPlayer = null
            }
            beepMediaPlayer?.setOnErrorListener { mp, what, extra ->
                Log.e("MainActivity", "Beep MediaPlayer error: what $what, extra $extra")
                mp.release()
                beepMediaPlayer = null
                true // Error handled
            }
            beepMediaPlayer?.start()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error playing beep sound: ${e.message}", e)
            beepMediaPlayer?.release()
            beepMediaPlayer = null
        }
    }

    @Throws(IOException::class)
    private fun writeWavHeader(out: FileOutputStream, pcmAudioDataLength: Long, overallDataLength: Long, numChannels: Int = 2) {
        val effectiveNumChannels = if (channelConfig == AudioFormat.CHANNEL_IN_STEREO) 2 else 1
        val bitsPerSample = if (audioFormat == AudioFormat.ENCODING_PCM_16BIT) 16 else 8
        val effectiveSampleRate = sampleRate.toLong()
        val byteRate = effectiveSampleRate * effectiveNumChannels * bitsPerSample / 8
        val blockAlign = (effectiveNumChannels * bitsPerSample / 8).toShort()

        Log.d("DEBUG_REC", "writeWavHeader: pcmAudioDataLength=$pcmAudioDataLength, overallDataLength=$overallDataLength, effectiveNumChannels=$effectiveNumChannels, bitsPerSample=$bitsPerSample, byteRate=$byteRate, blockAlign=$blockAlign")

        val headerBuffer = ByteBuffer.allocate(44)
        headerBuffer.order(ByteOrder.LITTLE_ENDIAN)

        // RIFF chunk descriptor
        headerBuffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        headerBuffer.putInt(overallDataLength.toInt()) // ChunkSize (overallDataLength = 36 + pcmAudioDataLength)
        headerBuffer.put("WAVE".toByteArray(Charsets.US_ASCII))

        // "fmt " sub-chunk
        headerBuffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        headerBuffer.putInt(16) // Subchunk1Size for PCM
        headerBuffer.putShort(1) // AudioFormat for PCM
        headerBuffer.putShort(effectiveNumChannels.toShort()) // NumChannels
        headerBuffer.putInt(effectiveSampleRate.toInt()) // SampleRate
        headerBuffer.putInt(byteRate.toInt()) // ByteRate
        headerBuffer.putShort(blockAlign) // BlockAlign
        headerBuffer.putShort(bitsPerSample.toShort()) // BitsPerSample

        // "data" sub-chunk
        headerBuffer.put("data".toByteArray(Charsets.US_ASCII))
        headerBuffer.putInt(pcmAudioDataLength.toInt()) // Subchunk2Size (pcmAudioDataLength)

        out.write(headerBuffer.array())
        Log.d("DEBUG_REC", "writeWavHeader: Header written to FileOutputStream.")
    }

    @Throws(IOException::class)
    private fun updateWavHeader(filePath: String, pcmAudioDataLength: Int) {
        val overallDataLength = pcmAudioDataLength + 36 // 36 for header bytes before actual PCM data
        Log.d("DEBUG_REC", "updateWavHeader: filePath=$filePath, pcmAudioDataLength=$pcmAudioDataLength, calculated overallDataLength=$overallDataLength")

        val riffChunkSizeBuffer = ByteBuffer.allocate(4)
        riffChunkSizeBuffer.order(ByteOrder.LITTLE_ENDIAN)
        riffChunkSizeBuffer.putInt(overallDataLength)

        val dataSubChunkSizeBuffer = ByteBuffer.allocate(4)
        dataSubChunkSizeBuffer.order(ByteOrder.LITTLE_ENDIAN)
        dataSubChunkSizeBuffer.putInt(pcmAudioDataLength)

        RandomAccessFile(File(filePath), "rw").use { randomAccessFile ->
            randomAccessFile.seek(4) // Seek to RIFF ChunkSize field
            randomAccessFile.write(riffChunkSizeBuffer.array())
            Log.d("DEBUG_REC", "updateWavHeader: Updated RIFF ChunkSize to $overallDataLength at offset 4.")

            randomAccessFile.seek(40) // Seek to 'data' sub-chunk size field
            randomAccessFile.write(dataSubChunkSizeBuffer.array())
            Log.d("DEBUG_REC", "updateWavHeader: Updated 'data' sub-chunk size to $pcmAudioDataLength at offset 40.")
        }
        // Original log for overall file size for reference, +8 for "RIFF" and initial ChunkSize field itself.
        Log.d("MainActivity", "WAV header updated. Approx file size: ${overallDataLength + 8}, Audio data size: $pcmAudioDataLength")
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.d("DEBUG_REC", "onDestroy: Called.")
        isRecording = false // Signal any ongoing recording to stop

        bufferTimer?.cancel() // Cancel buffer timer if active
        bufferTimer = null

        if (recordingJob?.isActive == true) {
            Log.d("DEBUG_REC", "onDestroy: Cancelling active recordingJob.")
            recordingJob?.cancel() // Request cancellation of the coroutine
        }
        recordingJob = null

        // It's important to release AudioRecord if it hasn't been already
        audioRecord?.let {
            Log.d("DEBUG_REC", "onDestroy: Releasing AudioRecord.")
            it.release()
        }
        audioRecord = null
        trueStopPlayback()
        beepMediaPlayer?.release()
        beepMediaPlayer = null
        Log.d("DEBUG_REC", "onDestroy: Completed.")
    }

        private fun setupRecyclerView() {
            recordingsAdapter = RecordingsAdapter(emptyList())
            recordingsAdapter.setOnItemClickListener(this)
            recyclerViewRecordings.layoutManager = LinearLayoutManager(this)
            recyclerViewRecordings.adapter = recordingsAdapter
        }

        private fun loadRecordings() {
            val storageDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            if (storageDir != null && storageDir.exists()) {
                val files = storageDir.listFiles { _, name -> name.endsWith(".wav") }
                val fileNames = files?.map { it.name }?.sortedDescending() ?: emptyList()
                recordingsAdapter.updateData(fileNames)
            } else {
                recordingsAdapter.updateData(emptyList())
            }
            updateRecordingCount()
        }

        private fun updateRecordingCount() {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            val count = dir?.listFiles { _, name ->
                name.endsWith(".wav")
            }?.size ?: 0
        
            textRecordingCount.text = "Total recordings: $count"
        }

        private fun shareAllRecordings() {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        
            if (dir == null || !dir.exists()) {
                Toast.makeText(this, "No recordings found", Toast.LENGTH_SHORT).show()
                return
            }
        
            val files = dir.listFiles { _, name -> name.endsWith(".wav") }
        
            if (files.isNullOrEmpty()) {
                Toast.makeText(this, "No recordings to download", Toast.LENGTH_SHORT).show()
                return
            }
        
            val uris = ArrayList<Uri>()
            for (file in files) {
                val uri = FileProvider.getUriForFile(
                    this,
                    "${packageName}.provider",
                    file
                )
                uris.add(uri)
            }
        
            val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "audio/wav"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        
            startActivity(Intent.createChooser(intent, "Download all recordings"))
        }



        // RecordingsAdapter.OnItemClickListener Implementation
        override fun onItemClick(fileName: String) {
            // If in selection mode, clicking an item could toggle its checkbox
            // For now, it primarily handles playback.
            // If we want item click to also toggle selection, that logic would go here
            // or be handled by the checkbox listener in the adapter.
            playRecording(fileName)
        }

        override fun onSelectionChanged(selectedCount: Int) {
            buttonShare.visibility = if (selectedCount > 0) View.VISIBLE else View.GONE
        }

    private fun playRecording(fileName: String) {
        Log.d("MainActivity", "playRecording CALLED for: $fileName. currentMediaPlayer isNull: ${mediaPlayer == null}, currentlyPlayingFileName: $currentlyPlayingFileName, isPaused: $isPaused")

        if (mediaPlayer != null && fileName == currentlyPlayingFileName) {
            // Tapped on the currently playing/paused item
            if (mediaPlayer!!.isPlaying) {
                Log.d("MainActivity", "Attempting to PAUSE $fileName. isPaused: $isPaused")
                mediaPlayer?.pause()
                isPaused = true
                textViewStatus.text = "Paused: $fileName"
                Log.d("MainActivity", "PAUSED $fileName. isPaused: $isPaused")
            } else if (isPaused) { // Was paused, now resume
                Log.d("MainActivity", "Attempting to RESUME $fileName. isPaused: $isPaused")
                mediaPlayer?.start()
                isPaused = false
                textViewStatus.text = "Playing: $fileName"
                Log.d("MainActivity", "RESUMED $fileName. isPaused: $isPaused")
            } else {
                // Player exists for this file but is not playing and not paused (e.g., after error or unusual completion)
                Log.d("MainActivity", "Player for $fileName exists but not playing/paused. Restarting playback for it.")
                trueStopPlayback(clearAdapterHighlight = false) // Stop current player, keep highlight for now
                startNewPlayback(fileName) // This will re-set the adapter highlight
            }
            return // Handled play/pause/restart for current item
        }

        // If different item or no item was playing, stop current fully and play new
        trueStopPlayback() // Full stop of any previous playback
        startNewPlayback(fileName)
    }

    private fun startNewPlayback(fileName: String) {
        Log.d("MainActivity", "startNewPlayback for $fileName")
        currentlyPlayingFileName = fileName
        isPaused = false
        recordingsAdapter.setCurrentlyPlaying(fileName) // Highlight new item

        val storageDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        if (storageDir != null) {
            val fileToPlay = File(storageDir, fileName)
            Log.d("MainActivity", "startNewPlayback: Attempting to play file: ${fileToPlay.absolutePath}")
            Log.d("MainActivity", "startNewPlayback: File exists: ${fileToPlay.exists()}, Can read: ${fileToPlay.canRead()}")
            if (fileToPlay.exists()) {
                try {
                    val fileUri = android.net.Uri.fromFile(fileToPlay)
                    Log.d("MainActivity", "startNewPlayback: URI for MediaPlayer.create: $fileUri")
                    mediaPlayer = MediaPlayer.create(this, fileUri)
                    Log.d("MainActivity", "startNewPlayback: MediaPlayer.create returned: $mediaPlayer")

                    if (mediaPlayer == null) {
                        Log.e("MainActivity", "startNewPlayback: MediaPlayer.create returned null for $fileName")
                        Toast.makeText(this@MainActivity, "Error: Could not create player for $fileName", Toast.LENGTH_SHORT).show()
                        trueStopPlayback()
                        return@startNewPlayback
                    }

                    mediaPlayer?.setOnCompletionListener {
                        Log.d("MainActivity", "MediaPlayer onCompletion for $fileName. isPaused: $isPaused. Player: $mediaPlayer")
                        if (!isPaused) { // Only stop if truly completed, not if paused then completed.
                            trueStopPlayback()
                            textViewStatus.text = getString(R.string.status_idle)
                            Log.d("MainActivity", "MediaPlayer Playback TRULY completed (not due to pause): $fileName")
                        } else {
                            // If it was paused and then somehow onCompletion is called, what to do?
                            // For now, just log. This state might indicate an issue if reached.
                            Log.d("MainActivity", "MediaPlayer onCompletion called for $fileName, but was in PAUSED state. Current player: $mediaPlayer")
                        }
                    }
                    mediaPlayer?.setOnErrorListener { mp, what, extra ->
                        Log.e("MainActivity", "MediaPlayer error: what $what, extra $extra for $fileName. Player: $mp")
                        Toast.makeText(this@MainActivity, "Error playing $fileName (code $what, $extra)", Toast.LENGTH_SHORT).show()
                        trueStopPlayback()
                        textViewStatus.text = getString(R.string.status_error, "Playback error")
                        true // Error handled
                    }

                    Log.d("MainActivity", "startNewPlayback: Attempting to start MediaPlayer for $fileName.")
                    mediaPlayer?.start()
                    val isPlaying = mediaPlayer?.isPlaying ?: false
                    Log.d("MainActivity", "startNewPlayback: MediaPlayer.start() called for $fileName. isPlaying: $isPlaying")

                    if (isPlaying) {
                        textViewStatus.text = "Playing: $fileName"
                        Toast.makeText(this@MainActivity, "Playing: $fileName", Toast.LENGTH_SHORT).show()
                    } else {
                        Log.e("MainActivity", "startNewPlayback: MediaPlayer failed to start or isPlaying is false immediately after start for $fileName.")
                        // Potentially call trueStopPlayback() here if start fails silently
                        // but let's see the logs first. Might need more robust error handling if start() can fail without exception.
                        textViewStatus.text = getString(R.string.status_error, "Failed to start playback")
                    }
                    // Log.d("MainActivity", "Started playing with MediaPlayer.create: $fileName") // This log might be redundant now or misleading if start fails
                } catch (e: Exception) {
                    Log.e("MainActivity", "startNewPlayback: Exception during MediaPlayer setup/start for $fileName: ${e.message}", e)
                    Toast.makeText(this@MainActivity, "Error creating/starting player for $fileName", Toast.LENGTH_SHORT).show()
                    trueStopPlayback()
                }
            } else {
                Toast.makeText(this, "File not found: $fileName", Toast.LENGTH_SHORT).show()
                Log.e("MainActivity", "File not found for playback: $fileName")
                trueStopPlayback()
            }
        } else {
            Toast.makeText(this, "Storage directory not available", Toast.LENGTH_SHORT).show()
            Log.e("MainActivity", "Storage directory not available for playback")
            trueStopPlayback()
        }
    }

    private fun trueStopPlayback(clearAdapterHighlight: Boolean = true) {
        Log.d("MainActivity", "trueStopPlayback CALLED. clearAdapterHighlight: $clearAdapterHighlight, currentFile: $currentlyPlayingFileName")
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.stop()
            }
            it.reset()
            it.release()
        }
        mediaPlayer = null
        isPaused = false

        if (clearAdapterHighlight && currentlyPlayingFileName != null) {
            recordingsAdapter.setCurrentlyPlaying(null) // Clear highlight in adapter
        }
        // Always clear the internal tracking of the playing file name when fully stopping.
        currentlyPlayingFileName = null
        // textViewStatus.text = getString(R.string.status_idle) // Let callers handle status text for idle
    }


        override fun onDeleteClick(fileName: String) {
            if (fileName == currentlyPlayingFileName) {
                trueStopPlayback()
                textViewStatus.text = getString(R.string.status_idle)
            }
            val storageDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
            if (storageDir != null) {
                val fileToDelete = File(storageDir, fileName)
                if (fileToDelete.exists()) {
                    if (fileToDelete.delete()) {
                        Toast.makeText(this, "Deleted: $fileName", Toast.LENGTH_SHORT).show()
                        Log.d("MainActivity", "Deleted file: $fileName")
                        loadRecordings() // Refresh the list
                    } else {
                        Toast.makeText(this, "Failed to delete: $fileName", Toast.LENGTH_SHORT).show()
                        Log.e("MainActivity", "Failed to delete file: $fileName")
                    }
                } else {
                    Toast.makeText(this, "File not found: $fileName", Toast.LENGTH_SHORT).show()
                    Log.e("MainActivity", "File not found for deletion: $fileName")
                }
            } else {
                Toast.makeText(this, "Storage directory not available", Toast.LENGTH_SHORT).show()
                Log.e("MainActivity", "Storage directory not available for deletion")
            }
        }

    private fun shareSelectedRecordings() {
        val selectedFiles = recordingsAdapter.getSelectedItems()
        if (selectedFiles.isEmpty()) {
            Toast.makeText(this, "No recordings selected to share.", Toast.LENGTH_SHORT).show()
            return
        }

        val uris = ArrayList<Uri>()
        val storageDir = getExternalFilesDir(Environment.DIRECTORY_MUSIC)
        if (storageDir == null) {
            Toast.makeText(this, "Storage not available.", Toast.LENGTH_SHORT).show()
            return
        }

        for (fileName in selectedFiles) {
            val file = File(storageDir, fileName)
            if (file.exists()) {
                // Authority must match what's in AndroidManifest.xml and filepaths.xml
                val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.provider", file)
                uris.add(uri)
            }
        }

        if (uris.isEmpty()) {
            Toast.makeText(this, "Selected files could not be accessed.", Toast.LENGTH_SHORT).show()
            return
        }

        val shareIntent = Intent().apply {
            action = Intent.ACTION_SEND_MULTIPLE
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            type = "audio/wav" // Or "audio/*" or "*/*" if more general
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        try {
            startActivity(Intent.createChooser(shareIntent, "Share Recordings"))
        } catch (e: Exception) {
            Toast.makeText(this, "No app found to handle sharing.", Toast.LENGTH_SHORT).show()
            Log.e("MainActivity", "Error starting share intent: ${e.message}", e)
        }


        // Clear selection after attempting to share
        recordingsAdapter.clearSelection()
    }
}