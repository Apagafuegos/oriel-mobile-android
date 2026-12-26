package com.oriel.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

private const val PASSWORD_INPUT = 0x81
private const val TEXT_INPUT = 0x1
private const val NUMBER_INPUT = 0x2

class FormTest {
    private val reader = FormReader(Classifier(lexicon))

    private fun text(text: String) = ScreenNode(text = text)

    private fun button(text: String) = ScreenNode(text = text, isButton = true)

    private fun field(
        name: String,
        hint: String? = null,
        inputType: Int = TEXT_INPUT,
        isFocused: Boolean = false,
        text: String? = null,
        maxLength: Int? = null,
        isVisible: Boolean = true
    ) = ScreenNode(
        key = name,
        takes = Takes.Text,
        idEntry = name,
        hint = hint,
        inputType = inputType,
        isFocused = isFocused,
        text = text,
        maxLength = maxLength,
        isVisible = isVisible
    )

    private fun html(name: String, vararg attributes: Pair<String, String>, isFocused: Boolean = false) =
        ScreenNode(
            key = name,
            takes = Takes.Text,
            tag = "input",
            attributes = mapOf("name" to name) + attributes,
            isFocused = isFocused
        )

    private fun read(vararg nodes: ScreenNode) = reader.read(listOf(ScreenNode(children = nodes.toList())))

    private fun Form.plan(purpose: Purpose = checkNotNull(this.purpose)) =
        slots(purpose).associate { it.field.node.key to it.part }

    @Test
    fun understandsASignInOfAnApp() {
        val form = checkNotNull(
            read(
                text("Welcome back"),
                field("email", "Email", isFocused = true),
                field("pass", "Password", PASSWORD_INPUT),
                button("Sign in")
            )
        )
        assertEquals(Purpose.Login, form.purpose)
        assertEquals(
            mapOf("email" to FieldKind.Username, "pass" to FieldKind.CurrentPassword),
            form.plan()
        )
    }

    @Test
    fun usesTheTextBeforeAFieldWithoutAHint() {
        val form = checkNotNull(
            read(
                text("Benutzername"),
                field("a1", isFocused = true),
                text("Passwort"),
                field("a2", inputType = PASSWORD_INPUT),
                button("Anmelden")
            )
        )
        assertEquals(mapOf("a1" to FieldKind.Username, "a2" to FieldKind.CurrentPassword), form.plan())
    }

    @Test
    fun leavesASearchAlone() {
        assertNull(read(field("search_box", "Search products", isFocused = true), button("Go"))?.purpose)
        // Also next to a sign-in.
        val form = read(
            field("search", "Search", isFocused = true),
            field("user", "Username"),
            field("pass", "Password", PASSWORD_INPUT)
        )
        assertNull(form?.purpose)
    }

    @Test
    fun repeatsANewPassword() {
        val form = checkNotNull(
            read(
                text("Create account"),
                field("email", "Email"),
                field("password", "Password", PASSWORD_INPUT, isFocused = true),
                field("password2", "Repeat password", PASSWORD_INPUT),
                button("Sign up")
            )
        )
        assertEquals(Purpose.NewPassword, form.purpose)
        assertEquals(
            mapOf("password" to FieldKind.NewPassword, "password2" to FieldKind.NewPassword),
            form.plan()
        )
    }

    @Test
    fun offersSomethingInEveryField() {
        fun purposes(focused: String, isChange: Boolean) = read(
            text(if (isChange) "Change password" else "Create account"),
            field("email", "Email", isFocused = focused == "email"),
            if (isChange) {
                field("old", "Current password", PASSWORD_INPUT, isFocused = focused == "old")
            } else {
                text("")
            },
            field("new", "New password", PASSWORD_INPUT, isFocused = focused == "new"),
            button(if (isChange) "Change" else "Sign up")
        )?.purposes
        assertEquals(listOf(Purpose.Identity, Purpose.NewPassword), purposes("email", isChange = false))
        assertEquals(listOf(Purpose.NewPassword, Purpose.Identity), purposes("new", isChange = false))
        assertEquals(listOf(Purpose.Login, Purpose.NewPassword), purposes("old", isChange = true))
    }

