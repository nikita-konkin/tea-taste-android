package ru.teaform.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.MailTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en")
/** Checks the email draft a tester gets when reporting a problem. */
class ProblemReportTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun `The draft names the app version, Android version and phone`() {
        ShadowBuild.setManufacturer("Acme")
        ShadowBuild.setModel("Oolong 5+")
        val body = MailTo.parse(problemReport(context).dataString).body
        assertEquals("\n\nTeaForm ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\nAndroid 14\nAcme Oolong 5+", body)
    }

    @Test fun `The draft has the contact address and a translated subject`() {
        val mail = MailTo.parse(problemReport(context).dataString)
        assertEquals("niki-konkin@yandex.ru" to "Problem with TeaForm", mail.to to mail.subject)
    }

    @Test fun `Reporting opens an email app and nothing else`() {
        reportProblem(context)
        assertEquals(Intent.ACTION_SENDTO, Shadows.shadowOf(context as Application).nextStartedActivity.action)
    }

    @Test fun `A phone without an email app shows the address`() {
        Shadows.shadowOf(context as Application).checkActivities(true)
        reportProblem(context)
        assertEquals("No email app found. Write to niki-konkin@yandex.ru", ShadowToast.getTextOfLatestToast())
    }
}
