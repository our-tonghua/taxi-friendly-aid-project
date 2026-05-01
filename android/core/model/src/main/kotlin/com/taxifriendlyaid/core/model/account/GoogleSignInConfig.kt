package com.taxifriendlyaid.core.model.account

/**
 * The OAuth *web* client ID that Google issues ID tokens for, which Supabase
 * then verifies. It is public. Blank means this build has no Google sign-in,
 * and the button is not shown.
 */
data class GoogleSignInConfig(val webClientId: String) {
    val isEnabled: Boolean get() = webClientId.isNotBlank()
}