    @Test
    fun keepsFormsAndSitesApart() {
        fun form(name: String, domain: String, isFocused: Boolean) = ScreenNode(
            tag = "form",
            webDomain = domain,
            webScheme = "https",
            children = listOf(
                html("user$name", "type" to "text", "autocomplete" to "username", isFocused = isFocused),
                html("pass$name", "type" to "password")
            )
        )
        val form = checkNotNull(
            read(form("1", "shop.example", isFocused = false), form("2", "mail.example", isFocused = true))
        )
        assertEquals("mail.example", form.webDomain)
        assertEquals("https", form.webScheme)
        assertEquals(setOf("user2", "pass2"), form.plan().keys)
    }

    @Test
    fun ignoresFieldsThatNobodyCanSee() {
        val form = checkNotNull(
            read(
                field("user", "Username", isFocused = true),
                field("pass", "Password", PASSWORD_INPUT),
                field("password_trap", "Password", PASSWORD_INPUT, isVisible = false),
                button("Sign in")
            )
        )
        assertEquals(setOf("user", "pass"), form.plan().keys)
    }

    @Test
    fun putsOneDigitIntoEveryBox() {
        val boxes = (0 until 6).map {
            field("box$it", inputType = NUMBER_INPUT, maxLength = 1, isFocused = it == 0)
        }
        val form = checkNotNull(read(text("Enter the code"), *boxes.toTypedArray()))
        assertEquals(Purpose.Login, form.purpose)
        val values = form.slots(Purpose.Login).map {
            Values.of(it.part, mapOf(FieldKind.Totp to "492817"), SlotShape.of(it.field))
        }
        assertEquals(listOf("4", "9", "2", "8", "1", "7"), values)
    }

    @Test
    fun fillsACard() {
        val form = checkNotNull(
            read(
                html("cc", "autocomplete" to "cc-number", isFocused = true),
                html("exp", "autocomplete" to "cc-exp", "placeholder" to "MM/YY"),
                html("cvc", "autocomplete" to "cc-csc")
            )
        )
        assertEquals(Purpose.Card, form.purpose)
        val card = mapOf(
            FieldKind.CardNumber to "4111 1111 1111 1111",
            FieldKind.CardExpMonth to "4",
            FieldKind.CardExpYear to "2030",
            FieldKind.CardCvv to "123"
        )
        val values = form.slots(Purpose.Card).associate {
            it.field.node.key to Values.of(it.part, card, SlotShape.of(it.field))
        }
        assertEquals(mapOf("cc" to "4111111111111111", "exp" to "04/30", "cvc" to "123"), values)
        assertEquals(
            "04/2030",
            Values.of(FieldKind.CardExpCombined, card, SlotShape(hint = "MM/YYYY"))
        )
        assertEquals("0430", Values.of(FieldKind.CardExpCombined, card, SlotShape(maxLength = 4)))
        val months =
            listOf("Month") + (1..12).map { "Name$it".filter(Char::isLetter) + "abcdefghijkl"[it - 1] }
        assertEquals(4, Values.choice(FieldKind.CardExpMonth, "04", months))
        assertEquals(1, Values.choice(FieldKind.CardExpYear, "2030", listOf("29", "30")))
    }

    @Test
    fun remembersTheUserNameOfTheScreenBefore() {
        val first = read(field("email", "Email", text = "jane@example.com"), button("Next"))
        val second = read(field("pass", "Password", PASSWORD_INPUT, text = "tidal"), button("Sign in"))
        val sent = checkNotNull(SignIn.of(listOf(checkNotNull(first), checkNotNull(second))))
        assertEquals("jane@example.com" to "tidal", sent.username to sent.password)
        assertNull(SignIn.of(listOf(first)))
        assertNotNull(second)
    }

    @Test
    fun comparesWithWhatIsSaved() {
        val saved = listOf(Saving.Saved("1", "Jane", "old"), Saving.Saved("2", "work", "other"))
        assertEquals(Saving.Known, Saving.of(SignIn("jane", "old"), saved))
        assertEquals(Saving.Changed("1"), Saving.of(SignIn("jane", "new"), saved))
        assertEquals(Saving.New, Saving.of(SignIn("max", "old"), saved))
        assertEquals(Saving.New, Saving.of(SignIn(null, "new"), saved))
        assertEquals(Saving.Changed("1"), Saving.of(SignIn(null, "new"), saved.take(1)))
        assertEquals(Saving.Known, Saving.of(SignIn(null, "other"), saved))
    }
}
