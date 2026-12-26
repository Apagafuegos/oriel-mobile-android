package com.oriel.autofill

/** What the user has sent to sign in, or to make an account. */
class SignIn(val username: String?, val password: String) {
    companion object {
        /** From the forms of one sign-in, oldest first. The user name may be on an earlier screen. */
        fun of(forms: List<Form>): SignIn? {
            fun last(kinds: List<FieldKind>) = forms.asReversed().firstNotNullOfOrNull { form ->
                kinds.firstNotNullOfOrNull { kind ->
                    form.fields.filter { it.kind == kind }
                        .firstNotNullOfOrNull { it.node.text?.takeIf(String::isNotBlank) }
                }
            }
            // After a change, the new password is the one to keep.
            val password = last(listOf(FieldKind.NewPassword)) ?: last(listOf(FieldKind.CurrentPassword))
            return password?.let { SignIn(last(Classifier.IDENTIFIERS)?.trim(), it) }
        }
    }
}

/** What there is to do about a [SignIn]. */
sealed interface Saving {
    data object Known : Saving

    data object New : Saving

    /** The password of this item is another one now. */
    data class Changed(val itemId: String) : Saving

    class Saved(val itemId: String, val username: String, val password: String)

    companion object {
        /** User names are compared without case, passwords exactly. */
        fun of(sent: SignIn, saved: List<Saved>): Saving {
            val username = sent.username
            val same = if (username == null) saved else saved.filter { it.username.equals(username, true) }
            return when {
                same.any { it.password == sent.password } -> Known

                // Without a user name, nothing says which one of them has changed.
                username == null && same.size > 1 -> New

                else -> same.firstOrNull()?.let { Changed(it.itemId) } ?: New
            }
        }
    }
}
