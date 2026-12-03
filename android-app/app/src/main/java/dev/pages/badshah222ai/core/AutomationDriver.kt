package dev.pages.badshah222ai.core

import android.content.Context
import android.content.Intent

/**
 * BADSHAH AI v9.0.1 — Automation System (AUTOMATION-SYSTEM-DESIGN.md §4.2).
 *
 * [AutomationDriver] is the minimal driver the [AutomationEngine] needs
 * from the Accessibility service. It mirrors [SkillLearning.SkillDriver]
 * so the engine is unit-testable without a device, and the production
 * adapter delegates to the real service methods — nothing here touches
 * tapXY / swipe / longPressText / screenshotBase64 (forbidden by §2.7).
 */
interface AutomationDriver {
    fun openApp(packageName: String): Boolean          // getLaunchIntentForPackage + startActivity
    fun readScreen(): String                           // service.readScreen() (redacted, 1500-char cap)
    fun tapText(anchor: String): String                // service.tapText()
    fun typeText(text: String): String                 // service.typeText()
    fun scroll(dir: String): String                    // service.scroll()
    fun goBack(): String                               // service.goBack()
    fun goHome(): String                               // service.goHome()
    fun formFill(fieldsJson: String, confirmed: String): String
    fun submitForm(confirmed: String): String
    fun pressSend(confirmed: String): String
}

/** Production adapter — delegates to the existing service methods. */
class ServiceAutomationDriver(
    private val ctx: Context,
    private val service: BadshahAccessibilityService,
) : AutomationDriver, SkillLearning.SkillDriver {
    override fun openApp(packageName: String): Boolean {
        return try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    override fun readScreen(): String = service.readScreen()
    override fun tapText(anchor: String): String = service.tapText(anchor)
    override fun typeText(text: String): String = service.typeText(text)
    override fun scroll(dir: String): String = service.scroll(dir)
    override fun goBack(): String = service.goBack()
    override fun goHome(): String = service.goHome()
    override fun formFill(fieldsJson: String, confirmed: String): String = service.formFill(fieldsJson, confirmed)
    override fun submitForm(confirmed: String): String = service.submitForm(confirmed)
    override fun pressSend(confirmed: String): String = service.pressSend(confirmed)
}

/** Adapts any [AutomationDriver] to the [SkillLearning.SkillDriver] shape skill replay needs. */
class AutomationDriverSkillAdapter(private val driver: AutomationDriver) : SkillLearning.SkillDriver {
    override fun readScreen(): String = driver.readScreen()
    override fun tapText(anchor: String): String = driver.tapText(anchor)
    override fun typeText(text: String): String = driver.typeText(text)
    override fun scroll(dir: String): String = driver.scroll(dir)
    override fun goBack(): String = driver.goBack()
    override fun goHome(): String = driver.goHome()
}

/**
 * Fake driver for unit tests (no device, no Android framework calls
 * beyond the interface). The test sets [screenText] to whatever the
 * fake screen shows; every mutating call records itself in [calls].
 */
class FakeAutomationDriver(
    var screenText: String = "",
    var tapResult: String = "ok",
    var typeResult: String = "ok",
    var installedPackages: Set<String> = emptySet(),
) : AutomationDriver {
    val calls = ArrayList<String>()
    var openedPackage: String? = null
    var lastTyped: String? = null
    var lastFormFill: String? = null

    override fun openApp(packageName: String): Boolean {
        calls.add("openApp:$packageName")
        openedPackage = packageName
        return packageName in installedPackages
    }

    override fun readScreen(): String = screenText
    override fun tapText(anchor: String): String {
        calls.add("tapText:$anchor")
        return tapResult
    }

    override fun typeText(text: String): String {
        calls.add("typeText")
        lastTyped = text
        return typeResult
    }

    override fun scroll(dir: String): String {
        calls.add("scroll:$dir")
        return "ok"
    }

    override fun goBack(): String {
        calls.add("goBack")
        return "ok"
    }

    override fun goHome(): String {
        calls.add("goHome")
        return "ok"
    }

    override fun formFill(fieldsJson: String, confirmed: String): String {
        calls.add("formFill:$confirmed")
        lastFormFill = fieldsJson
        return "ok:1"
    }

    override fun submitForm(confirmed: String): String {
        calls.add("submitForm:$confirmed")
        return "ok"
    }

    override fun pressSend(confirmed: String): String {
        calls.add("pressSend:$confirmed")
        return "ok"
    }
}
