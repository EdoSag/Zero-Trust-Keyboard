// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard

import android.content.Context
import android.content.pm.PackageManager

/**
 * The one check the keyboard makes before it trusts another app: is it signed with the
 * keyboard's own key? All Zero-Trust apps share one key, so that is what makes an app "one of
 * ours" (ZT Contacts, Notes, Wallet, Authenticator and the others that hand a text to the
 * keyboard, and ZT Assist).
 *
 * The keyboard's copy of Zero-Trust-Core's `bz.zerotrust.core.ZtSameSigner`, with the same
 * rules: [PackageManager.checkSignatures], so the other app's current signers must be exactly
 * the keyboard's (not the signing history), and any error reads as "not ours". The keyboard
 * cannot call the core's class itself: this code is also the Offline edition, which is built
 * without Flutter and so without the core's Android plugin (see app/build.gradle.kts).
 */
object ZtSameSigner {
    /**
     * Whether [packageName] is installed and signed with exactly the keyboard's key. The
     * keyboard itself counts; see [isSibling]. False for null and on any error.
     */
    fun matches(context: Context, packageName: String?): Boolean {
        if (packageName.isNullOrEmpty()) return false
        return try {
            context.packageManager.checkSignatures(context.packageName, packageName) ==
                PackageManager.SIGNATURE_MATCH
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Whether [packageName] is another installed app (not the keyboard) signed with exactly the
     * keyboard's key. False for null and on any error.
     */
    fun isSibling(context: Context, packageName: String?): Boolean =
        packageName != null && packageName != context.packageName && matches(context, packageName)
}
