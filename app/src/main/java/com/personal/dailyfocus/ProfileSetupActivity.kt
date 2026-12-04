package com.personal.dailyfocus

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class ProfileSetupActivity : AppCompatActivity() {
    private lateinit var repository: FocusRepository
    private var selectedImagePath: String? = null

    private val photoPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                try {
                    val path = ProfileImageStorage.save(this, uri)
                    val bitmap = ProfileImageStorage.loadForDisplay(File(path))
                        ?: throw java.io.IOException("The processed image could not be previewed.")
                    selectedImagePath = path
                    findViewById<ImageView>(R.id.profileSetupImage).setImageBitmap(bitmap)
                } catch (exception: java.io.IOException) {
                    android.util.Log.e(TAG, "Could not process the selected profile image.", exception)
                    Toast.makeText(this, R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                } catch (exception: SecurityException) {
                    android.util.Log.e(TAG, "Could not access the selected profile image.", exception)
                    Toast.makeText(this, R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                } catch (exception: IllegalArgumentException) {
                    android.util.Log.e(TAG, "The selected profile image is invalid.", exception)
                    Toast.makeText(this, R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile_setup)
        repository = FocusRepository(applicationContext)
        selectedImagePath = savedInstanceState?.getString(KEY_SELECTED_IMAGE_PATH)
        selectedImagePath?.let { path ->
            ProfileImageStorage.loadForDisplay(File(path))?.let { bitmap ->
                findViewById<ImageView>(R.id.profileSetupImage).setImageBitmap(bitmap)
            }
        }

        val nameInput = findViewById<EditText>(R.id.profileSetupName)
        val photoButton = findViewById<Button>(R.id.profileSetupPhotoButton)
        val completeButton = findViewById<Button>(R.id.profileSetupComplete)

        photoButton.setOnClickListener {
            photoPicker.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }
        completeButton.setOnClickListener {
            val name = nameInput.text?.toString()?.trim().orEmpty()
            if (name.isEmpty()) {
                nameInput.error = getString(R.string.profile_name_required)
                return@setOnClickListener
            }
            if (!repository.setProfileName(name) ||
                !repository.setProfileImagePath(selectedImagePath)
            ) {
                Toast.makeText(this, R.string.profile_save_failed, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            startActivity(
                Intent(this, HomeActivity::class.java)
                    .putExtra(HomeActivity.EXTRA_OPEN_VOCABULARY, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_SELECTED_IMAGE_PATH, selectedImagePath)
        super.onSaveInstanceState(outState)
    }

    private companion object {
        const val KEY_SELECTED_IMAGE_PATH = "selected_profile_image_path"
        const val TAG = "ProfileSetupActivity"
    }
}
