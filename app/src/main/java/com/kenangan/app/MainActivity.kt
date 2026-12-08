package com.kenangan.app

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.content.Context
import android.content.ContentValues
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.graphics.BitmapFactory
import android.view.Gravity
import android.view.View
import android.widget.*
import android.net.Uri
import android.graphics.Color
import android.os.Build

class MainActivity : Activity() {

    private val photos = mutableListOf<Uri>()
    private lateinit var grid: GridLayout
    private lateinit var status: TextView
    private val prefs by lazy {
        getSharedPreferences("kenangan", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        photos.addAll(
            prefs.getStringSet("photos", emptySet())!!
                .mapNotNull { runCatching { Uri.parse(it) }.getOrNull() }
        )
        showHome()
    }

    private fun showHome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 28, 20, 16)
            setBackgroundColor(Color.rgb(15, 15, 18))
        }

        val title = TextView(this).apply {
            text = "KENANGAN"
            textSize = 27f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val subtitle = TextView(this).apply {
            text = "Your memories, safely preserved."
            textSize = 13f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
            setPadding(0, 5, 0, 25)
        }
        root.addView(subtitle)

        addButton(root, "＋  Tambahkan Foto", Color.rgb(100, 75, 180)) {
            choosePhotos()
        }

        addButton(root, "☁  Backup Google Drive", Color.rgb(45, 115, 90)) {
            chooseDriveFolder()
        }

        addButton(root, "↻  Pulihkan Foto", Color.rgb(65, 80, 110)) {
            restorePhotos()
        }

        status = TextView(this).apply {
            text = "Foto tersimpan: ${photos.size}"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            setPadding(0, 20, 0, 12)
        }
        root.addView(status)

        val scroll = ScrollView(this)
        grid = GridLayout(this).apply {
            columnCount = 3
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        scroll.addView(grid)
        root.addView(scroll, LinearLayout.LayoutParams(
            -1, 0, 1f
        ))

        setContentView(root)
        refreshGrid()
    }

    private fun addButton(
        root: LinearLayout,
        label: String,
        color: Int,
        action: () -> Unit
    ) {
        val button = Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            setBackgroundColor(color)
            textSize = 14f
            setOnClickListener { action() }
        }
        root.addView(button, LinearLayout.LayoutParams(-1, 54).apply {
            bottomMargin = 9
        })
    }

    private fun choosePhotos() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, 100)
    }

    private fun chooseDriveFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        startActivityForResult(intent, 200)
    }

    private fun restorePhotos() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(intent, 300)
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return

        when (requestCode) {
            100 -> {
                val uris = mutableListOf<Uri>()
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) {
                        uris.add(clip.getItemAt(i).uri)
                    }
                } ?: data.data?.let { uris.add(it) }

                uris.forEach { uri ->
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) {}
                    if (!photos.contains(uri)) photos.add(uri)
                }
                savePhotos()
                refreshGrid()
            }

            200 -> {
                val folder = data.data ?: return
                try {
                    contentResolver.takePersistableUriPermission(
                        folder,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    backupToDrive(folder)
                } catch (e: Exception) {
                    status.text = "Gagal mengakses folder: ${e.message}"
                }
            }

            300 -> {
                val uris = mutableListOf<Uri>()
                data.clipData?.let { clip ->
                    for (i in 0 until clip.itemCount) {
                        uris.add(clip.getItemAt(i).uri)
                    }
                } ?: data.data?.let { uris.add(it) }

                var restored = 0
                uris.forEach {
                    if (restoreOne(it)) restored++
                }
                status.text = "$restored foto berhasil dipulihkan."
            }
        }
    }

    private fun savePhotos() {
        prefs.edit().putStringSet(
            "photos", photos.map { it.toString() }.toSet()
        ).apply()
    }

    private fun refreshGrid() {
        grid.removeAllViews()
        status.text = "Foto tersimpan: ${photos.size}"

        photos.forEach { uri ->
            try {
                val image = ImageView(this)
                image.setImageURI(uri)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                grid.addView(image, GridLayout.LayoutParams().apply {
                    width = resources.displayMetrics.widthPixels / 3 - 18
                    height = width
                    setMargins(3, 3, 3, 3)
                })
            } catch (_: Exception) {}
        }
    }

    private fun getName(uri: Uri): String {
        var name = "Kenangan_${System.currentTimeMillis()}.jpg"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index) ?: name
            }
        }
        return name
    }

    private fun backupToDrive(folder: Uri) {
        var success = 0
        var failed = 0

        photos.forEach { uri ->
            try {
                val name = getName(uri)
                val mime = contentResolver.getType(uri) ?: "image/jpeg"
                val file = DocumentsContract.createDocument(
                    contentResolver, folder, mime,
                    "${System.currentTimeMillis()}_$name"
                ) ?: throw Exception("Gagal membuat file")

                val input = contentResolver.openInputStream(uri)
                    ?: throw Exception("Foto tidak dapat dibaca")
                val output = contentResolver.openOutputStream(file)
                    ?: throw Exception("Drive tidak dapat ditulis")

                input.use { source ->
                    output.use { destination ->
                        source.copyTo(destination)
                    }
                }
                success++
            } catch (_: Exception) {
                failed++
            }
        }

        status.text = "Backup selesai: $success berhasil, $failed gagal."
    }

    private fun restoreOne(uri: Uri): Boolean {
        return try {
            val name = getName(uri)
            val mime = contentResolver.getType(uri) ?: "image/jpeg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        "Pictures/Kenangan"
                    )
                }
            }
            val destination = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return false

            val input = contentResolver.openInputStream(uri)
                ?: return false
            val output = contentResolver.openOutputStream(destination)
                ?: return false

            input.use { source ->
                output.use { target ->
                    source.copyTo(target)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
