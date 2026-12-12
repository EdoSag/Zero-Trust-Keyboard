// SPDX-License-Identifier: AGPL-3.0-only
package dev.sagron.zerotrustkeyboard.wallet

import android.text.InputType
import dev.sagron.zerotrustkeyboard.insert.ZtApps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletCardSuggestionTest {
    private val number = InputType.TYPE_CLASS_NUMBER
    private val numberPassword = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
    private val text = InputType.TYPE_CLASS_TEXT

    private fun field(type: Int, hint: String?, label: String? = null, empty: Boolean = true) =
        WalletCardSuggestion.fieldOf(type, hint, label, empty)

    @Test fun cardFieldsAreKnownByTheirHint() {
        assertEquals("number", field(number, "Card number"))
        assertEquals("number", field(text, null, "Credit card"))
        assertEquals("number", field(number, "מספר כרטיס"))
        assertEquals("expiry", field(text, "MM/YY"))
        assertEquals("expiry", field(text, "Expiration date"))
        assertEquals("expiry", field(text, "תוקף"))
        assertEquals("expiryMonth", field(number, "MM"))
        assertEquals("expiryYear", field(number, "YY"))
        assertEquals("cvv", field(numberPassword, "CVV"))
        assertEquals("cvv", field(number, "Security code"))
        assertEquals("cvv", field(number, "3 ספרות בגב הכרטיס"))
        assertEquals("name", field(text, "Name on card"))
        assertEquals("name", field(text, null, "Cardholder name"))
        for (f in listOf("number", "expiry", "expiryMonth", "expiryYear", "cvv", "name"))
            assertTrue(f in ZtApps.CARD_FIELDS)
    }

    @Test fun aHalfTypedCardFieldIsStillACardField() {
        // No chip once typing started, but code chips stay away all the same.
        assertNull(field(number, "Card number", empty = false))
        assertEquals("number", WalletCardSuggestion.kindOf(number, "Card number", null))
        assertEquals("cvv", WalletCardSuggestion.kindOf(numberPassword, "CVC", null))
    }

    @Test fun otherFieldsGetNoChip() {
        assertNull(field(text, "Search"))
        assertNull(field(number, "Enter the 6-digit code"))
        assertNull(field(text, "Full name"))
        assertNull(field(number, "Phone number"))
        assertNull(field(number, null))
        // One-time code wording wins over card-like words.
        assertNull(field(number, "Enter the verification number sent to your phone"))
        assertNull(field(number, "Security code we sent by SMS"))
        assertNull(field(number, "קוד אבטחה שנשלח בהודעה"))
        // Not when something is typed already, not in notes or date pickers.
        assertNull(field(number, "Card number", empty = false))
        assertNull(field(text or InputType.TYPE_TEXT_FLAG_MULTI_LINE, "Card number"))
        assertNull(field(InputType.TYPE_CLASS_DATETIME, "Expiry"))
    }
}
