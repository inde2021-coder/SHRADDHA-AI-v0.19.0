package com.Lia.assistant.action

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.ContactsContract
import android.speech.RecognizerIntent
import android.widget.*
import com.Lia.assistant.data.NovaPreferences

/** Compose a WhatsApp/SMS provider request or a reviewed native email handoff. */
class MessageComposeActivity : Activity() {
    private lateinit var recipient: EditText
    private lateinit var subject: EditText
    private lateinit var body: EditText
    private lateinit var channel: Spinner
    private lateinit var contactButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpUi(24), dpUi(28), dpUi(24), dpUi(24))
            setBackgroundColor(Color.rgb(5, 13, 23))
        }
        root.addView(TextView(this).apply {
            text = "SHRADDHA AI • MESSAGE COMPOSER"
            textSize = 19f; setTextColor(Color.WHITE)
        })
        channel = Spinner(this).apply {
            adapter = ArrayAdapter(this@MessageComposeActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("WhatsApp", "SMS", "Email"))
        }
        root.addView(channel)
        subject = EditText(this).apply {
            hint = "Email subject"
            setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(0xFF7896A8.toInt())
            visibility = android.view.View.GONE
        }
        root.addView(subject)
        recipient = EditText(this).apply {
            hint = "पूरा नंबर country code सहित, जैसे +91XXXXXXXXXX"
            setSingleLine(true); setTextColor(Color.WHITE); setHintTextColor(0xFF7896A8.toInt())
        }
        root.addView(recipient)
        contactButton = Button(this).apply {
            text = "Contacts से नंबर चुनें"
            setOnClickListener {
                val isEmail = channel.selectedItemPosition == 2
                val uri = if (isEmail) ContactsContract.CommonDataKinds.Email.CONTENT_URI
                    else ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                startActivityForResult(Intent(Intent.ACTION_PICK, uri),
                    if (isEmail) REQUEST_EMAIL_CONTACT else REQUEST_PHONE_CONTACT)
            }
        }
        root.addView(contactButton)
        channel.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                val isEmail = position == 2
                subject.visibility = if (isEmail) android.view.View.VISIBLE else android.view.View.GONE
                recipient.hint = if (isEmail) "प्राप्तकर्ता का email address" else "पूरा नंबर country code सहित, जैसे +91XXXXXXXXXX"
                contactButton.text = if (isEmail) "Contacts से email चुनें" else "Contacts से नंबर चुनें"
            }
        }
        body = EditText(this).apply {
            hint = "संदेश लिखें या बोलें…"
            minLines = 4; maxLines = 8; setTextColor(Color.WHITE); setHintTextColor(0xFF7896A8.toInt())
        }
        root.addView(body)
        root.addView(Button(this).apply {
            text = "🎙 संदेश बोलें"
            setOnClickListener {
                val speech = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, NovaPreferences.getString(this@MessageComposeActivity, NovaPreferences.Keys.LANGUAGE, "hi-IN"))
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "संदेश बोलिए")
                }
                runCatching { startActivityForResult(speech, REQUEST_SPEECH) }
                    .onFailure { Toast.makeText(this@MessageComposeActivity, "Voice input उपलब्ध नहीं है।", Toast.LENGTH_LONG).show() }
            }
        })
        root.addView(Button(this).apply {
            text = "Review करके भेजें"
            setOnClickListener {
                val selectedChannel = when (channel.selectedItemPosition) {
                    0 -> "whatsapp"
                    1 -> "sms"
                    else -> "email"
                }
                val address = recipient.text.toString().trim()
                val message = body.text.toString()
                val emailSubject = subject.text.toString()
                if (!MessageApprovalPolicy.isValidRecipient(selectedChannel, address)) {
                    recipient.error = if (selectedChannel == "email") "Valid email address लिखें" else "Country code सहित valid number लिखें"
                    return@setOnClickListener
                }
                if (selectedChannel == "email" &&
                    (emailSubject.length > 200 || emailSubject.contains('\n') || emailSubject.contains('\r'))) {
                    subject.error = "Email subject 200 characters तक और एक ही line में रखें"
                    return@setOnClickListener
                }
                if (message.isBlank() || message.length > 4000) {
                    body.error = "संदेश 1 से 4000 characters का होना चाहिए"
                    return@setOnClickListener
                }
                startActivity(Intent(this@MessageComposeActivity, MessageReviewActivity::class.java).apply {
                    putExtra(MessageReviewActivity.EXTRA_CHANNEL, selectedChannel)
                    putExtra(MessageReviewActivity.EXTRA_RECIPIENT, address)
                    putExtra(MessageReviewActivity.EXTRA_BODY, message)
                    putExtra(MessageReviewActivity.EXTRA_SUBJECT, emailSubject)
                })
            }
        })
        root.addView(Button(this).apply { text = "रद्द करें"; setOnClickListener { finish() } })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        if (requestCode == REQUEST_SPEECH) {
            val spoken = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) body.setText(spoken)
        } else if (requestCode == REQUEST_PHONE_CONTACT || requestCode == REQUEST_EMAIL_CONTACT) {
            val uri = data.data ?: return
            val column = if (requestCode == REQUEST_EMAIL_CONTACT) ContactsContract.CommonDataKinds.Email.ADDRESS
                else ContactsContract.CommonDataKinds.Phone.NUMBER
            val value = contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
            if (!value.isNullOrBlank()) {
                recipient.setText(if (requestCode == REQUEST_EMAIL_CONTACT) value.trim() else normalizePhone(value))
            }
        }
    }

    private fun normalizePhone(raw: String): String = raw.trim().replace(Regex("[\\s().-]"), "")

    companion object {
        private const val REQUEST_PHONE_CONTACT = 7319
        private const val REQUEST_SPEECH = 7320
        private const val REQUEST_EMAIL_CONTACT = 7321
    }

    private fun dpUi(value: Int): Int = (value * resources.displayMetrics.density).toInt()

}
