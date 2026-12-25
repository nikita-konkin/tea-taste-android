package ru.teaform.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.core.net.toUri

private const val CONTACT = "niki-konkin@yandex.ru"

internal fun problemReport(context: Context): Intent {
    val subject = Uri.encode(context.getString(R.string.problem_subject))
    val body = Uri.encode(
        "\n\nTeaForm ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Android ${Build.VERSION.RELEASE}\n${Build.MANUFACTURER} ${Build.MODEL}",
    )
    return Intent(Intent.ACTION_SENDTO, "mailto:$CONTACT?subject=$subject&body=$body".toUri())
}

internal fun reportProblem(context: Context) {
    try {
        context.startActivity(problemReport(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.no_email_app, CONTACT), Toast.LENGTH_LONG).show()
    }
}
