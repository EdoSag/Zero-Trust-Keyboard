// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.insert

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import dev.sagron.zerotrustkeyboard.ZtSameSigner

/**
 * The Zero-Trust apps on this phone that can hand a text to the keyboard: a contact's
 * number from ZT Contacts, a line of a note, a date.
 *
 * How it works: the keyboard opens the other app's own "pick" screen, the user unlocks that
 * app as usual and chooses, and the app gives back only the chosen text. The keyboard never
 * reads another app's data. Both sides check that the other one is signed with the same
 * key, so no other app can offer itself here or ask a Zero-Trust app for a value.
 *
 * The names below are the suite's: each one equals the constant of the same name in
 * Zero-Trust-Core's `ZtIntents` (bz.zerotrust.core.ZtIntents, and ZtIntents in Dart), and a
 * name is never changed. The keyboard keeps its own copy because this code is also the
 * Offline edition, which is built without Flutter and so without the core's Android plugin
 * (see app/build.gradle.kts); test/zt_intents_names_test.dart checks every value against
 * the core's list. The signer check is [ZtSameSigner], the keyboard's copy of the core's.
 */
object ZtApps {
    /** Asks a Zero-Trust app to let the user pick a text. Answered with [EXTRA_TEXT]. */
    const val ACTION_PICK_TEXT = "bz.zerotrust.action.PICK_TEXT"
    const val EXTRA_TEXT = "bz.zerotrust.extra.TEXT"

    /** Asks only for a one-time code (ZT Authenticator), with the two extras below. */
    const val CATEGORY_ONE_TIME_CODE = "bz.zerotrust.category.ONE_TIME_CODE"
    /** The app the code is for: the package of the text field. Lets the other app pick the account. */
    const val EXTRA_FOR_PACKAGE = "bz.zerotrust.extra.FOR_PACKAGE"
    /** The website the code is for, when the keyboard knows it. */
    const val EXTRA_FOR_DOMAIN = "bz.zerotrust.extra.FOR_DOMAIN"
    /** In the answer: epoch ms when the code stops working; absent for counter-based codes. */
    const val EXTRA_VALID_UNTIL = "bz.zerotrust.extra.VALID_UNTIL"
    const val AUTHENTICATOR_PACKAGE = "dev.sagron.zerotrustauthenticator"

    /**
     * Asks only for one detail of a payment card (ZT Wallet): which one is in
     * [EXTRA_CARD_FIELD], one of [CARD_FIELDS]. The answer is that detail alone, in [EXTRA_TEXT].
     */
    const val CATEGORY_CARD = "bz.zerotrust.category.CARD"
    const val EXTRA_CARD_FIELD = "bz.zerotrust.extra.CARD_FIELD"
    val CARD_FIELDS = setOf("number", "expiry", "expiryMonth", "expiryYear", "cvv", "name")
    const val WALLET_PACKAGE = "dev.sagron.zerotrustwallet"

    class Source(val component: ComponentName, val label: String)

    /** The apps that answer [ACTION_PICK_TEXT] and are signed with the keyboard's own key. */
    fun sources(context: Context): List<Source> {
        val pm = context.packageManager
        val found = try {
            pm.queryIntentActivities(Intent(ACTION_PICK_TEXT), 0)
        } catch (e: Exception) {
            emptyList()
        }
        return found.mapNotNull { info ->
            val activity = info.activityInfo ?: return@mapNotNull null
            // Another app (not the keyboard itself) signed with the keyboard's own key.
            if (!ZtSameSigner.isSibling(context, activity.packageName)) return@mapNotNull null
            val label = activity.applicationInfo.loadLabel(pm).toString()
            Source(ComponentName(activity.packageName, activity.name), label)
        }.sortedBy { it.label.lowercase() }
    }

    fun pickIntent(source: Source): Intent = Intent(ACTION_PICK_TEXT).setComponent(source.component)

    /** ZT Authenticator, when it is on this phone, answers code requests and is signed with our key. */
    fun authenticator(context: Context): Source? = answering(context, CATEGORY_ONE_TIME_CODE, AUTHENTICATOR_PACKAGE)

    /** ZT Wallet, when it is on this phone, answers card requests and is signed with our key. */
    fun wallet(context: Context): Source? = answering(context, CATEGORY_CARD, WALLET_PACKAGE)

    /** The pick screen of [packageName] for [category], only when it is signed with our key. */
    private fun answering(context: Context, category: String, packageName: String): Source? {
        val pm = context.packageManager
        val intent = Intent(ACTION_PICK_TEXT).addCategory(category).setPackage(packageName)
        val activity = try {
            pm.queryIntentActivities(intent, 0).firstOrNull()?.activityInfo
        } catch (e: Exception) {
            null
        } ?: return null
        if (!ZtSameSigner.matches(context, activity.packageName)) return null
        return Source(ComponentName(activity.packageName, activity.name), activity.applicationInfo.loadLabel(pm).toString())
    }

    /** Asks [source] for one detail ([field], one of [CARD_FIELDS]) of a card the user picks. */
    fun cardIntent(source: Source, field: String): Intent =
        Intent(ACTION_PICK_TEXT).addCategory(CATEGORY_CARD).setComponent(source.component)
            .putExtra(EXTRA_CARD_FIELD, field)

    /** Asks [source] for a one-time code for the text field of the app [forPackage]. */
    fun codeIntent(source: Source, forPackage: String?, forDomain: String?): Intent =
        Intent(ACTION_PICK_TEXT).addCategory(CATEGORY_ONE_TIME_CODE).setComponent(source.component).apply {
            if (!forPackage.isNullOrEmpty()) putExtra(EXTRA_FOR_PACKAGE, forPackage)
            if (!forDomain.isNullOrEmpty()) putExtra(EXTRA_FOR_DOMAIN, forDomain)
        }
}
