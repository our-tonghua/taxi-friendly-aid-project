package com.taxifriendlyaid.feature.auth.navigation

import com.taxifriendlyaid.feature.auth.recovery.ForgotPasswordViewModel
import com.taxifriendlyaid.feature.auth.recovery.ResetCodeViewModel
import com.taxifriendlyaid.feature.auth.signin.SignInViewModel
import com.taxifriendlyaid.feature.auth.verify.VerifyEmailViewModel
import kotlinx.serialization.KSerializer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Navigation stores a route's properties in saved state under their names,
 * and the ViewModels read them back by those names. Renaming a property
 * without the matching constant would silently drop the value.
 */
class AuthDestinationsTest {
    private fun KSerializer<*>.propertyNames(): Set<String> =
        (0 until descriptor.elementsCount).map(descriptor::getElementName).toSet()

    @Test
    fun `sign-in reads the properties of its route`() {
        assertEquals(
            SignInDestination.serializer().propertyNames(),
            setOf(SignInViewModel.EMAIL_ARGUMENT, SignInViewModel.EMAIL_VERIFIED_ARGUMENT),
        )
    }

    @Test
    fun `email verification reads the properties of its route`() {
        assertEquals(
            VerifyEmailDestination.serializer().propertyNames(),
            setOf(VerifyEmailViewModel.EMAIL_ARGUMENT, VerifyEmailViewModel.CODE_JUST_SENT_ARGUMENT),
        )
    }

    @Test
    fun `password recovery reads the properties of its routes`() {
        assertEquals(
            ForgotPasswordDestination.serializer().propertyNames(),
            setOf(ForgotPasswordViewModel.EMAIL_ARGUMENT),
        )
        assertEquals(ResetCodeDestination.serializer().propertyNames(), setOf(ResetCodeViewModel.EMAIL_ARGUMENT))
    }
}
