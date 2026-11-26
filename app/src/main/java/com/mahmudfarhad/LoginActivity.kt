package com.mahmudfarhad.chatyantitheft

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase

class LoginActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth

    private val prefs by lazy {
        getSharedPreferences("chaty_antitheft_prefs", MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()

        // আগে থেকেই লগইন করা থাকলে সরাসরি MainActivity-তে যাবে
        if (auth.currentUser != null) {
            goToMain()
            return
        }

        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
            setBackgroundColor(Color.parseColor("#121212"))
        }

        val titleText = TextView(this).apply {
            text = "Chaty Anti-Theft Login"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 36)
        }

        val savedEmail = prefs.getString("saved_login_email", "") ?: ""

        val emailInput = EditText(this).apply {
            hint = "জিমেইল / ইমেইল দিন"
            setText(savedEmail)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(24, 24, 24, 24)
        }

        val passRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val passwordInput = EditText(this).apply {
            hint = "পাসওয়ার্ড দিন (কমপক্ষে ৬ অক্ষর)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(24, 24, 24, 24)
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        var isPassVisible = false
        val togglePassBtn = Button(this).apply {
            text = "Show"
            textSize = 13f
            minWidth = 0
            minimumWidth = 0
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                isPassVisible = !isPassVisible
                if (isPassVisible) {
                    passwordInput.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    text = "Hide"
                } else {
                    passwordInput.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                    text = "Show"
                }
                passwordInput.setSelection(passwordInput.text.length)
            }
        }

        passRow.addView(passwordInput)
        passRow.addView(togglePassBtn)

        val loginBtn = Button(this).apply {
            text = "লগইন করুন"
        }

        val signupBtn = Button(this).apply {
            text = "নতুন অ্যাকাউন্ট তৈরি করুন"
        }

        val statusText = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#FFB74D"))
            setPadding(0, 24, 0, 0)
            gravity = Gravity.CENTER
        }

        rootLayout.addView(titleText)
        rootLayout.addView(emailInput)
        rootLayout.addView(passRow)
        rootLayout.addView(loginBtn)
        rootLayout.addView(signupBtn)
        rootLayout.addView(statusText)
        setContentView(rootLayout)

        loginBtn.setOnClickListener {
            val email = emailInput.text.toString().trim()
            val password = passwordInput.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                statusText.text = "ইমেইল ও পাসওয়ার্ড উভয়ই লিখুন"
                return@setOnClickListener
            }

            prefs.edit().putString("saved_login_email", email).apply()
            statusText.text = "লগইন হচ্ছে..."
            auth.signInWithEmailAndPassword(email, password)
                .addOnSuccessListener { result ->
                    val uid = result.user?.uid ?: return@addOnSuccessListener
                    saveDeviceInfo(uid, email)
                    goToMain()
                }
                .addOnFailureListener { e ->
                    statusText.text = "লগইন ব্যর্থ: ${e.localizedMessage}"
                }
        }

        signupBtn.setOnClickListener {
            val email = emailInput.text.toString().trim()
            val password = passwordInput.text.toString().trim()

            if (email.isEmpty() || password.length < 6) {
                statusText.text = "সঠিক ইমেইল ও কমপক্ষে ৬ অক্ষরের পাসওয়ার্ড দিন"
                return@setOnClickListener
            }

            prefs.edit().putString("saved_login_email", email).apply()
            statusText.text = "অ্যাকাউন্ট তৈরি হচ্ছে..."
            auth.createUserWithEmailAndPassword(email, password)
                .addOnSuccessListener { result ->
                    val uid = result.user?.uid ?: return@addOnSuccessListener
                    saveDeviceInfo(uid, email)
                    Toast.makeText(this, "অ্যাকাউন্ট তৈরি সফল!", Toast.LENGTH_SHORT).show()
                    goToMain()
                }
                .addOnFailureListener { e ->
                    statusText.text = "সাইন-আপ ব্যর্থ: ${e.localizedMessage}"
                }
        }
    }

    private fun saveDeviceInfo(uid: String, email: String) {
        val dbRef = FirebaseDatabase.getInstance()
            .getReference("users")
            .child(uid)
            .child("device")

        val deviceData = mapOf(
            "email" to email,
            "model" to android.os.Build.MODEL,
            "lastLogin" to System.currentTimeMillis()
        )
        dbRef.updateChildren(deviceData)
    }

    private fun goToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
