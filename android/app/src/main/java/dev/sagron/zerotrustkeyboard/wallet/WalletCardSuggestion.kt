// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.wallet

import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.core.view.isGone
import dev.sagron.zerotrustkeyboard.insert.InsertActivity
import dev.sagron.zerotrustkeyboard.insert.ZtApps
import helium314.keyboard.event.HapticEvent
import helium314.keyboard.keyboard.KeyboardTypeface
import helium314.keyboard.keyboard.internal.KeyboardIconsSet
import helium314.keyboard.keyboard.internal.keyboard_parser.floris.KeyCode
import helium314.keyboard.latin.AudioAndHapticFeedbackManager
import helium314.keyboard.latin.LatinIME
import helium314.keyboard.latin.R
import helium314.keyboard.latin.common.ColorType
import helium314.keyboard.latin.databinding.ClipboardSuggestionBinding
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.ToolbarKey

/**
 * The chip "Card number from ZT Wallet" (or expiry date, security code, name on card) in the
 * suggestion strip, on checkout fields that ask for a card detail. A tap opens ZT Wallet
 * (which unlocks as usual and asks for the fingerprint again), the user picks a card, and only
 * that one detail comes back and is typed in this field, without being learned or put on the
 * clipboard. Shown only when ZT Wallet is on the phone and signed with our key.
 */
object WalletCardSuggestion {
    // Checked in this order: "security code" must not count as a card number, and "name on
    // card" must not count as one either.
    private val FIELDS = listOf(
        "cvv" to Regex("\\b(cvv2?|cvc2?|csc|cid)\\b|security code|card code|card verification|verification value|קוד אבטחה|קוד בגב|3 ספרות", RegexOption.IGNORE_CASE),
        "name" to Regex("name on (the )?card|card ?holder|holder name|שם בעל הכרטיס|שם על הכרטיס|שם בעל/ת הכרטיס", RegexOption.IGNORE_CASE),
        "expiryMonth" to Regex("^\\s*(mm|month|exp(iry|iration)? month|חודש( תוקף)?)\\s*$", RegexOption.IGNORE_CASE),
        "expiryYear" to Regex("^\\s*(yy|yyyy|year|exp(iry|iration)? year|שנה|שנת תוקף)\\s*$", RegexOption.IGNORE_CASE),
        "expiry" to Regex("expir|exp\\.? ?date|valid (thru|through|until)|mm ?/ ?yy|תוקף|תאריך תפוגה", RegexOption.IGNORE_CASE),
        "number" to Regex("card ?(number|no\\b|#)|credit card|debit card|\\bpan\\b|מספר (ה)?כרטיס|כרטיס אשראי", RegexOption.IGNORE_CASE),
    )

    /** Words of a one-time code field: such a field is never a card field. */
    private val ONE_TIME_CODE = Regex(
        "sent to|we sent|\\bsms\\b|text message|one[- ]time|\\botp\\b|2fa|two[- ]factor|נשלח|הודעה|חד[- ]פעמי",
        RegexOption.IGNORE_CASE,
    )

    /** Fields dismissed by the user, as "package/fieldId": no chip there again until the keyboard restarts. */
    private val dismissed = HashSet<String>()

    /**
     * Which card detail a one-line field asks for, by its hint or label: one of
     * [ZtApps.CARD_FIELDS], or null when it is not a card field (or asks for a one-time code).
     */
    fun kindOf(inputType: Int, hint: CharSequence?, label: CharSequence?): String? {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        if (inputClass != InputType.TYPE_CLASS_NUMBER && inputClass != InputType.TYPE_CLASS_TEXT) return null
        if (inputClass == InputType.TYPE_CLASS_TEXT && inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) return null
        val texts = listOfNotNull(hint, label)
        if (texts.isEmpty()) return null
        if (texts.any { ONE_TIME_CODE.containsMatchIn(it) }) return null
        return FIELDS.firstOrNull { (_, pattern) -> texts.any { pattern.containsMatchIn(it) } }?.first
    }

    /** The detail the chip offers: only on an empty card field. */
    fun fieldOf(inputType: Int, hint: CharSequence?, label: CharSequence?, fieldIsEmpty: Boolean): String? =
        if (fieldIsEmpty) kindOf(inputType, hint, label) else null

    /**
     * Whether the field is a card field, typed in or not, so one-time code chips stay away
     * from it (a code arriving while a card number is half typed is not for that field).
     */
    fun fits(editorInfo: EditorInfo?): Boolean =
        editorInfo != null && kindOf(editorInfo.inputType, editorInfo.hintText, editorInfo.label) != null

    private fun chipText(field: String) = when (field) {
        "number" -> R.string.zt_wallet_card_number
        "cvv" -> R.string.zt_wallet_card_cvv
        "name" -> R.string.zt_wallet_card_name
        else -> R.string.zt_wallet_card_expiry
    }

    /** The chip for this text field, or null when it does not belong here. */
    fun view(ime: LatinIME, editorInfo: EditorInfo?, parent: ViewGroup?, fieldIsEmpty: Boolean): View? {
        if (parent == null || editorInfo == null) return null
        if (Settings.getValues().mIsLocked) return null
        val field = fieldOf(editorInfo.inputType, editorInfo.hintText, editorInfo.label, fieldIsEmpty) ?: return null
        val key = "${editorInfo.packageName}/${editorInfo.fieldId}"
        if (key in dismissed) return null
        if (editorInfo.packageName == ZtApps.WALLET_PACKAGE) return null
        val source = ZtApps.wallet(ime) ?: return null

        val binding = ClipboardSuggestionBinding.inflate(LayoutInflater.from(ime), parent, false)
        val textView = binding.clipboardSuggestionText
        val icon = ContextCompat.getDrawable(ime, R.drawable.ic_zt_wallet_card)?.mutate()
        icon?.setBounds(0, 0, textView.lineHeight, textView.lineHeight)
        textView.setCompoundDrawablesRelative(icon, null, null, null)
        KeyboardTypeface.applyToTextView(textView)
        textView.text = ime.getString(chipText(field), source.label)
        textView.setOnClickListener {
            AudioAndHapticFeedbackManager.getInstance().performHapticAndAudioFeedback(KeyCode.NOT_SPECIFIED, it, HapticEvent.KEY_PRESS)
            binding.root.isGone = true
            ime.removeExternalSuggestions()
            InsertActivity.startCard(ime, editorInfo, field)
        }

        val closeButton = binding.clipboardSuggestionClose
        closeButton.setImageDrawable(KeyboardIconsSet.instance.getIconDrawable(ToolbarKey.CLOSE_HISTORY.name.lowercase()))
        closeButton.contentDescription = ime.getString(R.string.zt_wallet_card_dismiss)
        closeButton.layoutParams.width = textView.lineHeight
        closeButton.layoutParams.height = textView.lineHeight
        closeButton.setOnClickListener {
            dismissed.add(key)
            binding.root.isGone = true
            ime.removeExternalSuggestions()
        }

        val colors = Settings.getValues().mColors
        textView.setTextColor(colors.get(ColorType.KEY_TEXT))
        icon?.let { colors.setColor(it, ColorType.CLIPBOARD_SUGGESTION_ICON) }
        colors.setColor(closeButton, ColorType.REMOVE_SUGGESTION_ICON)
        colors.setBackground(binding.root, ColorType.CLIPBOARD_SUGGESTION_BACKGROUND)
        return binding.root
    }
}
