package com.taxifriendlyaid.core.model.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountModelsTest {
    private fun profile(
        fullName: String = "Ada Lovelace",
        email: String? = "ada@example.com",
        roles: Set<UserRole> = setOf(UserRole.PASSENGER),
    ) = UserProfile(
        id = "user-1",
        email = email,
        fullName = fullName,
        phone = null,
        locale = "en",
        status = AccountStatus.ACTIVE,
        roles = roles,
    )

    @Test
    fun `roles and statuses round trip through their database keys`() {
        UserRole.entries.forEach { assertEquals(it, UserRole.fromStorageKey(it.storageKey)) }
        AccountStatus.entries.forEach { assertEquals(it, AccountStatus.fromStorageKey(it.storageKey)) }
    }

    @Test
    fun `unknown database values are not guessed`() {
        assertNull(UserRole.fromStorageKey("superuser"))
        assertNull(UserRole.fromStorageKey(null))
        assertNull(AccountStatus.fromStorageKey("frozen"))
    }

    @Test
    fun `only support and admin are staff roles`() {
        assertEquals(setOf(UserRole.SUPPORT, UserRole.ADMIN), UserRole.entries.filter { it.isStaff }.toSet())
    }

    @Test
    fun `registration offers only passenger and driver accounts`() {
        assertEquals(listOf("passenger", "driver"), AccountType.entries.map { it.storageKey })
        assertFalse(AccountType.entries.any { it.role.isStaff })
    }

    @Test
    fun `display name is the first name, or the email user part when no name is set`() {
        assertEquals("Ada", profile().displayName)
        assertEquals("ada", profile(fullName = "  ").displayName)
        assertEquals("", profile(fullName = "", email = null).displayName)
    }

    @Test
    fun `role helpers reflect the roles held`() {
        val both = profile(roles = setOf(UserRole.PASSENGER, UserRole.DRIVER))
        assertTrue(both.isDriver && both.isPassenger)
        assertFalse(both.isStaff)
        assertTrue(profile(roles = setOf(UserRole.SUPPORT)).isStaff)
    }

    @Test
    fun `a registration never prints its password`() {
        val registration = Registration("Ada", "ada@example.com", "correct horse battery", AccountType.DRIVER)
        assertFalse(registration.toString().contains("correct horse battery"))
    }
}
