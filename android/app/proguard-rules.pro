# Project-specific R8 rules.
#
# Compose, Hilt, Ktor, kotlinx.serialization and supabase-kt ship their own
# consumer rules, so nothing is needed here yet. Add rules only for a problem
# reproduced in a release build, with a comment naming the cause.

# Credential Manager (Sign in with Google) finds its Play Services provider by
# reflection. The Credential Manager integration guide asks for this rule.
-if class androidx.credentials.CredentialManager
-keep class androidx.credentials.playservices.** {
  *;
}
